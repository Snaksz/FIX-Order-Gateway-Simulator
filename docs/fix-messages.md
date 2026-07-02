# FIX 4.4 Message Examples

FIX messages are `tag=value` pairs delimited by the SOH byte (`0x01`). Below, SOH is shown
as `|` for readability. Field order shown is illustrative; the engine builds them per the
FIX44 data dictionary. Common tags:

| Tag | Name | Notes |
|-----|------|-------|
| 8 | BeginString | `FIX.4.4` |
| 9 | BodyLength | computed |
| 35 | MsgType | `D`=NewOrderSingle, `8`=ExecutionReport, `F`=Cancel, `9`=CancelReject, `3`=Reject |
| 34 | MsgSeqNum | per-session sequence |
| 49/56 | Sender/TargetCompID | routing |
| 52 | SendingTime | UTC |
| 11 | ClOrdID | client order id (unique per order) |
| 37 | OrderID | gateway-assigned id |
| 17 | ExecID | unique per execution report |
| 150 | ExecType | see below |
| 39 | OrdStatus | see below |
| 55 | Symbol | e.g. `AAPL` |
| 54 | Side | `1`=Buy, `2`=Sell |
| 38 | OrderQty | |
| 40 | OrdType | `1`=Market, `2`=Limit |
| 44 | Price | limit price |
| 59 | TimeInForce | `0`=Day, `1`=GTC, `3`=IOC |
| 32/31 | LastQty / LastPx | this fill |
| 14/151 | CumQty / LeavesQty | running totals |
| 6 | AvgPx | qty-weighted |
| 58 | Text | free text (reject reason) |
| 103 | OrdRejReason | coded reject reason |

**ExecType (150) / OrdStatus (39) values used:**
`0`=New, `1`=PartialFill (150) / PartiallyFilled (39), `2`=Fill/Filled,
`4`=Canceled, `8`=Rejected, `F`=Trade (150, FIX4.4 fill), `C`=Expired.

> Note: in FIX 4.4 the fill `ExecType` is `F` (Trade); `OrdStatus` distinguishes partial
> (`1`) vs full (`2`). Older 4.2 examples use `ExecType` `1`/`2` directly. This project
> targets 4.4, so fills use `150=F`.

---

## 1. New order — Buy 500 AAPL @ 190.00 Limit Day

**Client → Gateway** (`35=D`)

```
8=FIX.4.4|9=...|35=D|34=2|49=SIMCLIENT|56=GATEWAY|52=20260701-14:30:00.123|
11=ORD-1001|55=AAPL|54=1|38=500|40=2|44=190.00|59=0|60=20260701-14:30:00.100|10=...|
```

## 2. Order acknowledgement (New)

**Gateway → Client** (`35=8`, `150=0`, `39=0`)

```
8=FIX.4.4|9=...|35=8|34=2|49=GATEWAY|56=SIMCLIENT|52=20260701-14:30:00.130|
11=ORD-1001|37=GW-000045|17=EX-000001|150=0|39=0|55=AAPL|54=1|38=500|
40=2|44=190.00|32=0|31=0|14=0|151=500|6=0|60=20260701-14:30:00.130|10=...|
```

`LeavesQty(151)=500`, `CumQty(14)=0` — the order is live and resting on the book.

## 3. Partial fill — 200 of 500 executed @ 189.98

**Gateway → Client** (`35=8`, `150=F`, `39=1`)

```
8=FIX.4.4|9=...|35=8|34=3|49=GATEWAY|56=SIMCLIENT|52=20260701-14:30:05.000|
11=ORD-1001|37=GW-000045|17=EX-000002|150=F|39=1|55=AAPL|54=1|38=500|
32=200|31=189.98|14=200|151=300|6=189.98|60=20260701-14:30:05.000|10=...|
```

`LastQty(32)=200 @ LastPx(31)=189.98`; `CumQty=200`, `LeavesQty=300`, `AvgPx=189.98`.

## 4. Full fill — remaining 300 executed @ 189.99

