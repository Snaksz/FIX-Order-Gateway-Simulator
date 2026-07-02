package com.tradingdesk.gateway.engine;

import com.tradingdesk.gateway.model.Fill;
import com.tradingdesk.gateway.model.Order;

import java.math.BigDecimal;
import java.util.*;

/**
 * A single-symbol limit order book with price/time priority.
 * Bids are held highest-price-first, asks lowest-price-first; within a price level,
 * earliest arrival trades first (FIFO). Not thread-safe on its own — the
 * {@link MatchingEngine} guards each book with a per-symbol lock.
 */
public class OrderBook {

    // price -> FIFO queue of resting orders at that price
    private final TreeMap<BigDecimal, Deque<Order>> bids =
            new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<BigDecimal, Deque<Order>> asks =
            new TreeMap<>();

    /**
     * Match an incoming order against resting liquidity on the opposite side, applying
     * fills to both the aggressor and the resting orders. Returns one {@link Fill} per
     * trade for each affected order (aggressor and resting), in execution order.
     * Any non-marketable remainder of a limit (non-IOC) order is left resting.
     */
    public List<Fill> match(Order incoming) {
        List<Fill> fills = new ArrayList<>();
        TreeMap<BigDecimal, Deque<Order>> opposite = incoming.isBuy() ? asks : bids;

        while (incoming.leavesQty.signum() > 0 && !opposite.isEmpty()) {
            Map.Entry<BigDecimal, Deque<Order>> best = opposite.firstEntry();
            BigDecimal restPx = best.getKey();
            if (!crosses(incoming, restPx)) break;

            Deque<Order> level = best.getValue();
            while (incoming.leavesQty.signum() > 0 && !level.isEmpty()) {
                Order resting = level.peekFirst();
                BigDecimal tradeQty = incoming.leavesQty.min(resting.leavesQty);
                BigDecimal tradePx = restPx; // trade at the resting (passive) price

                resting.applyFill(tradeQty, tradePx);
                incoming.applyFill(tradeQty, tradePx);
                fills.add(Fill.snapshot(resting, tradeQty, tradePx));
                fills.add(Fill.snapshot(incoming, tradeQty, tradePx));

                if (resting.leavesQty.signum() <= 0) level.pollFirst();
            }
            if (level.isEmpty()) opposite.remove(restPx);
        }

        // rest the remainder for resting limit orders; market/IOC remainder is dropped by caller
        if (incoming.leavesQty.signum() > 0 && incoming.isLimit() && incoming.tif != '3') {
            rest(incoming);
        }
        return fills;
    }

    /** Place an order onto the book without matching (used to seed resting liquidity). */
    public void rest(Order o) {
        TreeMap<BigDecimal, Deque<Order>> side = o.isBuy() ? bids : asks;
        side.computeIfAbsent(o.limitPrice, k -> new ArrayDeque<>()).addLast(o);
    }

    /** Remove an order's remaining quantity from the book (cancel). */
    public void remove(Order o) {
        TreeMap<BigDecimal, Deque<Order>> side = o.isBuy() ? bids : asks;
        Deque<Order> level = side.get(o.limitPrice);
        if (level != null) {
            level.removeIf(x -> x.clOrdId.equals(o.clOrdId));
            if (level.isEmpty()) side.remove(o.limitPrice);
        }
    }

    private boolean crosses(Order incoming, BigDecimal restPx) {
        if (!incoming.isLimit()) return true; // market order takes any price
        return incoming.isBuy()
                ? incoming.limitPrice.compareTo(restPx) >= 0
                : incoming.limitPrice.compareTo(restPx) <= 0;
    }
}
