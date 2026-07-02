import React from "react";

const SIDE = { "1": "Buy", "2": "Sell" };

function fmt(t) {
  try { return new Date(t).toLocaleTimeString(); } catch { return ""; }
}
function num(v, d = 2) {
  const n = Number(v);
  return Number.isFinite(n) ? n.toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d }) : "—";
}

export default function ExecutionTape({ executions }) {
  return (
    <div className="tape">
      <table>
        <thead>
          <tr><th>Time</th><th>Symbol</th><th>Side</th><th>LastQty</th><th>LastPx</th><th>CumQty</th></tr>
        </thead>
        <tbody>
          {executions.length === 0 && (
            <tr><td colSpan={6} style={{ textAlign: "center", color: "var(--muted)" }}>Waiting for fills…</td></tr>
          )}
          {executions
            .filter((e) => Number(e.last_qty) > 0)
            .map((e, i) => (
              <tr key={e.exec_id || i}>
                <td>{fmt(e.transact_time)}</td>
                <td>{e.symbol}</td>
                <td className={e.side === "1" ? "side-buy" : "side-sell"}>{SIDE[e.side] || e.side}</td>
                <td>{num(e.last_qty, 0)}</td>
                <td>{num(e.last_px)}</td>
                <td>{num(e.cum_qty, 0)}</td>
              </tr>
            ))}
        </tbody>
      </table>
    </div>
  );
}
