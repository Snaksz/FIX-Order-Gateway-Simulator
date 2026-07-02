import React, { useEffect, useMemo, useRef, useState } from "react";
import OrderBlotter from "./components/OrderBlotter.jsx";
import ExecutionTape from "./components/ExecutionTape.jsx";
import FillsChart from "./components/FillsChart.jsx";

const API_BASE = import.meta.env.VITE_API_BASE || "http://localhost:7070";
const WS_URL = API_BASE.replace(/^http/, "ws") + "/ws";

export default function App() {
  const [orders, setOrders] = useState([]);
  const [executions, setExecutions] = useState([]);
  const [connected, setConnected] = useState(false);
  const wsRef = useRef(null);

  // initial + periodic REST snapshot (fallback / cold-load)
  async function refresh() {
    try {
      const [o, e] = await Promise.all([
        fetch(`${API_BASE}/api/orders?limit=200`).then((r) => r.json()),
        fetch(`${API_BASE}/api/executions?limit=200`).then((r) => r.json()),
      ]);
      setOrders(o);
      setExecutions(e);
    } catch (_) {
      /* gateway not up yet */
    }
  }

  useEffect(() => {
    refresh();
    const poll = setInterval(refresh, 5000);
    return () => clearInterval(poll);
  }, []);

  // live WebSocket push
  useEffect(() => {
    let stop = false;
    function connect() {
      const ws = new WebSocket(WS_URL);
      wsRef.current = ws;
      ws.onopen = () => setConnected(true);
      ws.onclose = () => {
        setConnected(false);
        if (!stop) setTimeout(connect, 2000);
      };
      ws.onmessage = (msg) => {
        const evt = JSON.parse(msg.data);
        if (evt.type === "execution") {
          setExecutions((prev) => [normalizeExec(evt.data), ...prev].slice(0, 300));
        }
        // an order/execution changed -> pull fresh order state
        refresh();
      };
    }
    connect();
    return () => {
      stop = true;
      wsRef.current?.close();
    };
  }, []);

  const totalFilled = useMemo(
    () => executions.reduce((s, e) => s + Number(e.last_qty || e.lastQty || 0), 0),
    [executions]
  );
  const liveOrders = orders.filter((o) => o.ord_status === "0" || o.ord_status === "1").length;

  return (
    <div className="app">
      <header>
        <h1>FIX Order Gateway</h1>
        <span className="sub">OMS blotter &amp; execution tape · FIX 4.4</span>
        <span className={`status ${connected ? "on" : "off"}`}>
          {connected ? "● live" : "○ offline"}
        </span>
      </header>

      <div className="stats">
        <div className="stat"><div className="k">Orders</div><div className="v">{orders.length}</div></div>
        <div className="stat"><div className="k">Working</div><div className="v">{liveOrders}</div></div>
        <div className="stat"><div className="k">Executions</div><div className="v">{executions.length}</div></div>
        <div className="stat"><div className="k">Shares filled</div><div className="v">{totalFilled.toLocaleString()}</div></div>
      </div>

      <div className="grid">
        <div className="panel">
          <h2>Order Blotter</h2>
          <OrderBlotter orders={orders} />
        </div>
        <div>
          <div className="panel" style={{ marginBottom: 16 }}>
            <h2>Cumulative Fills</h2>
            <FillsChart executions={executions} />
          </div>
          <div className="panel">
            <h2>Execution Tape</h2>
            <ExecutionTape executions={executions} />
          </div>
        </div>
      </div>
    </div>
  );
}

// WS payload comes from the engine (camelCase); REST comes from DB (snake_case).
function normalizeExec(f) {
  return {
    exec_id: f.execId || "live",
    cl_ord_id: f.clOrdId,
    symbol: f.symbol,
    side: String(f.side),
    exec_type: "F",
    ord_status: String(f.ordStatus),
    last_qty: f.lastQty,
    last_px: f.lastPx,
    cum_qty: f.cumQty,
    avg_px: f.avgPx,
    transact_time: new Date().toISOString(),
  };
}
