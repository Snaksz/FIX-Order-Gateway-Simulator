# Resume Bullets & Interview Talking Points

## Project one-liner (top of resume / portfolio)

> **FIX Order Gateway Simulator** — Built an end-to-end equities order-management simulator
> implementing the FIX 4.4 protocol: a QuickFIX/J acceptor gateway with a price/time-priority
> matching engine, PostgreSQL audit store, and a live React blotter, driven by a Python FIX
> initiator. (Java, QuickFIX/J, Python, PostgreSQL, Docker, React.)

## Resume bullets (pick 3–4, tune to the JD)

- Designed and built a **FIX 4.4 order gateway** in Java/QuickFIX/J that manages the full
  equity order lifecycle — **acknowledgements, partial fills, full fills, cancels, and
  rejects** — emitting a correct `ExecutionReport` on every state transition.
- Implemented an **OMS state machine** (`New → PartiallyFilled → Filled`, `PendingCancel →
  Canceled`, `Rejected`) with enforced legal transitions and quantity invariants
  (`cumQty + leavesQty == orderQty`, quantity-weighted `AvgPx`).
- Wrote a **price/time-priority matching engine** that crosses incoming orders against a
  resting limit order book, producing realistic multi-level partial fills.
- Built a **Python `quickfix` initiator** that scripts trading scenarios (fills, cancels,
  cancel-rejects, business rejects) and doubles as a soak/load driver.
- Persisted a complete **FIX message audit trail** and order/execution history in
  **PostgreSQL**, enabling per-`ClOrdID` lifecycle reconstruction via SQL.
- Delivered a **live React dashboard** (order blotter + execution tape) fed by a WebSocket
  push feed from the gateway.
- Containerized the full stack with **Docker Compose** (gateway, DB, dashboard, simulator)
  for one-command bring-up, and covered it with unit, Testcontainers integration, and
  end-to-end scenario tests.

## Interview talking points (be ready to go deep)

**FIX protocol**
- Session vs. application layer: logon/heartbeat/resend/sequence-numbers vs. order messages.
- Why `ExecType (150)` and `OrdStatus (39)` are separate: 150 = *what just happened*, 39 =
  *the order's current state*. In FIX 4.4 fills use `150=F` (Trade).
- Difference between a **session-level `Reject (35=3)`** (protocol/dictionary violation) and
  a **business `ExecutionReport` reject (150=8/39=8)** (valid message, bad order).
- `OrderCancelReject (35=9)` vs. cancel confirmation, and why "too late to cancel" happens.

**OMS / lifecycle**
- The state machine and its terminal states; why executions are append-only and corrections
  are new rows (audit/regulatory reasoning).
- Invariants and how they're tested (unit + property tests + a SQL invariant check).

**Matching engine**
- Price/time priority; how one incoming order walks multiple resting levels into several
  partial fills; IOC and market-order semantics; documented simplifications (self-trade,
  locked/crossed books) and how you'd extend them.

**Systems**
- Concurrency: per-symbol locking so independent books run in parallel; DB write-before-send
  ordering so the audit log never trails the wire; non-blocking dashboard broadcast.
- Recovery: sequence-number persistence and order-state reload from PostgreSQL on restart.

**What you'd build next** (shows product sense)
- `OrderCancelReplace (35=G)`, market-data publication (35=V), pre-trade risk checks
  (fat-finger collars, max notional), drop-copy, and latency instrumentation.

## Skills keywords (for ATS matching)

FIX Protocol · QuickFIX/J · QuickFIX · Order Management System (OMS) · Execution Management ·
Electronic Trading · Equities · Matching Engine · Limit Order Book · Market Microstructure ·
Java · Python · PostgreSQL · Docker · React · Low-latency messaging · Order lifecycle ·
Trade lifecycle · Sequence numbers · Session management
