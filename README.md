# FIX Order Gateway Simulator

A realistic **electronic-trading / OMS** simulator built around the **FIX 4.4** protocol.
It models the path an equity order actually travels on a trading desk: a client sends a
`NewOrderSingle` over a FIX session, a gateway validates and books it, a matching engine
generates **acknowledgements, partial fills, full fills, cancels, and rejects**, and every
state change is emitted as a FIX **ExecutionReport** and streamed to a live dashboard.

> Built as a portfolio project for **Electronic Trading / Order Management System (OMS)**
> desk roles. It demonstrates hands-on FIX session management, order lifecycle modeling,
> exchange-style matching, and the full-stack plumbing (DB + API + UI) that surrounds a
> real trading system.

---

## What it demonstrates

- **FIX protocol fluency** — sessions (logon/heartbeat/resend), message construction and
  parsing, sequence numbers, and the core equity order message set.
- **Order lifecycle / OMS state machine** — `New → PartiallyFilled → Filled`,
  `PendingCancel → Canceled`, and `Rejected`, with correct `OrdStatus`/`ExecType` on every
  `ExecutionReport`.
- **Matching engine** — a price/time-priority limit order book that produces realistic
  partial and full fills.
- **Production-shaped architecture** — persistent order/execution store (PostgreSQL),
  a REST/WebSocket API, a React blotter, and everything wired together with Docker Compose.

## Tech stack

| Layer | Technology | Why |
|-------|-----------|-----|
| FIX acceptor / gateway | **Java 17 + QuickFIX/J** | The de-facto engine used on real desks |
| Market / client simulator | **Python 3.11 + `quickfix`** | Drives orders as a FIX initiator; easy to script scenarios |
| Persistence | **PostgreSQL 16** | Orders, executions, and FIX message audit log |
| API | Embedded **Javalin** (REST + WebSocket) | Feeds the dashboard |
| Dashboard | **React + Vite + Recharts** | Live order blotter and execution tape |
| Orchestration | **Docker Compose** | One command brings up the whole stack |

## Architecture at a glance

```
┌──────────────────┐   FIX 4.4 (TCP)   ┌───────────────────────────┐
│  Python sim      │  NewOrderSingle   │   Java Gateway (QuickFIX/J)│
│  client          │ ────────────────▶ │   ┌─────────────────────┐ │
│  (FIX initiator) │                   │   │ Session / validation│ │
│                  │ ◀──────────────── │   ├─────────────────────┤ │
│  scenarios:      │  ExecutionReport  │   │ Matching engine     │ │
│  fills, cancels, │  (ack/fill/reject)│   │ (price/time book)   │ │
│  rejects         │                   │   ├─────────────────────┤ │
└──────────────────┘                   │   │ OrderRepository     │ │
                                        │   └──────────┬──────────┘ │
                                        │  Javalin REST + WS API    │
                                        └────────┬─────────┬────────┘
                                                 │         │
                                          ┌──────▼───┐  ┌──▼──────────┐
                                          │PostgreSQL│  │React blotter│
                                          │orders /  │  │+ exec tape  │
                                          │execs /log│  │(live WS)    │
                                          └──────────┘  └─────────────┘
```

Full detail in [`docs/system-design.md`](docs/system-design.md).

## Quick start

```bash
cp .env.example .env
docker compose up --build          # brings up postgres, gateway, dashboard

# in another terminal — run a scripted trading scenario
docker compose run --rm sim-client --scenario partial-fill
```

Then open the dashboard at **http://localhost:5173**. Orders and executions appear live as
the simulator sends them.

Local (non-Docker) dev instructions are in [`docs/system-design.md`](docs/system-design.md#local-development).

## Documentation

| Doc | Contents |
|-----|----------|
| [`docs/system-design.md`](docs/system-design.md) | Components, data model, sequence numbers, threading, deployment |
| [`docs/fix-messages.md`](docs/fix-messages.md) | Annotated FIX message examples for every workflow |
| [`docs/workflows.md`](docs/workflows.md) | Core order-lifecycle workflows and the OMS state machine |
| [`docs/testing-plan.md`](docs/testing-plan.md) | Unit, integration, protocol-conformance, and scenario tests |
| [`docs/resume.md`](docs/resume.md) | Resume bullets + interview talking points |

## Repository layout

```
.
├── gateway/       Java QuickFIX/J acceptor: session, matching engine, REST/WS API
├── sim-client/    Python quickfix initiator: scripted order scenarios
├── db/init/       PostgreSQL schema (orders, executions, fix_message_log)
├── dashboard/     React + Vite live order blotter & execution tape
├── docs/          Design, FIX examples, workflows, testing, resume
└── docker-compose.yml
```

## License

MIT — sample/educational project.
