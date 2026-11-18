package evogen.server.net;

import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TcpLobbyServerLimitTest {
    @Test void connectionsBeyondTheCapAreClosed() throws Exception {
        TcpLobbyServer server = new TcpLobbyServer(0, new ConcurrentLinkedQueue<>());
        server.start();
        List<Socket> open = new ArrayList<>();
        try {
            for (int i = 0; i < TcpLobbyServer.MAX_CONNECTIONS; i++) {
                open.add(new Socket(InetAddress.getLoopbackAddress(), server.port()));
            }
            Thread.sleep(300); // let the accept loop adopt them all
            try (Socket extra = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                extra.setSoTimeout(3000);
                assertEquals(-1, extra.getInputStream().read(), "the server must close the connection over the cap");
            }
        } finally {
            for (Socket s : open) s.close();
            server.close();
        }
    }
}
