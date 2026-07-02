package com.tradingdesk.gateway;

import com.tradingdesk.gateway.db.Database;
import com.tradingdesk.gateway.engine.MatchingEngine;
import com.tradingdesk.gateway.model.Fill;
import com.tradingdesk.gateway.model.Order;
import com.tradingdesk.gateway.rest.ApiServer;
import quickfix.*;
import quickfix.field.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The QuickFIX/J {@link Application}: turns inbound FIX order flow into matching-engine
 * calls and emits ExecutionReports / OrderCancelRejects for every lifecycle event, while
 * persisting orders, executions, and a raw message audit log and pushing updates to the UI.
 */
public class FixApplication implements Application {

    private static final Set<String> TRADABLE =
            Set.of("AAPL", "MSFT", "GOOG", "AMZN", "TSLA", "NVDA", "META");

    private final MatchingEngine engine;
    private final Database db;
    private final ApiServer api;
    private final AtomicLong orderIdSeq = new AtomicLong();
    private final AtomicLong execIdSeq = new AtomicLong();

    public FixApplication(MatchingEngine engine, Database db, ApiServer api) {
        this.engine = engine;
        this.db = db;
        this.api = api;
    }

    // ---- session lifecycle ------------------------------------------------
    @Override public void onCreate(SessionID s) { }
    @Override public void onLogon(SessionID s) { System.out.println("Logon: " + s); }
    @Override public void onLogout(SessionID s) { System.out.println("Logout: " + s); }
    @Override public void toAdmin(Message m, SessionID s) { }
    @Override public void fromAdmin(Message m, SessionID s) { }

    @Override
    public void toApp(Message m, SessionID s) {
        try {
            db.logMessage("OUT", m.getHeader().getString(MsgType.FIELD),
                    clOrdIdOf(m), m.getHeader().getInt(MsgSeqNum.FIELD), m.toString());
        } catch (Exception ignore) { }
    }

    @Override
    public void fromApp(Message m, SessionID s) throws FieldNotFound, UnsupportedMessageType, IncorrectTagValue {
        String msgType = m.getHeader().getString(MsgType.FIELD);
        db.logMessage("IN", msgType, clOrdIdOf(m), m.getHeader().getInt(MsgSeqNum.FIELD), m.toString());
        switch (msgType) {
            case quickfix.fix44.NewOrderSingle.MSGTYPE ->
                    handleNewOrder((quickfix.fix44.NewOrderSingle) m, s);
            case quickfix.fix44.OrderCancelRequest.MSGTYPE ->
                    handleCancel((quickfix.fix44.OrderCancelRequest) m, s);
            default -> throw new UnsupportedMessageType();
        }
    }

