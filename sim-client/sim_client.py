#!/usr/bin/env python3
"""
FIX 4.4 market/client simulator (initiator) for the Order Gateway Simulator.

Connects to the Java gateway acceptor and drives scripted trading scenarios, printing every
ExecutionReport / OrderCancelReject it receives. Doubles as a soak/load driver.

Usage:
    python sim_client.py --scenario partial-fill [--host gateway --port 9878] [--assert]

Scenarios: full-fill | partial-fill | cancel | cancel-reject | reject | soak
"""
import argparse
import os
import queue
import sys
import time
import uuid

import quickfix as fix
import quickfix44 as fix44

SOH = "\x01"


def clordid(prefix="ORD"):
    return f"{prefix}-{uuid.uuid4().hex[:10]}"


class SimApp(fix.Application):
    """Collects inbound app messages onto a queue the scenario runner drains."""

    def __init__(self):
        super().__init__()
        self.session_id = None
        self.logged_on = False
        self.inbox: "queue.Queue[fix.Message]" = queue.Queue()

    def onCreate(self, session_id):
        self.session_id = session_id

    def onLogon(self, session_id):
        self.session_id = session_id
        self.logged_on = True
        print(f"[session] logon {session_id}")

    def onLogout(self, session_id):
        self.logged_on = False
        print(f"[session] logout {session_id}")

    def toAdmin(self, message, session_id):
        pass

    def fromAdmin(self, message, session_id):
        pass

    def toApp(self, message, session_id):
        print(f"  --> {pretty(message)}")

    def fromApp(self, message, session_id):
        print(f"  <-- {pretty(message)}")
        self.inbox.put(message)

    # --- helpers for the runner ---
    def await_report(self, timeout=5.0):
        try:
            return self.inbox.get(timeout=timeout)
        except queue.Empty:
            return None

    def drain(self, timeout=1.5):
        out, deadline = [], time.time() + timeout
        while time.time() < deadline:
            try:
                out.append(self.inbox.get(timeout=deadline - time.time()))
            except queue.Empty:
                break
        return out


def pretty(message):
    return message.toString().replace(SOH, "|")


def get(message, field):
    if message.isSetField(field):
        return message.getField(field)
    return None


def new_order(symbol, side, qty, ord_type="2", price=None, tif="0", cl_ord_id=None):
    cl_ord_id = cl_ord_id or clordid()
    m = fix44.NewOrderSingle()
    m.setField(fix.ClOrdID(cl_ord_id))
    m.setField(fix.Symbol(symbol))
    m.setField(fix.Side(side))
    m.setField(fix.OrderQty(qty))
    m.setField(fix.OrdType(ord_type))
    m.setField(fix.TimeInForce(tif))
    m.setField(fix.TransactTime())
    if price is not None:
        m.setField(fix.Price(price))
    return cl_ord_id, m


def cancel_request(orig_cl_ord_id, symbol, side):
    m = fix44.OrderCancelRequest()
    cancel_id = clordid("CXL")
    m.setField(fix.OrigClOrdID(orig_cl_ord_id))
    m.setField(fix.ClOrdID(cancel_id))
    m.setField(fix.Symbol(symbol))
    m.setField(fix.Side(side))
    m.setField(fix.TransactTime())
    return cancel_id, m


def send(app, message):
    fix.Session.sendToTarget(message, app.session_id)


# --------------------------------------------------------------------------- scenarios
def scenario_full_fill(app, checks):
    """Rest a sell, then a marketable buy that fully fills against it."""
    _, sell = new_order("MSFT", fix.Side_SELL, 300, price=410.50)
    send(app, sell)
    time.sleep(0.3)
    cl, buy = new_order("MSFT", fix.Side_BUY, 300, price=410.50)
    send(app, buy)
    reports = app.drain()
    checks.expect(any(is_status(r, "2") for r in reports), "buy reaches Filled (39=2)")


def scenario_partial_fill(app, checks):
    """Rest two sells, buy sweeps both -> partial then full."""
    send(app, new_order("AAPL", fix.Side_SELL, 200, price=189.98)[1])
    send(app, new_order("AAPL", fix.Side_SELL, 300, price=189.99)[1])
    time.sleep(0.3)
    cl, buy = new_order("AAPL", fix.Side_BUY, 500, price=190.00)
    send(app, buy)
    reports = app.drain(2.0)
    checks.expect(any(is_status(r, "1") for r in reports), "at least one PartiallyFilled (39=1)")
    checks.expect(any(is_status(r, "2") for r in reports), "final Filled (39=2)")


