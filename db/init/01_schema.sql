-- FIX Order Gateway Simulator — schema
-- Loaded automatically by the postgres container on first start.

CREATE TABLE IF NOT EXISTS orders (
    id              BIGSERIAL PRIMARY KEY,
    cl_ord_id       TEXT NOT NULL UNIQUE,
    order_id        TEXT,                       -- gateway-assigned OrderID (37)
    symbol          TEXT NOT NULL,
    side            CHAR(1) NOT NULL,           -- 1=Buy, 2=Sell
    ord_type        CHAR(1) NOT NULL,           -- 1=Market, 2=Limit
    order_qty       NUMERIC(18,4) NOT NULL CHECK (order_qty > 0),
    limit_price     NUMERIC(18,4),
    cum_qty         NUMERIC(18,4) NOT NULL DEFAULT 0,
    leaves_qty      NUMERIC(18,4) NOT NULL DEFAULT 0,
    avg_px          NUMERIC(18,6) NOT NULL DEFAULT 0,
    ord_status      CHAR(1) NOT NULL,           -- 0 New,1 PartiallyFilled,2 Filled,4 Canceled,8 Rejected
    tif             CHAR(1) NOT NULL DEFAULT '0',
    account         TEXT,
    sender_comp_id  TEXT,
    target_comp_id  TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT qty_invariant CHECK (cum_qty + leaves_qty = order_qty OR ord_status IN ('4','8'))
);

CREATE INDEX IF NOT EXISTS idx_orders_symbol_status ON orders(symbol, ord_status);
CREATE INDEX IF NOT EXISTS idx_orders_updated_at ON orders(updated_at DESC);

CREATE TABLE IF NOT EXISTS executions (
    id            BIGSERIAL PRIMARY KEY,
    exec_id       TEXT NOT NULL UNIQUE,         -- ExecID (17)
    cl_ord_id     TEXT NOT NULL,
    order_id      TEXT,
    exec_type     CHAR(1) NOT NULL,             -- 150
    ord_status    CHAR(1) NOT NULL,             -- 39
    last_qty      NUMERIC(18,4) NOT NULL DEFAULT 0,
    last_px       NUMERIC(18,4) NOT NULL DEFAULT 0,
    cum_qty       NUMERIC(18,4) NOT NULL DEFAULT 0,
    leaves_qty    NUMERIC(18,4) NOT NULL DEFAULT 0,
    avg_px        NUMERIC(18,6) NOT NULL DEFAULT 0,
    transact_time TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_exec_cl_ord_id ON executions(cl_ord_id);
CREATE INDEX IF NOT EXISTS idx_exec_transact_time ON executions(transact_time DESC);

CREATE TABLE IF NOT EXISTS fix_message_log (
    id           BIGSERIAL PRIMARY KEY,
    direction    CHAR(3) NOT NULL,              -- IN / OUT
    msg_type     TEXT NOT NULL,                 -- 35=
    cl_ord_id    TEXT,
    seq_num      BIGINT,
    raw_message  TEXT NOT NULL,
    logged_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_log_cl_ord_id ON fix_message_log(cl_ord_id);
CREATE INDEX IF NOT EXISTS idx_log_logged_at ON fix_message_log(logged_at DESC);

-- Seed a little resting liquidity so the very first client order can trade.
-- (The gateway also lets the sim-client post resting orders; this is a convenience.)
INSERT INTO orders (cl_ord_id, order_id, symbol, side, ord_type, order_qty,
                    limit_price, cum_qty, leaves_qty, ord_status, tif)
VALUES
  ('SEED-AAPL-SELL', 'GW-SEED-1', 'AAPL', '2', '2', 1000, 189.99, 0, 1000, '0', '0'),
  ('SEED-MSFT-SELL', 'GW-SEED-2', 'MSFT', '2', '2', 1000, 410.50, 0, 1000, '0', '0')
ON CONFLICT (cl_ord_id) DO NOTHING;
