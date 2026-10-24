package evogen.server.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WebSocketCodecTest {
    /** The worked example in RFC 6455 §1.3. */
    @Test
    void secWebSocketAcceptMatchesRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketCodec.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void unmaskedTextFrameHelloMatchesRfcBytes() {
        // RFC 6455 §5.7: "A single-frame unmasked text message" = 0x81 0x05 "Hello"
        byte[] f = WebSocketCodec.text("Hello");
        assertArrayEquals(new byte[] {(byte) 0x81, 0x05, 'H', 'e', 'l', 'l', 'o'}, f);
    }

    @Test
    void maskedClientFrameHelloDecodes() throws IOException {
        // RFC 6455 §5.7: masked "Hello" = 0x81 0x85 0x37 0xfa 0x21 0x3d 0x7f 0x9f 0x4d 0x51 0x58
        byte[] wire = {(byte) 0x81, (byte) 0x85, 0x37, (byte) 0xfa, 0x21, 0x3d, 0x7f, (byte) 0x9f, 0x4d, 0x51, 0x58};
        WebSocketCodec.Frame f = WebSocketCodec.read(new ByteArrayInputStream(wire));
        assertTrue(f.fin());
        assertEquals(WebSocketCodec.OP_TEXT, f.opcode());
        assertEquals("Hello", new String(f.payload(), StandardCharsets.UTF_8));
    }

    @Test
    void lengthEncodingsRoundTrip() throws IOException {
        for (int n : new int[] {0, 125, 126, 200, 65535, 65536, 70000}) {
            byte[] payload = new byte[n];
            for (int i = 0; i < n; i++) payload[i] = (byte) (i * 31);
            byte[] wire = WebSocketCodec.encode(WebSocketCodec.OP_BINARY, payload);
            int header = n <= 125 ? 2 : n <= 65535 ? 4 : 10;
            assertEquals(header + n, wire.length, "length " + n);
            if (n <= WebSocketCodec.MAX_INCOMING) {
                assertArrayEquals(payload, WebSocketCodec.read(new ByteArrayInputStream(wire)).payload(), "length " + n);
            }
            byte[] masked = WebSocketCodec.encodeMasked(WebSocketCodec.OP_BINARY, payload, new byte[] {1, 2, 3, 4});
            if (n <= WebSocketCodec.MAX_INCOMING) {
                assertArrayEquals(payload, WebSocketCodec.read(new ByteArrayInputStream(masked)).payload(), "masked " + n);
            }
        }
    }

    @Test
    void oversizedIncomingFrameIsRefused() {
        byte[] wire = WebSocketCodec.encode(WebSocketCodec.OP_BINARY, new byte[WebSocketCodec.MAX_INCOMING + 1]);
        assertThrows(IOException.class, () -> WebSocketCodec.read(new ByteArrayInputStream(wire)));
    }
}
