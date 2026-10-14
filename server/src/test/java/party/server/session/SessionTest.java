package party.server.session;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import party.common.game.LobbyCodec;
import party.common.game.SessionCodec;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.server.ServerConfig;
import party.server.games.MinigameRegistry;
import party.server.net.LobbyEvent;
import static org.junit.jupiter.api.Assertions.*;

class SessionTest {
    private RecordingOutbox out;
    private Session session;
    private int tick;

    @BeforeEach void setUp() {
        out = new RecordingOutbox();
        session = newSession("--playlist=1,2,3", "--seed=1");
    }

    private Session newSession(String... args) {
        tick = 0;
        // an empty registry plays every game as the 5-second stub: this test is about the flow
        return new Session(ServerConfig.parse(args), out, new MinigameRegistry(), 47000,
                new SecureRandom(), new SplittableRandom(1));
    }

    // ---- helpers ------------------------------------------------------------------------

    private void lobby(LobbyEvent e) {
        session.lobbyEvents().add(e);
        session.drainLobbyEvents(0);
    }

    private LobbyCodec.Welcome hello(int connId, String name) {
        return hello(connId, name, 0);
    }

    private LobbyCodec.Welcome hello(int connId, String name, long prevToken) {
        lobby(new LobbyEvent.Hello(connId, new LobbyCodec.Hello(1, prevToken, name, 0, false)));
        RecordingOutbox.Sent w = out.last(MsgType.WELCOME);
        assertNotNull(w);
        assertEquals(connId, w.target());
        return LobbyCodec.decodeWelcome(w.buf());
    }

