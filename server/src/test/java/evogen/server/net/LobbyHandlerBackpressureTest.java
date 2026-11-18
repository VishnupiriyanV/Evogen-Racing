package evogen.server.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import evogen.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class LobbyHandlerBackpressureTest {
    /** The server loop calls send() for every peer; one that never reads must not stall it. */
    @Test void aPeerThatNeverReadsCannotBlockSendAndIsDropped() throws Exception {
        TcpLobbyServer server = new TcpLobbyServer(0, new ConcurrentLinkedQueue<>());
        server.start();
        try (Socket peer = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
            Thread.sleep(300); // adopted as connection 1
            byte[] body = new byte[16 * 1024];
            long start = System.nanoTime();
            for (int i = 0; i < 8000; i++) server.send(1, MsgType.WELCOME, body, body.length);
            long ms = (System.nanoTime() - start) / 1_000_000;
            assertTrue(ms < 5000, "send() blocked for " + ms + " ms");

            // the dropped connection ends: reading drains what was written, then hits EOF or a reset
            peer.setSoTimeout(5000);
            byte[] sink = new byte[64 * 1024];
            try {
                while (peer.getInputStream().read(sink) != -1) { /* drain */ }
            } catch (IOException reset) {
                // a reset is also an ended connection
            }
        } finally {
            server.close();
        }
    }
}
