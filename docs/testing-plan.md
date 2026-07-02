# Testing Plan

Testing mirrors how a desk gains confidence in an order gateway: prove the **protocol**,
prove the **state machine**, prove the **matching math**, then prove the **whole path**.

## 1. Unit tests (JUnit 5 — gateway)

| Area | Cases |
|------|-------|
| Order state machine | Every legal transition; every illegal transition rejected; terminal states immutable |
| Quantity invariants | `cumQty + leavesQty == orderQty` after each event; `avgPx` weighted correctly across N fills |
| Validation | Unknown symbol, `qty<=0`, negative/zero price on limit, unsupported `OrdType`, duplicate `ClOrdID` |
| Matching engine | Price priority; time priority on ties; partial then full; market order sweep; IOC remainder canceled; no fill when non-marketable |

## 2. FIX message / conformance tests

- **Round-trip encode/decode**: build each message type, serialize, re-parse, assert field
  equality. Validate against the FIX44 data dictionary.
- **Required-tag enforcement**: strip a required tag (e.g. `38 OrderQty`) → expect session
  `Reject (35=3)` with `SessionRejectReason=1`.
- **ExecType/OrdStatus correctness**: assert the exact `150`/`39` pairing for ack, partial,
  fill, cancel, reject per `docs/fix-messages.md`.
- **Sequence numbers**: force a gap and assert a `ResendRequest (35=2)` is issued and the
  replay/gap-fill resolves it (QuickFIX/J behavior, asserted at the app boundary).

## 3. Integration tests (Testcontainers)

Spin up PostgreSQL in a container; start the gateway; assert:

- After an ack, `orders` has one row in `New` with correct `leaves_qty`.
- After fills, `executions` has the right rows and `orders.avg_px`/`cum_qty` match.
- `fix_message_log` captures both `IN` and `OUT` for every message.
- Invariant check query returns zero violations:
  ```sql
  SELECT * FROM orders WHERE cum_qty + leaves_qty <> order_qty;
  ```

## 4. End-to-end scenario tests (Python sim-client)

The sim-client drives the real acceptor over a FIX socket. Each scenario asserts on the
`ExecutionReport`s it receives back:

| `--scenario` | Asserts |
|--------------|---------|
| `full-fill` | ack then `150=F/39=2`, `leaves=0` |
| `partial-fill` | ack, ≥1 `39=1`, final `39=2`, weighted avg px |
| `cancel` | ack, partial, then `150=4/39=4`, filled qty retained |
| `cancel-reject` | cancel on filled order → `35=9` with reason |
| `reject` | invalid order → `150=8/39=8` with `OrdRejReason` |
| `soak` | N random orders/cancels; invariants hold; no unacked orders |

Run: `docker compose run --rm sim-client --scenario partial-fill --assert`

## 5. Property / fuzz testing

- Generate random valid order streams (Hypothesis on the Python side); after draining,
  assert global invariants: every order terminal or live-with-leaves, `Σ executions.last_qty
  == orders.cum_qty` per order, no negative leaves.

## 6. Non-functional smoke

- **Throughput**: sim-client `soak` at increasing rates; log gateway processing latency
  (recv → ExecutionReport sent) percentiles.
- **Resilience**: kill and restart the initiator mid-session; assert clean logon and
  sequence recovery. Restart the gateway; assert order state reloads from PostgreSQL.

## 7. CI

GitHub Actions matrix:
1. `mvn verify` (unit + Testcontainers integration).
2. `pytest` for the sim-client scenario harness against a compose-brought-up gateway.
3. `npm run build` + lint for the dashboard.

## Commands

```bash
# Java unit + integration
cd gateway && mvn verify

# Python scenarios (gateway must be up)
cd sim-client && pytest

# Dashboard
cd dashboard && npm test && npm run build
```
