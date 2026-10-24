package evogen.server.session;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.LobbyCodec;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.server.ServerConfig;
import evogen.server.net.LobbyEvent;
import static org.junit.jupiter.api.Assertions.*;

/** E-TOOL-6: --mode=timetrial is one driver, qualifying only, N minutes per track. */
class TimeTrialSessionTest {
    private final RecordingOutbox out = new RecordingOutbox();
    private final Session session = new Session(ServerConfig.parse(new String[] {
            "--mode=timetrial", "--calendar=neon,monza", "--tt-minutes=1", "--seed=1", "--ghost-dir="}),
            out, 47000, new SecureRandom(), new SplittableRandom(1));
    private int tick;

    private void lobby(LobbyEvent e) {
        session.lobbyEvents().add(e);
        session.drainLobbyEvents(0);
    }

    private void tickUntil(Session.State s) {
        for (int i = 0; i < 30_000 && session.state() != s; i++) session.tick(tick++, 0);
        assertEquals(s, session.state());
    }

    @Test void oneDriverQualifyingOnlyEveryTrack() {
        lobby(new LobbyEvent.Hello(1, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Ana", 0, false)));
        LobbyCodec.Welcome w = LobbyCodec.decodeWelcome(out.last(MsgType.WELCOME).buf());
        lobby(new LobbyEvent.Hello(2, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Ben", 0, false)));
        assertEquals(LobbyCodec.REJECT_FULL, LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()), "a time trial has one driver");
        ByteBuffer b = ByteBuffer.allocate(SessionCodec.JOIN_REQ_BYTES);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(w.token(), w.playerId()));
        b.flip();
        session.onMessage(w.playerId(), Connection.CH_CONTROL, MsgType.JOIN_REQ, b);
        lobby(new LobbyEvent.SetReady(1, true));
        assertEquals(Session.State.COUNTDOWN, session.state(), "one ready driver is enough");

        for (int round = 0; round < 2; round++) {
            tickUntil(Session.State.ON_TRACK);
            assertEquals(WeekendPart.QUALIFYING, session.part());
            SessionCodec.PartStart start = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
            assertEquals(60 * 30, start.durationTicks(), "--tt-minutes=1");
            tickUntil(Session.State.CLASSIFICATION);
            if (round == 0) tickUntil(Session.State.STANDINGS);
        }
        tickUntil(Session.State.FINAL);
        for (RecordingOutbox.Sent s : out.ofType(MsgType.PART_START)) {
            assertEquals(WeekendPart.QUALIFYING.code, SessionCodec.decodePartStart(s.buf()).part(), "no race part");
        }
    }
}
