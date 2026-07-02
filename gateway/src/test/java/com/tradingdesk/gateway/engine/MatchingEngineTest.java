package com.tradingdesk.gateway.engine;

import com.tradingdesk.gateway.model.Fill;
import com.tradingdesk.gateway.model.Order;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MatchingEngineTest {

    private Order limit(String id, String sym, char side, double qty, double px) {
        Order o = new Order();
        o.clOrdId = id; o.symbol = sym; o.side = side; o.ordType = '2';
        o.orderQty = BigDecimal.valueOf(qty); o.limitPrice = BigDecimal.valueOf(px);
        return o;
    }

    @Test
    void restingSellThenCrossingBuyFullyFills() {
        MatchingEngine e = new MatchingEngine();
        e.submit(limit("S1", "AAPL", '2', 500, 190.00));   // rests
        List<Fill> fills = e.submit(limit("B1", "AAPL", '1', 500, 190.00));

        // one trade per side
        assertEquals(2, fills.size());
        Order buy = e.lookup("B1");
        assertEquals('2', buy.ordStatus, "buy should be Filled");
        assertEquals(0, buy.leavesQty.signum());
        assertEquals(0, buy.cumQty.compareTo(BigDecimal.valueOf(500)));
    }

    @Test
    void partialThenFullPreservesInvariantAndWeightedAvg() {
        MatchingEngine e = new MatchingEngine();
        e.submit(limit("S1", "AAPL", '2', 200, 189.98));
        e.submit(limit("S2", "AAPL", '2', 300, 189.99));
        Order buy = limit("B1", "AAPL", '1', 500, 190.00);
        e.submit(buy);

        assertEquals('2', buy.ordStatus);
        assertEquals(0, buy.leavesQty.signum());
        // (200*189.98 + 300*189.99)/500 = 189.986
        assertEquals(0, buy.avgPx.compareTo(new BigDecimal("189.986000")));
        assertEquals(0, buy.cumQty.add(buy.leavesQty).compareTo(buy.orderQty));
    }

    @Test
    void cancelPullsRemainderAndKeepsFilledQty() {
        MatchingEngine e = new MatchingEngine();
        e.submit(limit("S1", "AAPL", '2', 200, 190.00));
        Order buy = limit("B1", "AAPL", '1', 500, 190.00);  // 200 fills, 300 rests
        e.submit(buy);
        assertEquals('1', buy.ordStatus, "should be PartiallyFilled");

        assertTrue(e.cancel("B1"));
        assertEquals('4', buy.ordStatus);
        assertEquals(0, buy.leavesQty.signum());
        assertEquals(0, buy.cumQty.compareTo(BigDecimal.valueOf(200)), "filled qty retained");
    }

    @Test
    void cancelOfDoneOrderFails() {
        MatchingEngine e = new MatchingEngine();
        e.submit(limit("S1", "AAPL", '2', 100, 190.00));
        e.submit(limit("B1", "AAPL", '1', 100, 190.00));   // fully fills
        assertFalse(e.cancel("B1"), "cannot cancel a filled order");
    }

    @Test
    void nonMarketableLimitJustRests() {
        MatchingEngine e = new MatchingEngine();
        Order buy = limit("B1", "AAPL", '1', 100, 100.00);  // no asks -> rests
        List<Fill> fills = e.submit(buy);
        assertTrue(fills.isEmpty());
        assertEquals('0', buy.ordStatus);
        assertEquals(0, buy.leavesQty.compareTo(BigDecimal.valueOf(100)));
    }
}
