package evogen.server.web;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.LobbyCodec;
import evogen.common.net.ConditionerProfile;
import evogen.server.ServerConfig;
import evogen.server.net.LobbyEvent;
import evogen.server.net.UdpServer;
import evogen.server.session.ServerOutbox;
import evogen.server.session.Session;
import static org.junit.jupiter.api.Assertions.*;

class DashboardTest {

    @Test void namesAreEscaped() {
        assertEquals("\"plain\"", Dashboard.Json.quote("plain"));
        assertEquals("\"a\\\"b\\\\c\"", Dashboard.Json.quote("a\"b\\c"));
        assertEquals("\"line\\nbreak\\ttab\\r\"", Dashboard.Json.quote("line\nbreak\ttab\r"));
        assertEquals("\"\\u0001\\u001f\"", Dashboard.Json.quote("\u0001\u001f"));
        assertEquals("\"\\u2028\\u2029\"", Dashboard.Json.quote("\u2028\u2029"));
        assertEquals("\"\\u003c/script>\"", Dashboard.Json.quote("</script>"));
        assertEquals("\"Zoë 🏎\"", Dashboard.Json.quote("Zoë 🏎"), "other unicode passes through as UTF-8");
        assertEquals("\"\"", Dashboard.Json.quote(null));
    }

    @Test void numbersHaveOneDecimal() {
        assertEquals("12.3", Dashboard.Json.number(new StringBuilder(), 12.34).toString());
        assertEquals("0.0", Dashboard.Json.number(new StringBuilder(), 0.04).toString());
        assertEquals("-1.5", Dashboard.Json.number(new StringBuilder(), -1.5).toString());
        assertEquals("0", Dashboard.Json.number(new StringBuilder(), Double.NaN).toString());
    }

    private static final ServerOutbox NO_NET = new ServerOutbox() {
        @Override public void lobby(int connId, int type, byte[] body, int len) { }
        @Override public void closeLobby(int connId) { }
        @Override public void reliable(int playerId, int channel, int type, byte[] body, int len) { }
        @Override public int unreliable(int playerId, int type, ByteBuffer body, int tag) { return -1; }
        @Override public void dropUdp(int playerId) { }
        @Override public long rttMicros(int playerId) { return 0; }
        @Override public void setTransport(int playerId, int connId, boolean tcp) { }
        @Override public void tunnelIn(int playerId, byte[] packet) { }
    };

    @Test void servesStateJsonAndThePage() throws Exception {
        ServerConfig config = ServerConfig.parse(new String[] {"--calendar=monza,spa", "--seed=1"});
        Session session = new Session(config, NO_NET, 0, new SecureRandom(), new SplittableRandom(1));
        session.lobbyEvents().add(new LobbyEvent.Hello(1, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Ana \"Fast\"", 0, false)));
        session.lobbyEvents().add(new LobbyEvent.Hello(2, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Bot 1", 0, true)));
        session.drainLobbyEvents(0);
        try (UdpServer udp = new UdpServer(0, ConditionerProfile.PERFECT, 1);
             Dashboard d = new Dashboard(0, config)) {
            assertEquals("{}", d.state(), "nothing published before the first sample");
            d.sample(session, udp, System.nanoTime());
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> json = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + d.port() + "/state.json")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, json.statusCode());
            assertTrue(json.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
            String s = json.body();
            assertTrue(s.startsWith("{\"state\":\"LOBBY\""), s);
            assertTrue(s.contains("\"name\":\"Ana \\\"Fast\\\"\""), s);
            assertTrue(s.contains("\"name\":\"Bot 1\",\"bot\":true"), s);
            assertTrue(s.contains("\"rounds\":2"), s);
            assertTrue(s.contains("\"track\":\"Monza\""), s);
            assertEquals(s.chars().filter(c -> c == '{').count(), s.chars().filter(c -> c == '}').count());
            HttpResponse<String> page = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + d.port() + "/")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("/state.json"));
            HttpResponse<String> missing = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + d.port() + "/nope")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, missing.statusCode());
        }
    }
}
