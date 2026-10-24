package evogen.server.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** End to end against the JDK's own HTTP/WebSocket client (an independent RFC 6455 implementation). */
class SpectatorBridgeTest {
    private SpectatorBridge bridge;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void start() throws IOException {
        bridge = new SpectatorBridge(0);
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void servesTheSpectatorPage() throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + bridge.port() + "/"))
                .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("new WebSocket"), "page should open the WebSocket");
        HttpResponse<String> missing = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + bridge.port() + "/nope"))
                .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(404, missing.statusCode());
    }

    @Test
    void handshakeAcceptHeaderIsRfcCorrect() throws Exception {
        try (Socket s = new Socket("127.0.0.1", bridge.port())) {
            s.setSoTimeout(5000);
            OutputStream out = s.getOutputStream();
            out.write(("GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String head = readHead(s.getInputStream());
            assertTrue(head.startsWith("HTTP/1.1 101"), head);
            assertTrue(head.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo="), head);
        }
    }

    @Test
    void browserGetsTrackOnceThenStates() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + bridge.port() + "/ws"),
                new WebSocket.Listener() {
                    private final StringBuilder part = new StringBuilder();
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                        part.append(data);
                        if (last) {
                            got.add(part.toString());
                            part.setLength(0);
                        }
                        w.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);
        for (int i = 0; i < 100 && bridge.clientCount() == 0; i++) Thread.sleep(20);
        assertEquals(1, bridge.clientCount());
        bridge.publishTrack("{\"t\":\"track\"}");
        bridge.publishState("{\"t\":\"state\",\"n\":1}");
        assertEquals("{\"t\":\"track\"}", got.poll(5, TimeUnit.SECONDS));
        assertEquals("{\"t\":\"state\",\"n\":1}", got.poll(5, TimeUnit.SECONDS));
        bridge.publishState("{\"t\":\"state\",\"n\":2}");
        assertEquals("{\"t\":\"state\",\"n\":2}", got.poll(5, TimeUnit.SECONDS), "track is not resent");
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
        for (int i = 0; i < 100 && bridge.clientCount() > 0; i++) Thread.sleep(20);
        assertEquals(0, bridge.clientCount());
    }

    @Test
    void plainGetOnWsIsRejected() throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + bridge.port() + "/ws"))
                .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(400, r.statusCode());
    }

    private static String readHead(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (!sb.toString().endsWith("\r\n\r\n")) {
            int b = in.read();
            assertNotNull(b >= 0 ? b : null, "connection closed before end of headers");
            sb.append((char) b);
        }
        return sb.toString();
    }
}
