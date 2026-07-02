# Core Workflows

## Order state machine (OMS core)

```
                       ┌─────────────┐
        NewOrderSingle │             │  invalid → Reject
        ──────────────▶│  validate   │────────────────────┐
                       └──────┬──────┘                     │
                              │ valid                       ▼
                       ┌──────▼──────┐   fill<qty    ┌────────────┐
                       │    New      │──────────────▶│ Partially  │
                       │ (39=0)      │◀──────┐       │  Filled    │
                       └──┬───────┬──┘       │       │  (39=1)    │
                          │       │          │ fill  └─────┬──────┘
                   cancel │       │ fill=qty │             │ fill → 0 leaves
                          ▼       ▼          │             ▼
                    ┌──────────┐ ┌───────────▼──┐   ┌────────────┐
                    │ Canceled │ │   Filled     │   │  Filled    │
                    │ (39=4)   │ │   (39=2)     │   │  (39=2)    │
                    └──────────┘ └──────────────┘   └────────────┘
```

Terminal states: `Filled (2)`, `Canceled (4)`, `Rejected (8)`. Once terminal, cancels are
answered with an `OrderCancelReject`.

Every transition emits exactly one `ExecutionReport` and one immutable `executions` row (for
fills) plus the audit-log entry.

---

## Workflow 1 — Full fill

1. Client sends `NewOrderSingle` (Buy 500 AAPL @ 190 Limit).
2. Gateway validates → assigns `OrderID` → persists order (`New`) → sends `ExecutionReport`
   `150=0/39=0` (ack). Order rests on the book.
3. A crossing sell arrives (from another scenario order or seeded liquidity).
4. Matching engine crosses the full 500. Gateway sends `ExecutionReport` `150=F/39=2`,
   `CumQty=500`, `LeavesQty=0`, weighted `AvgPx`.
5. Order → `Filled` (terminal). Execution row written.

## Workflow 2 — Partial fills → full fill

1–2. Ack as above; order rests with `LeavesQty=500`.
3. 200 crosses → `ExecutionReport` `150=F/39=1`, `CumQty=200`, `LeavesQty=300`.
4. Later 300 crosses → `ExecutionReport` `150=F/39=2`, `CumQty=500`, `LeavesQty=0`.
5. Two `executions` rows; `orders.avg_px` is qty-weighted across both.

## Workflow 3 — Cancel (with prior partial)

1. Order acked and partially filled (`CumQty=200`, `LeavesQty=300`).
2. Client sends `OrderCancelRequest (35=F)` with `OrigClOrdID` = original order.
3. Gateway checks the order is live and has `LeavesQty>0`.
4. Remaining 300 pulled from the book. `ExecutionReport` `150=4/39=4`, `LeavesQty=0`,
   `CumQty` unchanged at 200.
5. Order → `Canceled` (terminal); filled qty is retained.

## Workflow 4 — Cancel reject

1. Client sends `OrderCancelRequest` for an order that is already `Filled` (or unknown).
2. Gateway cannot cancel. Sends `OrderCancelReject (35=9)` with `CxlRejReason` and the
   order's true current `OrdStatus`. Order state is unchanged.

## Workflow 5 — Business reject (invalid order)

1. Client sends a `NewOrderSingle` failing a business rule (unknown symbol, `OrderQty<=0`,
   price outside collar, unsupported `OrdType`).
2. Gateway sends `ExecutionReport` `150=8/39=8` with `OrdRejReason` + `Text`.
3. No order is booked; nothing rests. (Dictionary-level malformations are instead answered
   with a session `Reject (35=3)` by QuickFIX/J before business logic runs.)

## Workflow 6 — Session lifecycle

1. Initiator connects → `Logon (35=A)`; both sides agree `HeartBtInt`.
2. Heartbeats (`35=0`) keep the session alive; `TestRequest (35=1)` probes a quiet peer.
3. On sequence gaps, the receiver sends `ResendRequest (35=2)`; the sender replays or
   gap-fills. Handled by the QuickFIX/J engines.
4. `Logout (35=5)` cleanly ends the session; sequence numbers persist for the next login
   (or reset per config).

---

## Matching engine rules

- **Price/time priority**: best price first; ties broken by earliest arrival.
- **Limit orders** rest if not immediately marketable; **market orders** sweep available
  liquidity and cancel any unfilled remainder (simple model).
- **IOC (`59=3`)**: fill what's available immediately, cancel the rest.
- A single incoming order may generate **multiple** partial-fill `ExecutionReport`s as it
  walks several resting levels — each is its own execution row.
- Self-trade and locked/crossed-book handling are intentionally simplified and documented
  as such (see `system-design.md` §1 non-goals).
