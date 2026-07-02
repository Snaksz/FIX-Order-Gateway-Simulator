package com.tradingdesk.gateway.engine;

import com.tradingdesk.gateway.model.Fill;
import com.tradingdesk.gateway.model.Order;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Owns the per-symbol order books and the registry of working orders. Independent symbols
 * match in parallel; a single symbol's book is mutated under its own lock so it is never
 * corrupted by concurrent session threads.
 */
public class MatchingEngine {

    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<String, Order> orders = new ConcurrentHashMap<>();
    private final AtomicLong seqGen = new AtomicLong();

    /** Submit an order for matching. Returns the resulting fills (both sides), in order. */
    public List<Fill> submit(Order o) {
        o.seq = seqGen.incrementAndGet();
        o.leavesQty = o.orderQty.subtract(o.cumQty);
        o.ordStatus = '0';
        orders.put(o.clOrdId, o);
        ReentrantLock lock = lockFor(o.symbol);
        lock.lock();
        try {
            return book(o.symbol).match(o);
        } finally {
            lock.unlock();
        }
    }

    /** Seed a resting order (e.g. reloaded from the DB on startup) without matching. */
    public void seedResting(Order o) {
        o.seq = seqGen.incrementAndGet();
        orders.put(o.clOrdId, o);
        ReentrantLock lock = lockFor(o.symbol);
        lock.lock();
        try {
            book(o.symbol).rest(o);
        } finally {
            lock.unlock();
        }
    }

    public Order lookup(String clOrdId) {
        return orders.get(clOrdId);
    }

    /**
     * Cancel the working remainder of an order. Returns true if the order was live and got
     * canceled; false if it was unknown or already terminal (caller sends a CancelReject).
     */
    public boolean cancel(String clOrdId) {
        Order o = orders.get(clOrdId);
        if (o == null || !o.isLive()) return false;
        ReentrantLock lock = lockFor(o.symbol);
        lock.lock();
        try {
            book(o.symbol).remove(o);
            o.leavesQty = java.math.BigDecimal.ZERO;
            o.ordStatus = '4';
            return true;
        } finally {
            lock.unlock();
        }
    }

    private OrderBook book(String symbol) {
        return books.computeIfAbsent(symbol, k -> new OrderBook());
    }

    private ReentrantLock lockFor(String symbol) {
        return locks.computeIfAbsent(symbol, k -> new ReentrantLock());
    }
}
