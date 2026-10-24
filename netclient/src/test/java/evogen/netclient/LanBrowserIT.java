package evogen.netclient;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import evogen.common.game.GameConstants;
import evogen.common.game.LobbyCodec;
import evogen.common.game.race.Tracks;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;
import static org.junit.jupiter.api.Assertions.*;

@Tag("slow")
class LanBrowserIT {
    @Test void findsAServerOnThisMachine() throws Exception {
        ServerConfig config = ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=spa,monza", "--seed=3", "--log-dir=build/test-logs"});
        ServerMain.ServerHandle server = ServerMain.startInBackground(config, 0);
        try {
            assertTrue(server.discoveryPort() > 0, "discovery bound to an ephemeral port");
            long t0 = System.nanoTime();
            List<LanBrowser.Game> games = LanBrowser.scan(server.discoveryPort(), LanBrowser.WINDOW_MS);
            System.out.printf("  scan of %d ms found %s%n", (System.nanoTime() - t0) / 1_000_000, games);
            LanBrowser.Game g = games.stream().filter(x -> x.tcpPort() == server.tcpPort()).findFirst().orElseThrow();
            assertEquals("127.0.0.1", g.address());
            assertEquals(0, g.players());
            assertEquals(GameConstants.MAX_PLAYERS, g.maxPlayers());
            assertEquals(LobbyCodec.PHASE_LOBBY, g.phase());
            assertEquals(Tracks.idOf("spa"), g.trackId());
            assertFalse(g.hostName().isBlank());
            assertEquals(new JoinLink("127.0.0.1", server.tcpPort()), JoinLink.parse(g.target(), 1), "clicking fills a joinable address");
        } finally {
            server.stop();
        }
    }

    @Test void testServersOnPortZeroDoNotAnswer() throws Exception {
        ServerMain.ServerHandle server = ServerMain.startInBackground(ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--log-dir=build/test-logs"}));
        try {
            assertEquals(-1, server.discoveryPort(), "port-0 servers keep off 47002");
        } finally {
            server.stop();
        }
    }
}
