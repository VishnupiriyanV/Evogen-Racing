package evogen.server.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import evogen.common.game.GameConstants;
import evogen.common.game.race.Tracks;
import evogen.common.net.Connection;
import evogen.common.util.Log;
import evogen.server.ServerConfig;
import evogen.server.net.UdpServer;
import evogen.server.session.PlayerSlot;
import evogen.server.session.Session;

/**
 * Live web dashboard (E-TOOL-4): JDK HttpServer serving {@code /} (static page) and {@code /state.json}.
 * The loop thread calls {@link #sample} a few times a second; it reads Session and the connections
 * there and publishes an immutable JSON string through a volatile field. The HTTP thread only ever
 * reads that string, so it never touches game state.
 */
public final class Dashboard implements AutoCloseable {
    public static final int SAMPLE_EVERY_TICKS = GameConstants.TICK_HZ / 2;
    private static final String PAGE = "/dashboard/index.html";
    private static final double NS_PER_S = 1e9, US_PER_MS = 1000.0, BYTES_PER_KB = 1000.0;

    private final HttpServer http;
    private final ExecutorService pool;
    private final byte[] page;
    private final ServerConfig config;
    private final long startNs;
    private volatile String state = "{}";

    // previous counters per seat, touched only by the loop thread
    private final long[] lastBytes = new long[GameConstants.MAX_PLAYERS];
    private final long[] lastReceived = new long[GameConstants.MAX_PLAYERS];
    private final int[] lastRemoteSeq = new int[GameConstants.MAX_PLAYERS];
    private final Connection[] lastConn = new Connection[GameConstants.MAX_PLAYERS];
    private long lastSampleNs;