    // ---- new order --------------------------------------------------------
    private void handleNewOrder(quickfix.fix44.NewOrderSingle msg, SessionID s) throws FieldNotFound {
        String clOrdId = msg.getClOrdID().getValue();
        String symbol = msg.getSymbol().getValue();
        char side = msg.getSide().getValue();
        char ordType = msg.getOrdType().getValue();
        BigDecimal qty = BigDecimal.valueOf(msg.getOrderQty().getValue());
        BigDecimal price = msg.isSetPrice() ? BigDecimal.valueOf(msg.getPrice().getValue()) : null;
        char tif = msg.isSetTimeInForce() ? msg.getTimeInForce().getValue() : '0';

        // ---- business validation -> ExecutionReport reject (150=8/39=8) ----
        String reject = validate(clOrdId, symbol, side, ordType, qty, price);
        if (reject != null) {
            sendReject(s, clOrdId, symbol, side, qty, price, reject);
            return;
        }

        Order o = new Order();
        o.clOrdId = clOrdId;
        o.orderId = "GW-" + String.format("%08d", orderIdSeq.incrementAndGet());
        o.symbol = symbol;
        o.side = side;
        o.ordType = ordType;
        o.orderQty = qty;
        o.limitPrice = price;
        o.tif = tif;
        o.ordStatus = '0';
        o.leavesQty = qty;
        o.senderCompId = s.getTargetCompID();
        o.targetCompId = s.getSenderCompID();

        // 1) book + ack (New) before matching so the ack shows full leaves / zero cum
        db.upsertOrder(o);
        sendExecReport(s, o, ExecType.NEW, OrdStatus.NEW, BigDecimal.ZERO, BigDecimal.ZERO);

        // 2) match
        List<Fill> fills = engine.submit(o);
        for (Fill f : fills) {
            Order fo = engine.lookup(f.clOrdId());
            if (fo != null) db.upsertOrder(fo);
            String execId = nextExecId();
            db.insertExecution(execId, f.clOrdId(), fo != null ? fo.orderId : null,
                    ExecType.TRADE, f.ordStatus(), f.lastQty(), f.lastPx(),
                    f.cumQty(), f.leavesQty(), f.avgPx());
            sendFillReport(s, execId, fo, f);
            api.broadcast("execution", f);
        }

        // 3) unfilled remainder of a market/IOC order is canceled back
        if (o.leavesQty.signum() > 0 && (!o.isLimit() || o.tif == '3')) {
            o.ordStatus = '4';
            BigDecimal remainder = o.leavesQty;
            o.leavesQty = BigDecimal.ZERO;
            db.upsertOrder(o);
            sendExecReport(s, o, ExecType.CANCELED, OrdStatus.CANCELED, BigDecimal.ZERO, BigDecimal.ZERO);
            System.out.println("Canceled unfilled remainder " + remainder + " of " + clOrdId);
        }
        api.broadcast("order", o);
    }

    private String validate(String clOrdId, String symbol, char side, char ordType,
                            BigDecimal qty, BigDecimal price) {
        if (engine.lookup(clOrdId) != null) return "6:Duplicate ClOrdID " + clOrdId;
        if (!TRADABLE.contains(symbol)) return "1:Unknown symbol " + symbol;
        if (qty == null || qty.signum() <= 0) return "0:OrderQty must be positive";
        if (side != '1' && side != '2') return "11:Unsupported side " + side;
        if (ordType != '1' && ordType != '2') return "11:Unsupported OrdType " + ordType;
        if (ordType == '2' && (price == null || price.signum() <= 0))
            return "0:Limit order requires positive price";
        return null;
    }

    // ---- cancel -----------------------------------------------------------
    private void handleCancel(quickfix.fix44.OrderCancelRequest msg, SessionID s) throws FieldNotFound {
        String origClOrdId = msg.getOrigClOrdID().getValue();
        String cancelClOrdId = msg.getClOrdID().getValue();
        Order o = engine.lookup(origClOrdId);

        if (o == null || o.isTerminal() || !o.isLive()) {
            sendCancelReject(s, cancelClOrdId, origClOrdId,
                    o != null ? o.ordStatus : OrdStatus.REJECTED,
                    o == null ? CxlRejReason.UNKNOWN_ORDER : CxlRejReason.TOO_LATE_TO_CANCEL,
                    o == null ? "Unknown order " + origClOrdId : "Too late to cancel: order is done");
            return;
        }

        engine.cancel(origClOrdId);
        db.upsertOrder(o);
        String execId = nextExecId();
        db.insertExecution(execId, o.clOrdId, o.orderId, ExecType.CANCELED, o.ordStatus,
                BigDecimal.ZERO, BigDecimal.ZERO, o.cumQty, o.leavesQty, o.avgPx);

        quickfix.fix44.ExecutionReport er = baseReport(o, ExecType.CANCELED, OrdStatus.CANCELED,
                BigDecimal.ZERO, BigDecimal.ZERO, execId);
        er.set(new OrigClOrdID(origClOrdId));
        er.set(new ClOrdID(cancelClOrdId)); // report the cancel's ClOrdID
        send(s, er);
        api.broadcast("order", o);
    }

