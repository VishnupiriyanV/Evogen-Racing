package evogen.server.session;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import evogen.common.game.LobbyCodec;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.server.ServerConfig;
import evogen.server.net.LobbyEvent;
import static org.junit.jupiter.api.Assertions.*;

class SessionTest {
    private RecordingOutbox out;
    private Session session;
    private int tick;

    @BeforeEach void setUp() {
        out = new RecordingOutbox();
        session = newSession("--calendar=neon,monza", "--quali-seconds=2", "--laps=1", "--seed=1");
    }

    private Session newSession(String... args) {
        tick = 0;
        return new Session(ServerConfig.parse(args), out, 47000,
                new SecureRandom(), new SplittableRandom(1));
    }

    private void lobby(LobbyEvent e) {
        session.lobbyEvents().add(e);
        session.drainLobbyEvents(0);
    }

    private LobbyCodec.Welcome hello(int connId, String name) {
        return hello(connId, name, 0);
    }

    private LobbyCodec.Welcome hello(int connId, String name, long prevToken) {
        lobby(new LobbyEvent.Hello(connId, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, prevToken, name, 0, false)));
        RecordingOutbox.Sent w = out.last(MsgType.WELCOME);
        assertNotNull(w);
        assertEquals(connId, w.target());
        return LobbyCodec.decodeWelcome(w.buf());
    }

    private void join(LobbyCodec.Welcome w) {
        ByteBuffer b = ByteBuffer.allocate(SessionCodec.JOIN_REQ_BYTES);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(w.token(), w.playerId()));
        b.flip();
        session.onMessage(w.playerId(), Connection.CH_CONTROL, MsgType.JOIN_REQ, b);
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) session.tick(tick++, 0);
    }

    private void tickUntil(Session.State s) {
        for (int i = 0; i < 30_000 && session.state() != s; i++) ticks(1);
        assertEquals(s, session.state());
    }

    private LobbyCodec.Welcome[] twoReady() {
        LobbyCodec.Welcome a = hello(1, "Ana"), b = hello(2, "Ben");
        join(a);
        join(b);
        lobby(new LobbyEvent.SetReady(1, true));
        lobby(new LobbyEvent.SetReady(2, true));
        return new LobbyCodec.Welcome[] {a, b};
    }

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

    @Test void helloPastTheLastSeatIsRejected() {
        int seats = evogen.common.game.GameConstants.MAX_PLAYERS;
        for (int i = 1; i <= seats; i++) assertEquals(i - 1, hello(i, "P" + i).playerId());
        int late = seats + 1;
        lobby(new LobbyEvent.Hello(late, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Late", 0, false)));
        RecordingOutbox.Sent r = out.last(MsgType.REJECT);
        assertEquals(late, r.target());
        assertEquals("Game full", LobbyCodec.decodeReject(r.buf()));
        assertTrue(out.closed.contains(late));
    }

    @Test void badVersionAndBadNameAreRejected() {
        lobby(new LobbyEvent.Hello(1, new LobbyCodec.Hello(9, 0, "Ana", 0, false)));
        assertEquals("Bad protocol version", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
        lobby(new LobbyEvent.Hello(2, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "  ", 0, false)));
        assertEquals("Bad name", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
    }

    @Test void namesAreCleanedAndAllControlNamesRejected() {
        assertEquals("Ana Bo", Session.cleanName("  Ana \n\u202E  Bo\u0007 "));
        assertEquals("", Session.cleanName("\n\t\u200B"));
        hello(1, "Ana\nFAKE LOG LINE");
        assertEquals("AnaFAKE LOG LINE", session.slot(0).name);
        lobby(new LobbyEvent.Hello(2, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "\n\u202E", 0, false)));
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

    @Test void fullChampionshipFlow() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        assertEquals(Session.State.STANDINGS, session.state());
        assertEquals(2, out.ofType(MsgType.SESSION_START).size());
        SessionCodec.SessionStart start = SessionCodec.decodeSessionStart(out.last(MsgType.SESSION_START).buf());
        assertEquals(2, start.rounds());
        assertEquals(List.of(0, 1), start.trackIds());
        assertEquals(2, start.players().size());
        SessionCodec.Standings st = SessionCodec.decodeStandings(out.last(MsgType.STANDINGS).buf());
        assertEquals(1, st.round());
        assertEquals(0, st.nextTrackId());

        int[] totals = new int[2];
        for (int round = 0; round < 2; round++) {
            tickUntil(Session.State.ON_TRACK);
            assertEquals(WeekendPart.QUALIFYING, session.part());
            SessionCodec.PartStart quali = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
            assertEquals(WeekendPart.QUALIFYING.code, quali.part());
            assertEquals(round, quali.trackId());
            assertEquals(60, quali.durationTicks());
            tickUntil(Session.State.CLASSIFICATION);
            SessionCodec.PartEnd qualiEnd = SessionCodec.decodePartEnd(out.last(MsgType.PART_END).buf());
            assertEquals(WeekendPart.QUALIFYING.code, qualiEnd.part());
            for (SessionCodec.ResultEntry e : qualiEnd.entries()) assertEquals(0, e.points(), "qualifying scores nothing");
            assertEquals(qualiEnd.entries().stream().map(SessionCodec.ResultEntry::id).toList(), session.grid(),
                    "the qualifying classification is the grid");

            tickUntil(Session.State.ON_TRACK);
            assertEquals(WeekendPart.RACE, session.part());
            SessionCodec.PartStart race = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
            assertEquals(1, race.laps());
            assertEquals(session.grid(), race.grid());
            tickUntil(Session.State.CLASSIFICATION);
            SessionCodec.PartEnd end = SessionCodec.decodePartEnd(out.last(MsgType.PART_END).buf());
            assertEquals(WeekendPart.RACE.code, end.part());
            for (SessionCodec.ResultEntry e : end.entries()) {
                assertEquals(evogen.common.game.Scoring.pointsFor(e.placement()), e.points(), "points follow the placement (ties share)");
                totals[e.id()] += e.points();
                assertEquals(totals[e.id()], e.total());
            }
            if (round == 0) tickUntil(Session.State.STANDINGS);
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

    @Test void qualifyingCanBeSkipped() {
        session = newSession("--calendar=neon", "--quali-seconds=0", "--laps=1", "--seed=1");
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.RACE, session.part());
        assertEquals(List.of(0, 1), session.grid(), "without qualifying the grid is seat order");
    }

    @Test void lateInputsFromQualifyingAreRejectedDuringTheRace() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        tickUntil(Session.State.CLASSIFICATION);
        tickUntil(Session.State.ON_TRACK);
        long before = session.invalidMessages;
        ByteBuffer stale = ByteBuffer.allocate(8);
        stale.put((byte) WeekendPart.QUALIFYING.code).put((byte) 0);
        stale.flip();
        session.onMessage(0, Connection.CH_REALTIME, MsgType.INPUT_CMD, stale);
        assertEquals(before + 1, session.invalidMessages);
    }

    @Test void newPlayerCannotJoinMidSession() {
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.Hello(3, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Late", 0, false)));
        assertEquals("Game in progress", LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
    }

    @Test void timeoutMarksDisconnectedAndTellsOthers() {
        hello(3, "Cy");
        LobbyCodec.Welcome c = LobbyCodec.decodeWelcome(out.last(MsgType.WELCOME).buf());
        join(c);
        twoReady();
        lobby(new LobbyEvent.SetReady(3, true));
        ticks(Session.COUNTDOWN_TICKS + 5);
        assertEquals(Session.State.STANDINGS, session.state());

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
        tickUntil(Session.State.STANDINGS);
        ticks(10);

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
        assertEquals(MsgType.STANDINGS, toAna.get(2).type());
        SessionCodec.Standings st = SessionCodec.decodeStandings(toAna.get(2).buf());
        assertEquals(Session.STANDINGS_TICKS - 10, st.durationTicks());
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
        session.onMessage(a.playerId(), Connection.CH_TURN, MsgType.EVENT, ByteBuffer.allocate(0));
        assertEquals(2, session.invalidMessages);
    }

    // --- driving through the Session: read each driver's own car from its last SNAPSHOT, send INPUT_CMD ---

    private final int[] inputSeq = new int[evogen.common.game.GameConstants.MAX_PLAYERS];
    private final int[] target = new int[evogen.common.game.GameConstants.MAX_PLAYERS];

    private CarState ownCar(int playerId) {
        List<RecordingOutbox.Sent> snaps = out.ofType(MsgType.SNAPSHOT, playerId);
        if (snaps.isEmpty()) return null;
        ByteBuffer b = snaps.get(snaps.size() - 1).buf();
        b.get();
        var snap = RaceCodec.read(b, t -> null);
        return snap == null ? null : snap.own();
    }

    private int autopilot(int p, Track track, CarState s) {
        if (target[p] == 0) target[p] = 1;
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double tx = track.xs[target[p]], ty = track.ys[target[p]];
        if (Math.hypot(tx - px, ty - py) < 45) {
            target[p] = (target[p] + 1) % track.xs.length;
            tx = track.xs[target[p]];
            ty = track.ys[target[p]];
        }
        double want = Math.atan2(ty - py, tx - px);
        double have = s.heading / 65536.0 * 2 * Math.PI;
        double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
        int b = 0;
        if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
        if (Math.abs(err) < 0.9 || s.speed < (3 << 16)) b |= Buttons.THROTTLE;
        else b |= Buttons.BRAKE;
        return b;
    }

    /** Sends one input per driver in {@code drivers} (the others stay still), then ticks once. */
    private void drive(int trackId, int... drivers) {
        if (session.state() == Session.State.ON_TRACK) {
            Track track = Tracks.byId(trackId);
            for (int p : drivers) {
                CarState s = ownCar(p);
                if (s == null) continue;
                ByteBuffer b = ByteBuffer.allocate(8);
                b.put((byte) session.part().code);
                RaceCodec.writeInput(b, new int[] {inputSeq[p]}, new int[] {autopilot(p, track, s)}, 1);
                inputSeq[p] = (inputSeq[p] + 1) & 0xFFFF;
                b.flip();
                session.onMessage(p, Connection.CH_REALTIME, MsgType.INPUT_CMD, b);
            }
        }
        ticks(1);
    }

    private void driveUntil(Session.State s, int trackId, int... drivers) {
        for (int i = 0; i < 30_000 && session.state() != s; i++) drive(trackId, drivers);
        assertEquals(s, session.state());
    }

    @Test void partStartCarriesTheTimeOfDay() {
        session = newSession("--calendar=neon", "--quali-seconds=0", "--laps=1", "--seed=1", "--time=dusk");
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        SessionCodec.PartStart start = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
        assertEquals(SessionCodec.DUSK, start.timeOfDay());
    }

    @Test void fastestLapScoresOneExtraPoint() {
        session = newSession("--calendar=neon", "--quali-seconds=0", "--laps=2", "--seed=1");
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.RACE, session.part());
        driveUntil(Session.State.CLASSIFICATION, 0, 0);
        SessionCodec.PartEnd end = SessionCodec.decodePartEnd(out.last(MsgType.PART_END).buf());
        SessionCodec.ResultEntry winner = end.entries().get(0), still = end.entries().get(1);
        assertEquals(0, winner.id());
        assertNotEquals(SessionCodec.NO_LAP, winner.bestLapTicks(), "the driven car set a lap");
        assertEquals(SessionCodec.NO_LAP, still.bestLapTicks());
        assertEquals(evogen.common.game.Scoring.pointsFor(1) + 1, winner.points(), "25 + 1 for the fastest lap");
        assertEquals(winner.points(), winner.total());
        assertEquals(evogen.common.game.Scoring.pointsFor(2), still.points());
    }

    @Test void sprintWeekendRunsQualifyingThenReverseGridSprintThenRace() {
        session = newSession("--calendar=neon", "--quali-seconds=2", "--laps=4", "--sprint=on", "--seed=1");
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.QUALIFYING, session.part());
        tickUntil(Session.State.CLASSIFICATION);
        List<Integer> qualiOrder = session.grid();

        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.SPRINT, session.part());
        SessionCodec.PartStart sprint = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
        assertEquals(WeekendPart.SPRINT.code, sprint.part());
        assertEquals(2, sprint.laps(), "sprint = half the race laps");
        assertEquals(evogen.common.game.Scoring.reverseTopHalf(qualiOrder), sprint.grid());
        assertEquals(List.of(qualiOrder.get(1), qualiOrder.get(0)), sprint.grid(), "two drivers swap");
        tickUntil(Session.State.CLASSIFICATION);
        SessionCodec.PartEnd sprintEnd = SessionCodec.decodePartEnd(out.last(MsgType.PART_END).buf());
        assertEquals(WeekendPart.SPRINT.code, sprintEnd.part());
        int[] totals = new int[2];
        for (SessionCodec.ResultEntry e : sprintEnd.entries()) {
            assertEquals(evogen.common.game.Scoring.sprintPointsFor(e.placement()), e.points(), "sprint points 8-7-6…");
            totals[e.id()] = e.total();
            assertEquals(e.points(), e.total());
        }

        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.RACE, session.part());
        SessionCodec.PartStart race = SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf());
        assertEquals(4, race.laps());
        assertEquals(qualiOrder, race.grid(), "the race starts from the qualifying order, not the sprint result");
        tickUntil(Session.State.CLASSIFICATION);
        SessionCodec.PartEnd end = SessionCodec.decodePartEnd(out.last(MsgType.PART_END).buf());
        for (SessionCodec.ResultEntry e : end.entries()) {
            assertEquals(evogen.common.game.Scoring.pointsFor(e.placement()), e.points());
            assertEquals(totals[e.id()] + e.points(), e.total());
        }
        tickUntil(Session.State.FINAL);
    }

    @Test void sprintWithoutQualifyingReversesSeatOrder() {
        session = newSession("--calendar=neon", "--quali-seconds=0", "--laps=1", "--sprint=on", "--seed=1");
        twoReady();
        ticks(Session.COUNTDOWN_TICKS);
        tickUntil(Session.State.ON_TRACK);
        assertEquals(WeekendPart.SPRINT, session.part());
        assertEquals(List.of(1, 0), session.grid());
        assertEquals(1, SessionCodec.decodePartStart(out.last(MsgType.PART_START).buf()).laps(), "never fewer than one lap");
    }

    @Test void onlyTheHostPicksTheRaceLengthInTheLobby() {
        session = newSession("--calendar=monza", "--quali-seconds=0", "--seed=1");
        LobbyCodec.Welcome a = hello(1, "Host"), b = hello(2, "Guest");
        join(a);
        join(b);
        assertEquals(LobbyCodec.LENGTH_TRACK, LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf()).length());
        lobby(new LobbyEvent.SetLength(2, LobbyCodec.LENGTH_LONG));
        assertEquals(1, session.invalidMessages, "a guest cannot choose");
        lobby(new LobbyEvent.SetLength(1, LobbyCodec.LENGTH_MEDIUM));
        assertEquals(LobbyCodec.LENGTH_MEDIUM, LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf()).length());
        lobby(new LobbyEvent.SetLength(1, 7));
        assertEquals(2, session.invalidMessages, "no such length");
        for (int conn = 1; conn <= 2; conn++) lobby(new LobbyEvent.SetReady(conn, true));
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.SetLength(1, LobbyCodec.LENGTH_SHORT));
        assertEquals(3, session.invalidMessages, "fixed once the session runs");
        // a medium race (25 % of a 305 km GP) at Monza's real lap
        int laps = evogen.server.ServerConfig.parse(new String[] {"--length=medium"}).lapsFor(evogen.common.game.race.Tracks.MONZA);
        assertTrue(laps >= 12 && laps <= 15, "Monza medium race laps " + laps);
    }

    @Test void onlyTheHostSwitchesDamageInTheLobby() {
        session = newSession("--calendar=monza", "--quali-seconds=0", "--seed=1");
        join(hello(1, "Host"));
        join(hello(2, "Guest"));
        assertFalse(LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf()).damage());
        lobby(new LobbyEvent.SetDamage(2, true));
        assertEquals(1, session.invalidMessages, "a guest cannot switch it");
        lobby(new LobbyEvent.SetDamage(1, true));
        assertTrue(LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf()).damage());
        for (int conn = 1; conn <= 2; conn++) lobby(new LobbyEvent.SetReady(conn, true));
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.SetDamage(1, false));
        assertEquals(2, session.invalidMessages, "fixed once the session runs");
    }

    @Test void constructorsChampionshipSumsTeammates() {
        session = newSession("--calendar=neon,monza", "--quali-seconds=0", "--laps=1", "--seed=1");
        LobbyCodec.Welcome a = hello(1, "Ana"), b = hello(2, "Ben"), c = hello(3, "Cy");
        join(a);
        join(b);
        join(c);
        assertEquals(List.of(0, 1, 2), LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf()).seats().stream()
                .map(seat -> seat.player().team()).toList(), "seats are dealt round the teams");
        lobby(new LobbyEvent.SetTeam(3, 0));
        lobby(new LobbyEvent.SetTeam(2, 9));
        assertEquals(1, session.invalidMessages, "team 9 does not exist");
        LobbyCodec.LobbyState ls = LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf());
        assertEquals(List.of(0, 1, 0), ls.seats().stream().map(seat -> seat.player().team()).toList());
        for (int conn = 1; conn <= 3; conn++) lobby(new LobbyEvent.SetReady(conn, true));
        ticks(Session.COUNTDOWN_TICKS);
        lobby(new LobbyEvent.SetTeam(2, 0));
        assertEquals(2, session.invalidMessages, "no team changes once the championship runs");
        SessionCodec.SessionStart start = SessionCodec.decodeSessionStart(out.last(MsgType.SESSION_START).buf());
        assertEquals(List.of(0, 1, 0), start.players().stream().map(evogen.common.game.PlayerInfo::team).toList());

        tickUntil(Session.State.FINAL);
        SessionCodec.SessionEnd fin = SessionCodec.decodeSessionEnd(out.last(MsgType.SESSION_END).buf());
        int[] total = new int[3];
        for (SessionCodec.FinalEntry e : fin.entries()) total[e.id()] = e.total();
        assertTrue(total[0] + total[1] + total[2] > 0);
        assertEquals(java.util.Map.of(0, total[0] + total[2], 1, total[1]), session.teamTotals());
    }

    private LobbyCodec.Welcome watch(int connId, String name) {
        lobby(new LobbyEvent.Hello(connId, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, name, 0, false, true)));
        RecordingOutbox.Sent w = out.last(MsgType.WELCOME);
        assertEquals(connId, w.target());
        return LobbyCodec.decodeWelcome(w.buf());
    }

    @Test void spectatorsGetSnapshotsButCannotDrive() {
        LobbyCodec.Welcome eve = watch(9, "Eve");
        assertEquals(evogen.common.game.GameConstants.SPECTATOR_ID_BASE, eve.playerId(), "spectators get ids from 100");
        join(eve);
        assertEquals(MsgType.JOIN_ACK, out.last(MsgType.JOIN_ACK).type());
        assertEquals(100, out.last(MsgType.JOIN_ACK).target());
        twoReady();
        assertEquals(Session.State.COUNTDOWN, session.state(), "a spectator never blocks the start");
        LobbyCodec.LobbyState ls = LobbyCodec.decodeLobbyState(out.last(MsgType.LOBBY_STATE).buf());
        assertEquals(2, ls.seats().size(), "no seat for the spectator");
        assertEquals(1, ls.spectators());
        ticks(Session.COUNTDOWN_TICKS);
        assertFalse(out.ofType(MsgType.SESSION_START, 100).isEmpty(), "spectators hear the session");
        SessionCodec.SessionStart start = SessionCodec.decodeSessionStart(out.last(MsgType.SESSION_START).buf());
        assertEquals(2, start.players().size());

        tickUntil(Session.State.ON_TRACK);
        ticks(5);
        List<RecordingOutbox.Sent> snaps = out.ofType(MsgType.SNAPSHOT, 100);
        assertFalse(snaps.isEmpty(), "spectators get snapshots");
        ByteBuffer snap = snaps.get(snaps.size() - 1).buf();
        assertEquals(session.part().code, snap.get());
        var s = RaceCodec.read(snap, t -> null);
        assertTrue(s.remotes()[0].present && s.remotes()[1].present, "every car is a remote for a spectator");
        assertFalse(out.ofType(MsgType.EVENT, 100).isEmpty(), "spectators get the track event");

        long before = session.invalidMessages;
        ByteBuffer input = ByteBuffer.allocate(8);
        input.put((byte) session.part().code);
        RaceCodec.writeInput(input, new int[] {0}, new int[] {Buttons.THROTTLE}, 1);
        input.flip();
        session.onMessage(100, Connection.CH_REALTIME, MsgType.INPUT_CMD, input);
        assertEquals(before + 1, session.invalidMessages, "spectators cannot drive");

        LobbyCodec.Welcome late = watch(10, "Fin");
        assertEquals(101, late.playerId());
        assertTrue(late.inSession(), "watching mid-championship is fine");
        out.sent.clear();
        join(late);
        List<Integer> toFin = out.sent.stream().filter(x -> x.target() == 101 && x.kind().equals("udp")).map(RecordingOutbox.Sent::type).toList();
        assertEquals(List.of(MsgType.JOIN_ACK, MsgType.SESSION_START, MsgType.PART_START), toFin.subList(0, 3), "catch-up");

        for (int i = 2; i < evogen.common.game.GameConstants.MAX_SPECTATORS; i++) watch(20 + i, "S" + i);
        lobby(new LobbyEvent.Hello(40, new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Ninth", 0, false, true)));
        assertEquals(LobbyCodec.REJECT_SPECTATORS_FULL, LobbyCodec.decodeReject(out.last(MsgType.REJECT).buf()));
        lobby(new LobbyEvent.Closed(9));
        assertEquals(7, session.spectatorCount());
        tickUntil(Session.State.CLASSIFICATION);
    }

    @Test void anOversizedTunnelFrameDoesNotKillTheSession() {
        hello(1, "Ana");
        assertDoesNotThrow(() -> lobby(new LobbyEvent.Tunnel(1, new byte[2000])));
        assertDoesNotThrow(() -> session.tick(tick++, 0));
    }

    @Test void aFailingLobbyEventIsCountedAndTheNextOneStillRuns() {
        hello(1, "Ana");
        long before = session.invalidMessages;
        lobby(new LobbyEvent.SetTeam(1, 0)); // fine
        lobby(new LobbyEvent.SetAvatar(1, 300)); // out of range
        assertEquals(before + 1, session.invalidMessages);
        lobby(new LobbyEvent.SetAvatar(1, 3));
        assertEquals(before + 1, session.invalidMessages, "a valid avatar is accepted");
    }
}
