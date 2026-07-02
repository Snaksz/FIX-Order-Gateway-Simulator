# System Design

## 1. Goal & scope

Simulate the order-handling path of an equities trading desk end-to-end using the **FIX 4.4**
protocol. The system accepts orders from a client over a FIX session, validates and books
them, runs a matching engine that produces realistic executions, and reports every state
change back over FIX **and** to a live web dashboard, while persisting a full audit trail.

Non-goals: real market connectivity, real money, low-latency/co-lo performance tuning,
multi-asset support beyond cash equities. These are called out deliberately so the design
stays focused and interview-defensible.

## 2. Components

### 2.1 Gateway (Java 17 + QuickFIX/J) — the core

Runs as a **FIX acceptor** (server). Responsibilities:

- **Session management** — logon/logout, heartbeats, test requests, sequence-number
  tracking and resend requests. QuickFIX/J handles the transport and admin messages;
  we implement the `quickfix.Application` callbacks.
- **Message validation** — data-dictionary validation (FIX44.xml) plus business rules
  (known symbol, positive qty, tick size, price bounds). Failures produce a
  business-level `Reject` or an `ExecutionReport` with `OrdStatus=Rejected`.
- **Order management (OMS core)** — maintains the canonical order state machine keyed by
  `ClOrdID`, assigns internal `OrderID`, and enforces valid transitions.
- **Matching engine** — a per-symbol limit order book with **price/time priority** that
  crosses incoming orders against resting liquidity to generate partial and full fills.
- **Execution reporting** — emits a FIX `ExecutionReport` on every lifecycle event
  (ack, fill, partial, cancel, reject) and persists it.
- **API** — an embedded **Javalin** server exposing REST endpoints and a WebSocket feed for
  the dashboard.

### 2.2 Simulator client (Python 3.11 + `quickfix`)

Runs as a **FIX initiator** (client). It plays the role of an order-sending trader or an
upstream OMS. It ships scripted **scenarios** (see `--scenario` flag): resting-then-cross
to generate fills, cancel/replace, and deliberately malformed/invalid orders to exercise
rejects. This doubles as a load/soak driver.

### 2.3 PostgreSQL

Three tables (see §4): `orders` (current state), `executions` (immutable fill records),
and `fix_message_log` (raw inbound/outbound FIX audit trail). The gateway writes; the API
reads for the dashboard.

### 2.4 Dashboard (React + Vite)

A trading **blotter**: live table of orders with status, filled qty, avg px; an
**execution tape** streaming fills; and a small fills-over-time chart. Subscribes to the
gateway WebSocket for push updates and falls back to REST polling.

## 3. Deployment topology

```
docker compose
├── postgres        :5432   volume-backed
├── gateway         :9878 (FIX acceptor)  :7070 (REST/WS)
├── dashboard       :5173  (Vite served build, proxies /api to gateway)
└── sim-client      run on demand (docker compose run)
```

Everything shares a Docker network; the sim-client dials `gateway:9878`, the dashboard hits
`gateway:7070`, and the gateway connects to `postgres:5432`.

## 4. Data model

```sql
orders            -- one row per ClOrdID, mutable current state
  id (PK), cl_ord_id, order_id, symbol, side, ord_type,
  order_qty, limit_price, cum_qty, leaves_qty, avg_px,
  ord_status, tif, account, sender_comp_id, target_comp_id,
  created_at, updated_at

executions        -- immutable, one row per ExecutionReport with a fill
  id (PK), exec_id, cl_ord_id, order_id, exec_type, ord_status,
  last_qty, last_px, cum_qty, leaves_qty, avg_px, transact_time

fix_message_log   -- raw audit of every FIX message in/out
  id (PK), direction (IN/OUT), msg_type, cl_ord_id, seq_num,
  raw_message, logged_at
```

Full DDL in [`../db/init/01_schema.sql`](../db/init/01_schema.sql).

Key invariants enforced in code and asserted in tests:
- `cum_qty + leaves_qty = order_qty` at all times.
- `avg_px` is quantity-weighted across all fills for the order.
- `executions` is append-only; corrections are new rows, never updates.

## 5. FIX session configuration

Acceptor (gateway) `config/acceptor.cfg`:

```ini
[DEFAULT]
ConnectionType=acceptor
StartTime=00:00:00
EndTime=00:00:00            # 24h session, no scheduled logout
HeartBtInt=30
UseDataDictionary=Y
DataDictionary=FIX44.xml
ValidateUserDefinedFields=N
PersistMessages=Y
FileStorePath=data/store
FileLogPath=data/log

[SESSION]
BeginString=FIX.4.4
SenderCompID=GATEWAY
TargetCompID=SIMCLIENT
SocketAcceptPort=9878
```

The initiator mirrors this with `ConnectionType=initiator`, swapped comp IDs, and
`SocketConnectHost`/`SocketConnectPort`. Sequence numbers, gap fills, and resend requests
are handled by the QuickFIX engines on both sides; we don't reinvent them.

## 6. Threading & concurrency

- QuickFIX/J delivers messages on session threads. Each `NewOrderSingle` is handed to the
  matching engine, which is guarded per-symbol so a single book is never mutated
  concurrently (a `ReentrantLock` per symbol; independent symbols proceed in parallel).
- DB writes go through a connection pool (HikariCP). Executions are written before the
  outbound `ExecutionReport` is sent, so the audit log can never lag the wire.
- The WebSocket broadcast is fire-and-forget off the session thread via a bounded queue,
  so a slow dashboard client can never back-pressure order processing.

## 7. Error handling & rejects

| Failure | Response |
|---------|----------|
| Malformed / dictionary-invalid message | Session-level `Reject (35=3)` from QuickFIX/J |
| Unknown symbol, bad qty/price, unsupported `OrdType` | `ExecutionReport` `ExecType=8 (Rejected)`, `OrdStatus=8`, with `OrdRejReason` + `Text` |
| Cancel for unknown/already-done order | `OrderCancelReject (35=9)` with `CxlRejReason` |
| Duplicate `ClOrdID` | `ExecutionReport` rejected, `Text="Duplicate ClOrdID"` |

## 8. Local development

Run pieces without Docker for a tight edit loop:

```bash
# Postgres
docker compose up -d postgres

# Gateway
cd gateway && mvn compile exec:java

# Dashboard
cd dashboard && npm install && npm run dev

# Sim client
cd sim-client && pip install -r requirements.txt
python sim_client.py --scenario full-fill --host localhost --port 9878
```

## 9. Extensions (roadmap / interview talking points)

- Add **FIX 5.0 SP2 / FIXT.1.1** transport session support.
- **OrderCancelReplaceRequest (35=G)** with full amend-down/amend-up semantics.
- Market data (`MarketDataRequest` 35=V) publishing top-of-book from the engine.
- Risk pre-trade checks (max order size, fat-finger price collar, notional limits).
- Multi-session support (many clients, per-firm comp IDs) and drop-copy.
- Latency histograms and a Grafana/Prometheus dashboard.