    public Dashboard(int port, ServerConfig config) throws IOException {
        this.config = config;
        this.startNs = System.nanoTime();
        this.page = loadPage();
        http = HttpServer.create(new InetSocketAddress(port), 0);
        pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "dashboard-http");
            t.setDaemon(true);
            return t;
        });
        http.setExecutor(pool);
        http.createContext("/state.json", ex -> reply(ex, "application/json; charset=utf-8", state.getBytes(StandardCharsets.UTF_8)));
        http.createContext("/", ex -> {
            if (!ex.getRequestURI().getPath().equals("/")) reply(ex, 404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8));
            else reply(ex, "text/html; charset=utf-8", page);
        });
        http.start();
        Log.info("dashboard on http://localhost:%d/", port());
    }

    public int port() { return http.getAddress().getPort(); }

    /** The JSON last published by the loop thread. */
    public String state() { return state; }

    private static byte[] loadPage() throws IOException {
        try (InputStream in = Dashboard.class.getResourceAsStream(PAGE)) {
            if (in == null) return "<!doctype html><title>Evogen</title><p>dashboard page missing; see /state.json".getBytes(StandardCharsets.UTF_8);
            return in.readAllBytes();
        }
    }

    private static void reply(HttpExchange ex, String type, byte[] body) throws IOException {
        reply(ex, 200, type, body);
    }

    private static void reply(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    /** Loop thread only. */
    public void sample(Session session, UdpServer udp, long nowNs) {
        double dt = lastSampleNs == 0 ? 0 : (nowNs - lastSampleNs) / NS_PER_S;
        lastSampleNs = nowNs;
        StringBuilder j = new StringBuilder(512);
        Session.State st = session.state();
        boolean onTrack = st != Session.State.LOBBY && st != Session.State.COUNTDOWN;
        List<Integer> calendar = config.calendar();
        int round = Math.min(session.round(), calendar.size() - 1);
        j.append('{');
        field(j, "state", st.name()).append(',');
        field(j, "mode", config.mode()).append(',');
        j.append("\"round\":").append(onTrack ? session.round() + 1 : 0).append(',');
        j.append("\"rounds\":").append(calendar.size()).append(',');
        field(j, "part", onTrack ? session.part().displayName : "").append(',');
        field(j, "track", Tracks.byId(calendar.get(Math.max(0, round))).name).append(',');
        j.append("\"uptimeS\":").append((nowNs - startNs) / (long) NS_PER_S).append(',');
        j.append("\"invalidMessages\":").append(session.invalidMessages).append(',');
        j.append("\"droppedUnknown\":").append(udp.droppedUnknown).append(',');
        double totalKb = 0;
        j.append("\"players\":[");
        boolean first = true;
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            PlayerSlot s = session.slot(id);
            Connection c = udp.connection(id);
            if (c != lastConn[id]) {
                lastConn[id] = c;
                lastBytes[id] = c == null ? 0 : c.bytesSent + c.bytesReceived;
                lastReceived[id] = c == null ? 0 : c.packetsReceived;
                lastRemoteSeq[id] = c == null ? 0 : c.remoteSeq();
            }
            if (!s.occupied) continue;
            double kbps = 0, loss = 0, rttMs = 0;
            if (c != null) {
                // inbound loss: how far the client's sequence numbers advanced vs how many packets arrived
                long bytes = c.bytesSent + c.bytesReceived, received = c.packetsReceived - lastReceived[id];
                int advanced = (c.remoteSeq() - lastRemoteSeq[id]) & 0xFFFF;
                if (dt > 0) kbps = (bytes - lastBytes[id]) / BYTES_PER_KB / dt;
                if (advanced > 0) loss = Math.max(0, Math.min(100, 100.0 * (advanced - received) / advanced));
                rttMs = c.rtt().srttUs() / US_PER_MS;
                lastBytes[id] = bytes;
                lastReceived[id] = c.packetsReceived;
                lastRemoteSeq[id] = c.remoteSeq();
            }
            totalKb += kbps;
            if (!first) j.append(',');
            first = false;
            j.append('{');
            j.append("\"id\":").append(id).append(',');
            field(j, "name", s.name).append(',');
            j.append("\"bot\":").append(s.bot).append(',');
            j.append("\"connected\":").append(s.udpConnected).append(',');
            j.append("\"ready\":").append(s.ready).append(',');
            j.append("\"points\":").append(s.score).append(',');
            number(j, "rttMs", rttMs).append(',');
            number(j, "lossPct", loss).append(',');
            number(j, "kBps", kbps);
            j.append('}');
        }
        j.append("],");
        number(j, "totalKBps", totalKb);
        j.append('}');
        state = j.toString();
    }

    private static StringBuilder field(StringBuilder j, String key, String value) {
        return Json.string(j.append('"').append(key).append("\":"), value);
    }

    private static StringBuilder number(StringBuilder j, String key, double v) {
        return Json.number(j.append('"').append(key).append("\":"), v);
    }

    @Override
    public void close() {
        http.stop(0);
        pool.shutdownNow();
    }

    /** Hand-written JSON (no library): strings escaped per RFC 8259, numbers with one decimal. */
    public static final class Json {
        private static final String HEX = "0123456789abcdef";

        private Json() {}

        public static StringBuilder string(StringBuilder out, String s) {
            out.append('"');
            if (s != null) {
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    switch (c) {
                        case '"' -> out.append("\\\"");
                        case '\\' -> out.append("\\\\");
                        case '\n' -> out.append("\\n");
                        case '\r' -> out.append("\\r");
                        case '\t' -> out.append("\\t");
                        case '\b' -> out.append("\\b");
                        case '\f' -> out.append("\\f");
                        default -> {
                            // control characters, U+2028/2029 (break JavaScript literals) and '<' (no </script> injection)
                            if (c < 0x20 || c == ' ' || c == ' ' || c == '<') {
                                out.append("\\u");
                                for (int shift = 12; shift >= 0; shift -= 4) out.append(HEX.charAt(c >> shift & 0xF));
                            } else {
                                out.append(c);
                            }
                        }
                    }
                }
            }
            return out.append('"');
        }

        public static String quote(String s) { return string(new StringBuilder(), s).toString(); }

        public static StringBuilder number(StringBuilder out, double v) {
            if (Double.isNaN(v) || Double.isInfinite(v)) return out.append('0');
            long tenths = Math.round(v * 10);
            if (tenths < 0) {
                out.append('-');
                tenths = -tenths;
            }
            return out.append(tenths / 10).append('.').append(tenths % 10);
        }
    }
}
