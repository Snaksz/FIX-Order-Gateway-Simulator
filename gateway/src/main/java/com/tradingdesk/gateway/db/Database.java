package com.tradingdesk.gateway.db;

import com.tradingdesk.gateway.model.Order;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Thin persistence layer over PostgreSQL: orders, executions, and the FIX audit log. */
public class Database {

    private final HikariDataSource ds;

    public Database(String url, String user, String password) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url);
        cfg.setUsername(user);
        cfg.setPassword(password);
        cfg.setMaximumPoolSize(8);
        cfg.setPoolName("oms-pool");
        this.ds = new HikariDataSource(cfg);
    }

    /** Insert or update the order's current state (keyed by cl_ord_id). */
    public void upsertOrder(Order o) {
        String sql = """
            INSERT INTO orders (cl_ord_id, order_id, symbol, side, ord_type, order_qty,
                                limit_price, cum_qty, leaves_qty, avg_px, ord_status, tif,
                                account, sender_comp_id, target_comp_id, updated_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?, now())
            ON CONFLICT (cl_ord_id) DO UPDATE SET
                order_id = EXCLUDED.order_id,
                cum_qty = EXCLUDED.cum_qty,
                leaves_qty = EXCLUDED.leaves_qty,
                avg_px = EXCLUDED.avg_px,
                ord_status = EXCLUDED.ord_status,
                updated_at = now()
            """;
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, o.clOrdId);
            ps.setString(2, o.orderId);
            ps.setString(3, o.symbol);
            ps.setString(4, String.valueOf(o.side));
            ps.setString(5, String.valueOf(o.ordType));
            ps.setBigDecimal(6, o.orderQty);
            ps.setBigDecimal(7, o.limitPrice);
            ps.setBigDecimal(8, o.cumQty);
            ps.setBigDecimal(9, o.leavesQty);
            ps.setBigDecimal(10, o.avgPx);
            ps.setString(11, String.valueOf(o.ordStatus));
            ps.setString(12, String.valueOf(o.tif));
            ps.setString(13, o.account);
            ps.setString(14, o.senderCompId);
            ps.setString(15, o.targetCompId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("upsertOrder failed for " + o.clOrdId, e);
        }
    }

    public void insertExecution(String execId, String clOrdId, String orderId, char execType,
                                char ordStatus, BigDecimal lastQty, BigDecimal lastPx,
                                BigDecimal cumQty, BigDecimal leavesQty, BigDecimal avgPx) {
        String sql = """
            INSERT INTO executions (exec_id, cl_ord_id, order_id, exec_type, ord_status,
                                    last_qty, last_px, cum_qty, leaves_qty, avg_px)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (exec_id) DO NOTHING
            """;
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, execId);
            ps.setString(2, clOrdId);
            ps.setString(3, orderId);
            ps.setString(4, String.valueOf(execType));
            ps.setString(5, String.valueOf(ordStatus));
            ps.setBigDecimal(6, lastQty);
            ps.setBigDecimal(7, lastPx);
            ps.setBigDecimal(8, cumQty);
            ps.setBigDecimal(9, leavesQty);
            ps.setBigDecimal(10, avgPx);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("insertExecution failed for " + execId, e);
        }
    }

    public void logMessage(String direction, String msgType, String clOrdId,
                           Long seqNum, String raw) {
        String sql = """
            INSERT INTO fix_message_log (direction, msg_type, cl_ord_id, seq_num, raw_message)
            VALUES (?,?,?,?,?)
            """;
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, direction);
            ps.setString(2, msgType);
            ps.setString(3, clOrdId);
            if (seqNum != null) ps.setLong(4, seqNum); else ps.setNull(4, Types.BIGINT);
            ps.setString(5, raw);
            ps.executeUpdate();
        } catch (SQLException e) {
            // audit logging must never take down order processing
            System.err.println("logMessage failed: " + e.getMessage());
        }
    }

    /** Live orders (New / PartiallyFilled with leaves) — used to reload the book on startup. */
    public List<Order> loadLiveOrders() {
        List<Order> out = new ArrayList<>();
        String sql = "SELECT * FROM orders WHERE ord_status IN ('0','1') AND leaves_qty > 0";
        try (Connection c = ds.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(mapOrder(rs));
        } catch (SQLException e) {
            throw new RuntimeException("loadLiveOrders failed", e);
        }
        return out;
    }

    public List<Map<String, Object>> recentOrders(int limit) {
        return query("SELECT * FROM orders ORDER BY updated_at DESC LIMIT " + limit);
    }

    public List<Map<String, Object>> recentExecutions(int limit) {
        return query("SELECT * FROM executions ORDER BY transact_time DESC LIMIT " + limit);
    }

    private List<Map<String, Object>> query(String sql) {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = ds.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData md = rs.getMetaData();
            int n = md.getColumnCount();
            while (rs.next()) {
                var row = new java.util.LinkedHashMap<String, Object>();
                for (int i = 1; i <= n; i++) row.put(md.getColumnLabel(i), rs.getObject(i));
                out.add(row);
            }
        } catch (SQLException e) {
            throw new RuntimeException("query failed: " + sql, e);
        }
        return out;
    }

    private Order mapOrder(ResultSet rs) throws SQLException {
        Order o = new Order();
        o.clOrdId = rs.getString("cl_ord_id");
        o.orderId = rs.getString("order_id");
        o.symbol = rs.getString("symbol");
        o.side = rs.getString("side").charAt(0);
        o.ordType = rs.getString("ord_type").charAt(0);
        o.orderQty = rs.getBigDecimal("order_qty");
        o.limitPrice = rs.getBigDecimal("limit_price");
        o.cumQty = rs.getBigDecimal("cum_qty");
        o.leavesQty = rs.getBigDecimal("leaves_qty");
        o.avgPx = rs.getBigDecimal("avg_px");
        o.ordStatus = rs.getString("ord_status").charAt(0);
        o.tif = rs.getString("tif").charAt(0);
        return o;
    }

    public void close() {
        ds.close();
    }
}
