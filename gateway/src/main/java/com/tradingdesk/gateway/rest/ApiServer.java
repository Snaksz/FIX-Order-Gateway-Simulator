package com.tradingdesk.gateway.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingdesk.gateway.db.Database;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Embedded REST + WebSocket API feeding the React dashboard.
 *   GET  /api/orders       recent orders (current state)
 *   GET  /api/executions   recent executions (fill tape)
 *   GET  /api/health       liveness
 *   WS   /ws               push feed of order/execution updates
 */
public class ApiServer {

    private final Database db;
    private final Javalin app;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Queue<WsContext> clients = new ConcurrentLinkedQueue<>();

    public ApiServer(Database db, int port) {
        this.db = db;
        this.app = Javalin.create(cfg -> cfg.plugins.enableCors(cors ->
                cors.add(it -> it.anyHost())));

        app.get("/api/health", ctx -> ctx.json(Map.of("status", "ok")));
        app.get("/api/orders", ctx ->
                ctx.json(db.recentOrders(queryLimit(ctx.queryParam("limit"), 200))));
        app.get("/api/executions", ctx ->
                ctx.json(db.recentExecutions(queryLimit(ctx.queryParam("limit"), 200))));

        app.ws("/ws", ws -> {
            ws.onConnect(clients::add);
            ws.onClose(ctx -> clients.remove(ctx));
            ws.onError(ctx -> clients.remove(ctx));
        });

        app.start(port);
    }

    /** Fire-and-forget broadcast of an event to all connected dashboards. Never blocks. */
    public void broadcast(String eventType, Object payload) {
        try {
            String json = mapper.writeValueAsString(Map.of("type", eventType, "data", payload));
            for (WsContext c : clients) {
                try {
                    c.send(json);
                } catch (Exception ignore) {
                    clients.remove(c);
                }
            }
        } catch (Exception e) {
            System.err.println("broadcast failed: " + e.getMessage());
        }
    }

    private int queryLimit(String raw, int def) {
        try { return raw == null ? def : Math.min(Integer.parseInt(raw), 1000); }
        catch (NumberFormatException e) { return def; }
    }

    public void stop() {
        app.stop();
    }
}
