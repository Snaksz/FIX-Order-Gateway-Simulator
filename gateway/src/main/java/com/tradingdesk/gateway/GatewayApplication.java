package com.tradingdesk.gateway;

import com.tradingdesk.gateway.db.Database;
import com.tradingdesk.gateway.engine.MatchingEngine;
import com.tradingdesk.gateway.model.Order;
import com.tradingdesk.gateway.rest.ApiServer;
import quickfix.*;

import java.io.InputStream;

/**
 * Entry point. Boots PostgreSQL access, the REST/WebSocket API, the matching engine, and the
 * QuickFIX/J acceptor, then reloads any live orders from the DB so the book survives restarts.
 */
public class GatewayApplication {

    public static void main(String[] args) throws Exception {
        String dbUrl = env("DB_URL", "jdbc:postgresql://localhost:5432/oms");
        String dbUser = env("DB_USER", "oms");
        String dbPass = env("DB_PASSWORD", "oms");
        int apiPort = Integer.parseInt(env("API_PORT", "7070"));
        int fixPort = Integer.parseInt(env("FIX_ACCEPT_PORT", "9878"));

        Database db = new Database(dbUrl, dbUser, dbPass);
        ApiServer api = new ApiServer(db, apiPort);
        MatchingEngine engine = new MatchingEngine();

        // reload live orders so the book is warm after a restart
        for (Order o : db.loadLiveOrders()) engine.seedResting(o);
        System.out.println("Gateway API on :" + apiPort + ", FIX acceptor on :" + fixPort);

        FixApplication app = new FixApplication(engine, db, api);
        SessionSettings settings = loadSettings(fixPort);

        MessageStoreFactory storeFactory = new FileStoreFactory(settings);
        LogFactory logFactory = new ScreenLogFactory(true, true, true);
        MessageFactory messageFactory = new DefaultMessageFactory();

        Acceptor acceptor = new SocketAcceptor(app, storeFactory, settings, logFactory, messageFactory);
        acceptor.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            acceptor.stop();
            api.stop();
            db.close();
        }));

        Thread.currentThread().join(); // keep the JVM alive
    }

    private static SessionSettings loadSettings(int fixPort) throws Exception {
        try (InputStream in = GatewayApplication.class.getClassLoader()
                .getResourceAsStream("acceptor.cfg")) {
            SessionSettings settings;
            if (in != null) {
                settings = new SessionSettings(in);
            } else {
                // fall back to the config/ directory when run outside the jar
                settings = new SessionSettings("config/acceptor.cfg");
            }
            // allow the accept port to be overridden by env for Docker
            for (var it = settings.sectionIterator(); it.hasNext(); ) {
                SessionID id = it.next();
                settings.setString(id, "SocketAcceptPort", String.valueOf(fixPort));
            }
            return settings;
        }
    }

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }

    private GatewayApplication() { }
}
