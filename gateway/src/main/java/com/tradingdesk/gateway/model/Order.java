package com.tradingdesk.gateway.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Canonical in-memory representation of a working order (the OMS record).
 * OrdStatus / Side / OrdType use the FIX char codes directly.
 */
public class Order {
    public String clOrdId;
    public String orderId;      // gateway-assigned OrderID (tag 37)
    public String symbol;
    public char side;           // '1' Buy, '2' Sell
    public char ordType;        // '1' Market, '2' Limit
    public BigDecimal orderQty;
    public BigDecimal limitPrice;   // null for market
    public BigDecimal cumQty = BigDecimal.ZERO;
    public BigDecimal leavesQty = BigDecimal.ZERO;
    public BigDecimal avgPx = BigDecimal.ZERO;
    public char ordStatus;      // '0' New,'1' PartiallyFilled,'2' Filled,'4' Canceled,'8' Rejected
    public char tif = '0';
    public String account;
    public String senderCompId;
    public String targetCompId;
    public final Instant createdAt = Instant.now();
    public long seq;            // arrival sequence, for time priority

    public boolean isBuy()      { return side == '1'; }
    public boolean isLimit()    { return ordType == '2'; }
    public boolean isTerminal() { return ordStatus == '2' || ordStatus == '4' || ordStatus == '8'; }
    public boolean isLive()     { return (ordStatus == '0' || ordStatus == '1') && leavesQty.signum() > 0; }

    /** Apply a fill of {@code qty} @ {@code px}, recomputing cum/leaves/avg and status. */
    public void applyFill(BigDecimal qty, BigDecimal px) {
        BigDecimal newCum = cumQty.add(qty);
        // qty-weighted average price
        avgPx = cumQty.multiply(avgPx).add(qty.multiply(px))
                      .divide(newCum, 6, java.math.RoundingMode.HALF_UP);
        cumQty = newCum;
        leavesQty = orderQty.subtract(cumQty);
        ordStatus = leavesQty.signum() <= 0 ? '2' : '1';
    }
}