    // ---- outbound message builders ---------------------------------------
    private void sendExecReport(SessionID s, Order o, char execType, char ordStatus,
                                BigDecimal lastQty, BigDecimal lastPx) {
        send(s, baseReport(o, execType, ordStatus, lastQty, lastPx, nextExecId()));
    }

    private void sendFillReport(SessionID s, String execId, Order o, Fill f) {
        if (o == null) return;
        quickfix.fix44.ExecutionReport er =
                baseReport(o, ExecType.TRADE, f.ordStatus(), f.lastQty(), f.lastPx(), execId);
        send(s, er);
    }

    private quickfix.fix44.ExecutionReport baseReport(Order o, char execType, char ordStatus,
                                                      BigDecimal lastQty, BigDecimal lastPx,
                                                      String execId) {
        quickfix.fix44.ExecutionReport er = new quickfix.fix44.ExecutionReport(
                new OrderID(o.orderId == null ? "NONE" : o.orderId),
                new ExecID(execId),
                new ExecType(execType),
                new OrdStatus(ordStatus),
                new Side(o.side),
                new LeavesQty(o.leavesQty.doubleValue()),
                new CumQty(o.cumQty.doubleValue()),
                new AvgPx(o.avgPx.doubleValue()));
        er.set(new ClOrdID(o.clOrdId));
        er.set(new Symbol(o.symbol));
        er.set(new OrderQty(o.orderQty.doubleValue()));
        if (o.limitPrice != null) er.set(new Price(o.limitPrice.doubleValue()));
        er.set(new LastQty(lastQty.doubleValue()));
        er.set(new LastPx(lastPx.doubleValue()));
        er.set(new TransactTime());
        return er;
    }

    private void sendReject(SessionID s, String clOrdId, String symbol, char side,
                            BigDecimal qty, BigDecimal price, String coded) {
        int reason = Integer.parseInt(coded.substring(0, coded.indexOf(':')));
        String text = coded.substring(coded.indexOf(':') + 1);
        quickfix.fix44.ExecutionReport er = new quickfix.fix44.ExecutionReport(
                new OrderID("NONE"), new ExecID(nextExecId()),
                new ExecType(ExecType.REJECTED), new OrdStatus(OrdStatus.REJECTED),
                new Side(side), new LeavesQty(0), new CumQty(0), new AvgPx(0));
        er.set(new ClOrdID(clOrdId));
        er.set(new Symbol(symbol));
        er.set(new OrderQty(qty == null ? 0 : qty.doubleValue()));
        if (price != null) er.set(new Price(price.doubleValue()));
        er.set(new OrdRejReason(reason));
        er.set(new Text(text));
        er.set(new TransactTime());
        send(s, er);
        System.out.println("Rejected " + clOrdId + ": " + text);
    }

    private void sendCancelReject(SessionID s, String cancelClOrdId, String origClOrdId,
                                  char ordStatus, int reason, String text) {
        quickfix.fix44.OrderCancelReject r = new quickfix.fix44.OrderCancelReject(
                new OrderID("NONE"), new ClOrdID(cancelClOrdId), new OrigClOrdID(origClOrdId),
                new OrdStatus(ordStatus), new CxlRejResponseTo(CxlRejResponseTo.ORDER_CANCEL_REQUEST));
        r.set(new CxlRejReason(reason));
        r.set(new Text(text));
        send(s, r);
        System.out.println("CancelReject for " + origClOrdId + ": " + text);
    }

    private void send(SessionID s, Message m) {
        try {
            Session.sendToTarget(m, s);
        } catch (SessionNotFound e) {
            System.err.println("Session not found sending to " + s);
        }
    }

    private String nextExecId() {
        return "EX-" + String.format("%08d", execIdSeq.incrementAndGet());
    }

    private String clOrdIdOf(Message m) {
        try { return m.isSetField(ClOrdID.FIELD) ? m.getString(ClOrdID.FIELD) : null; }
        catch (Exception e) { return null; }
    }
}