**Gateway → Client** (`35=8`, `150=F`, `39=2`)

```
8=FIX.4.4|9=...|35=8|34=4|49=GATEWAY|56=SIMCLIENT|52=20260701-14:30:06.000|
11=ORD-1001|37=GW-000045|17=EX-000003|150=F|39=2|55=AAPL|54=1|38=500|
32=300|31=189.99|14=500|151=0|6=189.986|60=20260701-14:30:06.000|10=...|
```

`LeavesQty=0`, `CumQty=500`, order is `Filled`. `AvgPx=189.986` = (200·189.98 + 300·189.99)/500.

## 5. Cancel request and confirmation

**Client → Gateway** (`35=F` OrderCancelRequest)

```
8=FIX.4.4|9=...|35=F|34=5|49=SIMCLIENT|56=GATEWAY|52=20260701-14:31:00.000|
41=ORD-1001|11=CXL-2001|55=AAPL|54=1|60=20260701-14:31:00.000|10=...|
```

`OrigClOrdID(41)` points at the order to cancel; `ClOrdID(11)` is the cancel's own id.

**Gateway → Client** — cancel accepted (`35=8`, `150=4`, `39=4`)

```
8=FIX.4.4|9=...|35=8|34=6|49=GATEWAY|56=SIMCLIENT|52=20260701-14:31:00.050|
11=CXL-2001|41=ORD-1001|37=GW-000045|17=EX-000004|150=4|39=4|55=AAPL|54=1|
38=500|32=0|31=0|14=200|151=0|6=189.98|60=20260701-14:31:00.050|10=...|
```

Any already-filled quantity (`CumQty=200`) is retained; the remaining `300` is canceled,
`LeavesQty=0`, `OrdStatus=Canceled`.

## 6. Cancel reject — order already done / unknown

**Gateway → Client** (`35=9` OrderCancelReject)

```
8=FIX.4.4|9=...|35=9|34=7|49=GATEWAY|56=SIMCLIENT|52=20260701-14:31:05.000|
11=CXL-2002|41=ORD-1001|37=GW-000045|39=2|434=1|102=0|
58=Too late to cancel: order already filled|10=...|
```

`CxlRejResponseTo(434)=1` (cancel request), `CxlRejReason(102)=0` (too late), `39=2` shows
the order's actual current status.

## 7. Business reject — invalid new order (unknown symbol)

**Gateway → Client** (`35=8`, `150=8`, `39=8`)

```
8=FIX.4.4|9=...|35=8|34=8|49=GATEWAY|56=SIMCLIENT|52=20260701-14:32:00.000|
11=ORD-1099|37=NONE|17=EX-000005|150=8|39=8|55=ZZZZ|54=1|38=100|40=2|44=50.00|
103=1|58=Unknown symbol ZZZZ|60=20260701-14:32:00.000|10=...|
```

`OrdRejReason(103)=1` (unknown symbol). Other coded reasons used: `2`=exchange closed,
`3`=order exceeds limit, `5`=unknown order, `6`=duplicate order, `11`=unsupported order
characteristic.

## 8. Session-level reject — malformed message

**Gateway → Client** (`35=3` Reject) — emitted by QuickFIX/J for dictionary violations

```
8=FIX.4.4|9=...|35=3|34=9|49=GATEWAY|56=SIMCLIENT|52=20260701-14:33:00.000|
45=12|373=1|58=Required tag missing|371=38|10=...|
```

`RefSeqNum(45)`, `SessionRejectReason(373)=1` (required tag missing), `RefTagID(371)=38`
(OrderQty). This is protocol-level, distinct from the business reject in §7.

---

## Reading the log

Every message above is persisted verbatim in `fix_message_log` with a `direction` of `IN`
or `OUT`. To trace one order's full lifecycle:

```sql
SELECT direction, msg_type, seq_num, logged_at, raw_message
FROM fix_message_log
WHERE cl_ord_id IN ('ORD-1001', 'CXL-2001')
ORDER BY logged_at;
```
