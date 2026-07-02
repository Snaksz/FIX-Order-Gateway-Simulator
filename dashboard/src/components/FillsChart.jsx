import React, { useMemo } from "react";
import {
  AreaChart, Area, XAxis, YAxis, Tooltip, ResponsiveContainer, CartesianGrid,
} from "recharts";

/** Cumulative shares filled over the recent execution stream. */
export default function FillsChart({ executions }) {
  const data = useMemo(() => {
    const fills = executions
      .filter((e) => Number(e.last_qty) > 0)
      .slice()
      .reverse(); // oldest first
    let cum = 0;
    return fills.map((e, i) => {
      cum += Number(e.last_qty) || 0;
      return { i: i + 1, cum, t: new Date(e.transact_time).toLocaleTimeString() };
    });
  }, [executions]);

  if (data.length === 0) {
    return <div style={{ color: "var(--muted)", fontSize: 13, padding: "24px 0", textAlign: "center" }}>No fills to chart yet.</div>;
  }

  return (
    <ResponsiveContainer width="100%" height={160}>
      <AreaChart data={data} margin={{ top: 4, right: 8, bottom: 0, left: -12 }}>
        <defs>
          <linearGradient id="g" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="#4c9aff" stopOpacity={0.5} />
            <stop offset="100%" stopColor="#4c9aff" stopOpacity={0} />
          </linearGradient>
        </defs>
        <CartesianGrid stroke="#2a3240" vertical={false} />
        <XAxis dataKey="t" tick={{ fill: "#8b93a3", fontSize: 11 }} minTickGap={40} />
        <YAxis tick={{ fill: "#8b93a3", fontSize: 11 }} />
        <Tooltip
          contentStyle={{ background: "#1e2530", border: "1px solid #2a3240", borderRadius: 8, color: "#e6e9ef" }}
          labelStyle={{ color: "#8b93a3" }}
        />
        <Area type="monotone" dataKey="cum" stroke="#4c9aff" strokeWidth={2} fill="url(#g)" name="Cum shares" />
      </AreaChart>
    </ResponsiveContainer>
  );
}