    private void join(LobbyCodec.Welcome w) {
        ByteBuffer b = ByteBuffer.allocate(16);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(w.token(), w.playerId()));
        b.flip();
        session.onMessage(w.playerId(), Connection.CH_CONTROL, MsgType.JOIN_REQ, b);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) session.tick(tick++, 0);
    }

    private void tickUntil(Session.State s) {
        for (int i = 0; i < 10_000 && session.state() != s; i++) ticks(1);
        assertEquals(s, session.state());
    }

    /** Two joined, ready players; returns their welcomes. */
    private LobbyCodec.Welcome[] twoReady() {
        LobbyCodec.Welcome a = hello(1, "Ana"), b = hello(2, "Ben");
        join(a);
        join(b);
        lobby(new LobbyEvent.SetReady(1, true));
        lobby(new LobbyEvent.SetReady(2, true));
        return new LobbyCodec.Welcome[] {a, b};
    }

    // ---- tests --------------------------------------------------------------------------

    @Test void hellosGetWelcomesWithDistinctSeatsAndTokens() {
        LobbyCodec.Welcome a = hello(1, "Ana"), b = hello(2, "Ben");
        assertEquals(0, a.playerId());
        assertEquals(1, b.playerId());
        assertNotEquals(0, a.token());
        assertNotEquals(a.token(), b.token());
        assertEquals(47000, a.udpPort());
        assertEquals(30, a.tickHz());
        assertFalse(a.inSession());
        LobbyCodec.LobbyState ls = LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf());
        assertEquals(2, ls.seats().size());
    }

    @Test void joinIsAcked() {
        LobbyCodec.Welcome a = hello(1, "Ana");
        join(a);
        RecordingOutbox.Sent ack = out.last(MsgType.JOIN_ACK);
        assertEquals(0, ack.target());
        assertEquals(Connection.CH_CONTROL, ack.channel());
        assertTrue(session.slot(0).udpConnected);
    }

    @Test void joinWithWrongTokenIsIgnored() {
        LobbyCodec.Welcome a = hello(1, "Ana");
        join(new LobbyCodec.Welcome(a.playerId(), a.token() + 1, 0, 30, false));
        assertNull(out.last(MsgType.JOIN_ACK));
        assertEquals(1, session.invalidMessages);
    }

    @Test void fifthHelloIsRejected() {
        for (int i = 1; i <= 4; i++) hello(i, "P" + i);
        lobby(new LobbyEvent.Hello(5, new LobbyCodec.Hello(1, 0, "Late", 0, false)));
        RecordingOutbox.Sent r = out.last(MsgType.REJECT);
        assertEquals(5, r.target());
        assertEquals("Game full", LobbyCodec.decodeReject(r.buf()));
        assertTrue(out.closed.contains(5));
    }

    @Test void badVersionAndBadNameAreRejected() {
        lobby(new LobbyEvent.Hello(1, new LobbyCodec.Hello(9, 0, "Ana", 0, false)));
        assertEquals("Bad protocol version", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
        lobby(new LobbyEvent.Hello(2, new LobbyCodec.Hello(1, 0, "  ", 0, false)));
        assertEquals("Bad name", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
    }

    @Test void oneReadyPlayerDoesNotStart() {
        hello(1, "Ana");
        lobby(new LobbyEvent.SetReady(1, true));
        assertEquals(Session.State.LOBBY, session.state());
    }

    @Test void unreadyDuringCountdownCancelsIt() {
        twoReady();
        assertEquals(Session.State.COUNTDOWN, session.state());
        ticks(30);
        lobby(new LobbyEvent.SetReady(2, false));
        assertEquals(Session.State.LOBBY, session.state());
        ticks(200);
        assertEquals(Session.State.LOBBY, session.state());
    }

    @Test void leavingDuringCountdownCancelsIt() {
        twoReady();
        lobby(new LobbyEvent.Closed(2));
        assertEquals(Session.State.LOBBY, session.state());
        assertFalse(session.slot(1).occupied);
    }

    @Test void fullSessionFlow() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        assertEquals(Session.State.BOARD, session.state());
        assertEquals(2, out.ofType(MsgType.SESSION_START).size());
        SessionCodec.SessionStart start = SessionCodec.decodeSessionStart(out.last(MsgType.SESSION_START).buf());
        assertEquals(3, start.rounds());
        assertEquals(List.of(1, 2, 3), start.gameIds());
        assertEquals(2, start.players().size());
        SessionCodec.BoardState board = SessionCodec.decodeBoardState(out.last(MsgType.BOARD_STATE).buf());
        assertEquals(1, board.round());
        assertEquals(1, board.nextGameId());

        int[] totals = new int[2];
        for (int round = 0; round < 3; round++) {
            tickUntil(Session.State.INTRO);
            tickUntil(Session.State.MINIGAME);
            assertEquals(round + 1, out.ofType(MsgType.MINIGAME_START, 0).size());
            tickUntil(Session.State.RESULTS);
            SessionCodec.MinigameEnd end = SessionCodec.decodeMinigameEnd(out.last(MsgType.MINIGAME_END).buf());
            assertEquals(round + 1, end.gameId());
            int pointSum = 0;
            for (SessionCodec.EndEntry e : end.entries()) {
                assertEquals(e.points(), switch (e.placement()) { case 1 -> 5; case 2 -> 3; default -> -1; });
                totals[e.id()] += e.points();
                assertEquals(totals[e.id()], e.total());
                pointSum += e.points();
            }
            assertEquals(8, pointSum, "stub placements are a permutation: 5 + 3");
        }
        tickUntil(Session.State.FINAL);
        SessionCodec.SessionEnd fin = SessionCodec.decodeSessionEnd(out.last(MsgType.SESSION_END).buf());
        assertEquals(2, fin.entries().size());
        for (SessionCodec.FinalEntry e : fin.entries()) assertEquals(totals[e.id()], e.total());
        ticks(Session.FINAL_TICKS);
        assertEquals(Session.State.LOBBY, session.state());
        assertFalse(session.slot(0).ready);
        assertEquals(0, session.slot(0).score);
    }

    @Test void newPlayerCannotJoinMidSession() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.Hello(3, new LobbyCodec.Hello(1, 0, "Late", 0, false)));
        assertEquals("Game in progress", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
    }

    @Test void timeoutMarksDisconnectedAndTellsOthers() {
        hello(3, "Cy");
        LobbyCodec.Welcome c = LobbyCodec.decodeWelcome(out.last(MsgType.WELCOME).buf());
        join(c);
        twoReady();
        lobby(new LobbyEvent.SetReady(3, true));
        ticks(Session.COUNTDOWN_TICKS + 5);
        assertEquals(Session.State.BOARD, session.state());

        session.onTimeout(0);
        assertFalse(session.slot(0).udpConnected);
        assertTrue(session.slot(0).occupied, "seat is kept during a session");
        SessionCodec.PlayerStatus st = SessionCodec.decodePlayerStatus(out.last(MsgType.PLAYER_STATUS).buf());
        assertEquals(new SessionCodec.PlayerStatus(0, false), st);
        assertFalse(out.ofType(MsgType.PLAYER_STATUS, 1).isEmpty());
        assertTrue(out.ofType(MsgType.PLAYER_STATUS, 0).isEmpty(), "not sent to the player who is gone");
    }

    @Test void everyoneGoneReturnsToLobby() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS + 5);
        session.onTimeout(0);
        session.onTimeout(1);
        assertEquals(Session.State.LOBBY, session.state());
    }

    @Test void reconnectWithTokenSendsCatchUp() {
        LobbyCodec.Welcome[] w = twoReady();
        hello(3, "Cy");
        LobbyCodec.Welcome cy = LobbyCodec.decodeWelcome(out.last(MsgType.WELCOME).buf());
        join(cy);
        lobby(new LobbyEvent.SetReady(3, true));
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.INTRO);
        ticks(10);

        // Ana's client dies and comes back with her token
        lobby(new LobbyEvent.Closed(1));
        session.onTimeout(0);
        out.sent.clear();
        LobbyCodec.Welcome again = hello(7, "Ana", w[0].token());
        assertEquals(0, again.playerId());
        assertEquals(w[0].token(), again.token());
        assertTrue(again.inSession());
        join(again);

        List<RecordingOutbox.Sent> toAna = out.sent.stream()
                .filter(s -> s.kind().equals("udp") && s.target() == 0).toList();
        assertEquals(MsgType.JOIN_ACK, toAna.get(0).type());
        assertEquals(MsgType.SESSION_START, toAna.get(1).type());
        assertEquals(MsgType.MINIGAME_INTRO, toAna.get(2).type());
        SessionCodec.MinigameIntro intro = SessionCodec.decodeMinigameIntro(toAna.get(2).buf());
        assertEquals(Session.INTRO_TICKS - 10, intro.durationTicks());
        assertEquals(new SessionCodec.PlayerStatus(0, true),
                SessionCodec.decodePlayerStatus(out.last(MsgType.PLAYER_STATUS).buf()));
    }

    @Test void disconnectedTcpPlayersAreRemovedAfterTheSession() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.Closed(2));
        assertTrue(session.slot(1).occupied);
        tickUntil(Session.State.LOBBY);
        assertFalse(session.slot(1).occupied);
        assertTrue(session.slot(0).occupied);
    }

    @Test void malformedMessagesAreCountedNotThrown() {
        LobbyCodec.Welcome a = hello(1, "Ana");
        session.onMessage(a.playerId(), Connection.CH_CONTROL, MsgType.JOIN_REQ, ByteBuffer.allocate(2));
        session.onMessage(a.playerId(), Connection.CH_TURN, MsgType.TURN_ACTION, ByteBuffer.allocate(0));
        assertEquals(2, session.invalidMessages);
    }
}
