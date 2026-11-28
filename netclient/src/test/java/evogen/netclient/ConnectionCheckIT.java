package evogen.netclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import evogen.common.game.LobbyCodec;
import evogen.common.net.MsgType;
import evogen.common.net.TcpFrames;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;

@Tag("slow")
class ConnectionCheckIT {

    @Test void aRunningServerPassesEveryStep() throws Exception {
        ServerMain.ServerHandle server = ServerMain.startInBackground(ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--seed=3", "--log-dir=build/test-logs"}));
        try {
            ConnectionCheck.Report r = ConnectionCheck.run("127.0.0.1:" + server.tcpPort(), 47001);
            assertTrue(r.ok(), r.toString());
            assertTrue(r.lines().stream().allMatch(l -> l.outcome() == ConnectionCheck.Outcome.OK), r.toString());
        } finally {
            server.stop();
        }
    }

    @Test void nothingListeningPointsAtTheHost() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        ConnectionCheck.Report r = ConnectionCheck.run("127.0.0.1:" + port, 47001);
        assertFalse(r.ok());
        assertTrue(r.verdict().startsWith("Nothing answers"), r.verdict());
        assertTrue(r.fix().contains("HOST GAME"), r.fix());
        assertEquals(ConnectionCheck.Outcome.NOT_TESTED, r.lines().get(r.lines().size() - 1).outcome());
    }

    @Test void blockedGamePacketsAreBlamedOnUdp() throws Exception {
        // a lobby that welcomes the client but whose UDP port never answers: what a firewall allowing only TCP does
        try (ServerSocket lobby = new ServerSocket(0); DatagramSocket silentUdp = new DatagramSocket(0)) {
            // keeps accepting: the checker's TCP probe connects and closes before the real join does
            Thread host = new Thread(() -> {
                while (!lobby.isClosed()) {
                    try (Socket s = lobby.accept()) {
                        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                        DataOutputStream out = new DataOutputStream(s.getOutputStream());
                        TcpFrames.read(in); // HELLO
                        ByteBuffer b = ByteBuffer.allocate(64);
                        LobbyCodec.encodeWelcome(b, new LobbyCodec.Welcome(100, 1234, silentUdp.getLocalPort(), 30, false));
                        TcpFrames.write(out, MsgType.WELCOME, b.array(), b.position());
                        out.flush();
                        Thread.sleep(ClientSession.CONNECT_TIMEOUT_NS / 1_000_000 + 2000);
                    } catch (Exception ignored) {
                        // a probe that closes at once, or the client leaving, just ends that connection
                    }
                }
            });
            host.setDaemon(true);
            host.start();
            ConnectionCheck.Report r = ConnectionCheck.run("127.0.0.1:" + lobby.getLocalPort(), 47001);
            assertFalse(r.ok());
            assertTrue(r.verdict().contains("UDP " + silentUdp.getLocalPort()), r.verdict());
            assertTrue(r.fix().contains("allow UDP"), r.fix());
        }
    }

    @Test void garbageIsNotAnAddress() {
        ConnectionCheck.Report r = ConnectionCheck.run("not an address!", 47001);
        assertFalse(r.ok());
        assertEquals(ConnectionCheck.Outcome.FAILED, r.lines().get(0).outcome());
    }
}
