package com.tradingdesk.gateway.model;

import java.math.BigDecimal;

/**
 * A trade event for one order, carrying the running totals at the moment of the fill so the
 * gateway can emit a correct ExecutionReport (LastQty/LastPx plus CumQty/LeavesQty/AvgPx and
 * the resulting OrdStatus). One incoming order may produce several of these.
 */
public record Fill(
        String clOrdId,
        String symbol,
        char side,
        BigDecimal orderQty,
        BigDecimal lastQty,
        BigDecimal lastPx,
        BigDecimal cumQty,
        BigDecimal leavesQty,
        BigDecimal avgPx,
        char ordStatus) {

    /** Snapshot the given order right after a fill of {@code qty} @ {@code px}. */
    public static Fill snapshot(Order o, BigDecimal qty, BigDecimal px) {
        return new Fill(o.clOrdId, o.symbol, o.side, o.orderQty, qty, px,
                o.cumQty, o.leavesQty, o.avgPx, o.ordStatus);
    }
}