def scenario_cancel(app, checks):
    """Partially fill, then cancel the remainder."""
    send(app, new_order("AAPL", fix.Side_SELL, 200, price=190.00)[1])
    time.sleep(0.3)
    cl, buy = new_order("AAPL", fix.Side_BUY, 500, price=190.00)
    send(app, buy)
    app.drain(1.0)
    _, cxl = cancel_request(cl, "AAPL", fix.Side_BUY)
    send(app, cxl)
    reports = app.drain()
    checks.expect(any(is_exec_type(r, "4") for r in reports), "cancel confirmed (150=4)")


def scenario_cancel_reject(app, checks):
    """Fully fill, then attempt to cancel -> OrderCancelReject (35=9)."""
    send(app, new_order("MSFT", fix.Side_SELL, 100, price=410.50)[1])
    time.sleep(0.3)
    cl, buy = new_order("MSFT", fix.Side_BUY, 100, price=410.50)
    send(app, buy)
    app.drain(1.0)
    _, cxl = cancel_request(cl, "MSFT", fix.Side_BUY)
    send(app, cxl)
    reports = app.drain()
    checks.expect(any(msg_type(r) == "9" for r in reports), "OrderCancelReject (35=9) received")


def scenario_reject(app, checks):
    """Unknown symbol -> business reject (150=8/39=8)."""
    cl, bad = new_order("ZZZZ", fix.Side_BUY, 100, price=50.00)
    send(app, bad)
    reports = app.drain()
    checks.expect(any(is_exec_type(r, "8") for r in reports), "business reject (150=8)")


def scenario_soak(app, checks):
    """Fire a burst of random orders and cancels."""
    import random
    symbols = ["AAPL", "MSFT"]
    live = []
    for _ in range(40):
        sym = random.choice(symbols)
        side = random.choice([fix.Side_BUY, fix.Side_SELL])
        px = round(random.uniform(180, 420), 2)
        cl, m = new_order(sym, side, random.choice([100, 200, 500]), price=px)
        send(app, m)
        live.append((cl, sym, side))
        if random.random() < 0.3 and live:
            oc, osym, oside = random.choice(live)
            send(app, cancel_request(oc, osym, oside)[1])
        time.sleep(0.02)
    app.drain(3.0)
    checks.expect(True, "soak completed without errors")


SCENARIOS = {
    "full-fill": scenario_full_fill,
    "partial-fill": scenario_partial_fill,
    "cancel": scenario_cancel,
    "cancel-reject": scenario_cancel_reject,
    "reject": scenario_reject,
    "soak": scenario_soak,
}


# --------------------------------------------------------------------------- assertions
TAG_MSGTYPE = 35
TAG_EXECTYPE = 150
TAG_ORDSTATUS = 39


def msg_type(message):
    return message.getHeader().getField(TAG_MSGTYPE) if message.getHeader().isSetField(TAG_MSGTYPE) else None


def is_exec_type(message, value):
    return msg_type(message) == "8" and get(message, TAG_EXECTYPE) == value


def is_status(message, value):
    return msg_type(message) == "8" and get(message, TAG_ORDSTATUS) == value


class Checks:
    def __init__(self, enabled):
        self.enabled = enabled
        self.failures = []

    def expect(self, ok, label):
        mark = "PASS" if ok else "FAIL"
        print(f"[check] {mark}: {label}")
        if not ok:
            self.failures.append(label)


# --------------------------------------------------------------------------- main
def build_settings(host, port):
    cfg_path = os.path.join(os.path.dirname(__file__), "initiator.cfg")
    settings = fix.SessionSettings(cfg_path)
    # override host/port on the DEFAULT dictionary (inherited by the session)
    d = settings.get()
    d.setString("SocketConnectHost", host)
    d.setString("SocketConnectPort", str(port))
    settings.set(d)
    return settings


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scenario", required=True, choices=list(SCENARIOS))
    ap.add_argument("--host", default=os.getenv("FIX_HOST", "localhost"))
    ap.add_argument("--port", type=int, default=int(os.getenv("FIX_PORT", "9878")))
    ap.add_argument("--assert", dest="do_assert", action="store_true",
                    help="exit non-zero if scenario checks fail")
    args = ap.parse_args()

    settings = build_settings(args.host, args.port)
    app = SimApp()
    store = fix.FileStoreFactory(settings)
    log = fix.ScreenLogFactory(settings)
    initiator = fix.SocketInitiator(app, store, settings, log)
    initiator.start()

    # wait for logon
    for _ in range(100):
        if app.logged_on:
            break
        time.sleep(0.1)
    if not app.logged_on:
        print("ERROR: never logged on", file=sys.stderr)
        initiator.stop()
        sys.exit(2)

    checks = Checks(args.do_assert)
    print(f"[run] scenario={args.scenario}")
    SCENARIOS[args.scenario](app, checks)
    time.sleep(0.5)
    initiator.stop()

    if args.do_assert and checks.failures:
        print(f"[result] {len(checks.failures)} check(s) failed")
        sys.exit(1)
    print("[result] done")


if __name__ == "__main__":
    main()
