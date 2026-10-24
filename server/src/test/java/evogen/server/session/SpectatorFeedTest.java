package evogen.server.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.LobbyCodec;
import evogen.common.game.SessionCodec;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.server.ServerConfig;
import evogen.server.net.LobbyEvent;
import evogen.server.web.SpectatorFeed;

class SpectatorFeedTest {
    private final RecordingOutbox out = new RecordingOutbox();
    private final Session session = new Session(ServerConfig.parse(new String[] {"--calendar=neon", "--quali-seconds=2", "--laps=1", "--seed=1"}),
            out, 47000, new SecureRandom(), new SplittableRandom(1));
    private final SpectatorFeed feed = new SpectatorFeed(session, 1, null);

    private LobbyCodec.Welcome hello(int connId, String name) {
        session.lobbyEvents().add(new LobbyEvent.Hello(connId, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, name, 0, false)));
        session.drainLobbyEvents(0);
        return LobbyCodec.decodeWelcome(out.last(MsgType.WELCOME).buf());
    }

    private void join(LobbyCodec.Welcome w) {
        ByteBuffer b = ByteBuffer.allocate(SessionCodec.JOIN_REQ_BYTES);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(w.token(), w.playerId()));
        b.flip();
        session.onMessage(w.playerId(), Connection.CH_CONTROL, MsgType.JOIN_REQ, b);
    }

    @Test
    void lobbyThenTrackStateAsJson() {
        join(hello(1, "Ana \"Fast\""));
        join(hello(2, "Ben"));
        String lobby = feed.stateJson(0, null);
        assertTrue(lobby.contains("\"state\":\"LOBBY\""), lobby);
        assertTrue(lobby.contains("\"n\":\"Ana \\\"Fast\\\"\""), "names are JSON-escaped: " + lobby);
        assertTrue(lobby.endsWith("\"order\":[]}"), lobby);

        session.lobbyEvents().add(new LobbyEvent.SetReady(1, true));
        session.lobbyEvents().add(new LobbyEvent.SetReady(2, true));
        session.drainLobbyEvents(0);
        int tick = 0;
        while (session.state() != Session.State.ON_TRACK && tick < 30_000) session.tick(tick++, 0);
        assertEquals(Session.State.ON_TRACK, session.state());
        assertNotNull(session.race().track());

        String track = feed.trackJson(session.race().trackId(), session.race().track());
        assertTrue(track.startsWith("{\"t\":\"track\""), track);
        assertTrue(track.contains("\"pts\":["), track);

        String state = feed.stateJson(tick, session.race());
        assertTrue(state.contains("\"state\":\"ON_TRACK\""), state);
        assertTrue(state.contains("\"part\":\"QUALIFYING\""), state);
        assertTrue(state.contains("\"x\":"), "cars carry positions: " + state);
        assertTrue(state.matches(".*\"order\":\\[[01],[01]\\]}$"), state);
    }
}
