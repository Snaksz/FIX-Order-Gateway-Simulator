import React from "react";

const STATUS = { "0": "New", "1": "Partial", "2": "Filled", "4": "Canceled", "8": "Rejected" };
const SIDE = { "1": "Buy", "2": "Sell" };

function num(v, d = 2) {
  const n = Number(v);
  return Number.isFinite(n) ? n.toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d }) : "—";
}

export default function OrderBlotter({ orders }) {
  return (
    <table>
      <thead>
        <tr>
          <th>ClOrdID</th><th>Symbol</th><th>Side</th><th>Qty</th>
          <th>Limit</th><th>Filled</th><th>Leaves</th><th>AvgPx</th><th>Status</th>
        </tr>
      </thead>
      <tbody>
        {orders.length === 0 && (
          <tr><td colSpan={9} style={{ textAlign: "center", color: "var(--muted)" }}>No orders yet — run the sim-client.</td></tr>
        )}
        {orders.map((o) => (
          <tr key={o.cl_ord_id}>
            <td>{o.cl_ord_id}</td>
            <td>{o.symbol}</td>
            <td className={o.side === "1" ? "side-buy" : "side-sell"}>{SIDE[o.side] || o.side}</td>
            <td>{num(o.order_qty, 0)}</td>
            <td>{o.limit_price ? num(o.limit_price) : "MKT"}</td>
            <td>{num(o.cum_qty, 0)}</td>
            <td>{num(o.leaves_qty, 0)}</td>
            <td>{Number(o.avg_px) > 0 ? num(o.avg_px) : "—"}</td>
            <td><span className={`badge st-${o.ord_status}`}>{STATUS[o.ord_status] || o.ord_status}</span></td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
