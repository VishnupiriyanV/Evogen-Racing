package evogen.server.session;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import evogen.common.game.GameConstants;
import evogen.common.game.LobbyCodec;
import evogen.common.game.PlayerInfo;
import evogen.common.game.Scoring;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Tracks;
import evogen.common.net.Connection;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.common.net.PacketAuth;
import evogen.common.util.Log;
import evogen.server.ServerConfig;
import evogen.server.games.GameContext;
import evogen.server.games.RaceGame;
import evogen.server.net.LobbyEvent;
import evogen.server.net.UdpServer;

/**
 * The championship: lobby, countdown, then for every track on the calendar standings, qualifying,
 * the qualifying classification (the grid), the race and its classification; finally the podium.
 */
public final class Session implements UdpServer.Handler {
    public enum State { LOBBY, COUNTDOWN, STANDINGS, ON_TRACK, CLASSIFICATION, FINAL }

    public static final int COUNTDOWN_TICKS = 90;
    public static final int STANDINGS_TICKS = 180;
    public static final int CLASSIFICATION_TICKS = 180;
    public static final int FINAL_TICKS = 300;
    public static final int START_COUNTDOWN_TICKS = 90;

    /** Not final: the host may change the race length in the lobby (SET_LENGTH). */
    private ServerConfig config;
    private final ServerOutbox out;
    private final int udpPort;
    private final SecureRandom secureRandom;
    private final SplittableRandom random;
    private final ConcurrentLinkedQueue<LobbyEvent> lobbyEvents = new ConcurrentLinkedQueue<>();
    private final PlayerSlot[] slots = new PlayerSlot[GameConstants.MAX_PLAYERS];
    private final Map<Integer, PlayerSlot> slotByConn = new HashMap<>();
    private final ByteBuffer scratch = ByteBuffer.allocate(Connection.MAX_PACKET);
    private final ByteBuffer snapshot = ByteBuffer.allocate(Connection.MAX_PAYLOAD);
    private final Context ctx = new Context();
    private final Spectators spectators = new Spectators();

    private State state = State.LOBBY;
    private int tick = -1;
    private int stateStartTick;
    private int round;
    private WeekendPart part = WeekendPart.QUALIFYING;
    private RaceGame race;
    private boolean raceFailed;
    private boolean humansAtStart;
    private List<Integer> grid = List.of();
    /** The qualifying order (seat order without qualifying): the race grid, also with a sprint. */
    private List<Integer> qualiGrid = List.of();
    private SessionCodec.PartStart lastStart;
    private SessionCodec.PartEnd lastEnd;
    private List<SessionCodec.FinalEntry> lastFinal = List.of();

    public long invalidMessages;

    /** What LAN discovery announces; written by the loop thread, read by the discovery thread. */
    public record LobbyInfo(int players, int phase, int trackId) {}
    private volatile LobbyInfo lobbyInfo;

    public Session(ServerConfig config, ServerOutbox out, int udpPort, SecureRandom secureRandom, SplittableRandom random) {
        this.config = config;
        this.out = out;
        this.udpPort = udpPort;
        this.secureRandom = secureRandom;
        this.random = random;
        for (int i = 0; i < slots.length; i++) slots[i] = new PlayerSlot(i);
        lobbyInfo = new LobbyInfo(0, LobbyCodec.PHASE_LOBBY, trackForRound(0));
    }

    public LobbyInfo lobbyInfo() { return lobbyInfo; }

    public ConcurrentLinkedQueue<LobbyEvent> lobbyEvents() { return lobbyEvents; }
    public State state() { return state; }
    public PlayerSlot slot(int id) { return slots[id]; }
    public int round() { return round; }
    public WeekendPart part() { return part; }
    public List<Integer> grid() { return grid; }
    public int spectatorCount() { return spectators.count(); }
    /** The running part, or null; for read-only observers on the loop thread (spectator feed). */
    public RaceGame race() { return race; }

    private boolean inSession() {
        return state != State.LOBBY && state != State.COUNTDOWN;
    }

    private int ticksInState() {
        return tick - stateStartTick;
    }

    public void tick(int tick, long nowNs) {
        this.tick = tick;
        switch (state) {
            case LOBBY -> { }
            case COUNTDOWN -> { if (ticksInState() >= COUNTDOWN_TICKS) startSession(); }
            case STANDINGS -> { if (ticksInState() >= STANDINGS_TICKS) startWeekend(); }
            case ON_TRACK -> tickRace();
            case CLASSIFICATION -> { if (ticksInState() >= CLASSIFICATION_TICKS) afterClassification(); }
            case FINAL -> { if (ticksInState() >= FINAL_TICKS) enterLobby(); }
        }
    }

    private void setState(State s) {
        state = s;
        stateStartTick = tick;
    }

    public void drainLobbyEvents(long nowNs) {
        for (LobbyEvent e; (e = lobbyEvents.poll()) != null; ) {
            try {
                onLobbyEvent(e);
            } catch (RuntimeException ex) { // one bad lobby event must not take the server loop down
                invalidMessages++;
                Log.warn("lobby event %s failed: %s", e.getClass().getSimpleName(), ex);
            }
        }
    }

    void onLobbyEvent(LobbyEvent e) {
        switch (e) {
            case LobbyEvent.Hello h -> onHello(h.connId(), h.hello());
            case LobbyEvent.SetReady r -> onSetReady(r.connId(), r.ready());
            case LobbyEvent.SetAvatar a -> onSetAvatar(a.connId(), a.avatarIdx());
            case LobbyEvent.SetTeam t -> onSetTeam(t.connId(), t.team());
            case LobbyEvent.SetLength l -> onSetLength(l.connId(), l.length());
            case LobbyEvent.SetDamage d -> onSetDamage(d.connId(), d.on());
            case LobbyEvent.SetTransport t -> onSetTransport(t.connId(), t.mode());
            case LobbyEvent.Tunnel t -> {
                PlayerSlot s = slotByConn.get(t.connId());
                if (s != null) out.tunnelIn(s.id, t.packet());
            }
            case LobbyEvent.Closed c -> onClosed(c.connId());
        }
    }

    /**
     * A name as other players, the log and the dashboard see it: control, line-break and text-direction
     * characters removed (they forge log lines and flip the lobby text), runs of spaces collapsed, trimmed.
     * Blank afterwards means the name is rejected.
     */
    static String cleanName(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        raw.codePoints().forEach(cp -> {
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR || type == Character.PRIVATE_USE
                    || type == Character.UNASSIGNED || type == Character.SURROGATE) return;
            boolean space = Character.isWhitespace(cp) || type == Character.SPACE_SEPARATOR;
            if (space) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') sb.append(' ');
            } else {
                sb.appendCodePoint(cp);
            }
        });
        return sb.toString().trim();
    }

    private void onHello(int connId, LobbyCodec.Hello h) {
        if (h.protoVersion() != LobbyCodec.PROTO_VERSION) { reject(connId, LobbyCodec.REJECT_BAD_VERSION); return; }
        if (cleanName(h.name()).isEmpty()) { reject(connId, LobbyCodec.REJECT_BAD_NAME); return; }
        if (h.spectator() || (h.prevToken() != 0 && spectators.byToken(h.prevToken()) != null)) {
            onSpectatorHello(connId, h);
            return;
        }

        PlayerSlot s = h.prevToken() != 0 ? slotByToken(h.prevToken()) : null;
        if (s != null) {
            if (s.connId >= 0) slotByConn.remove(s.connId);
            s.connId = connId;
            slotByConn.put(connId, s);
            Log.info("%s (seat %d) is back on TCP", s.name, s.id);
        } else {
            if (inSession()) { reject(connId, LobbyCodec.REJECT_IN_PROGRESS); return; }
            s = freeSlot();
            if (s == null || (config.timeTrial() && s.id != 0)) { reject(connId, LobbyCodec.REJECT_FULL); return; }
            s.occupied = true;
            s.name = cleanName(h.name());
            s.avatarIdx = h.avatarIdx();
            s.bot = h.bot();
            chooseColour(s);
            s.token = newToken();
            s.keyHi = secureRandom.nextLong();
            s.keyLo = secureRandom.nextLong();
            s.connId = connId;
            slotByConn.put(connId, s);
            Log.info("%s joined seat %d%s", s.name, s.id, s.bot ? " (bot)" : "");
            if (state == State.COUNTDOWN) cancelCountdown();
        }
        scratch.clear();
        LobbyCodec.encodeWelcome(scratch, new LobbyCodec.Welcome(s.id, s.token, udpPort,
                GameConstants.TICK_HZ, inSession(), s.keyHi, s.keyLo));
        out.lobby(connId, MsgType.WELCOME, scratch.array(), scratch.position());
        broadcastLobbyState();
    }

    /** Spectators may arrive at any time, also mid-championship; they get an id from 100, not a seat. */
    private void onSpectatorHello(int connId, LobbyCodec.Hello h) {
        Spectators.Viewer v = h.prevToken() != 0 ? spectators.byToken(h.prevToken()) : null;
        if (v != null) spectators.bind(v, connId);
        else v = spectators.admit(connId, cleanName(h.name()), newToken(), secureRandom.nextLong(), secureRandom.nextLong());
        if (v == null) { reject(connId, LobbyCodec.REJECT_SPECTATORS_FULL); return; }
        Log.info("%s is watching (spectator %d)", v.name, v.id);
        scratch.clear();
        LobbyCodec.encodeWelcome(scratch, new LobbyCodec.Welcome(v.id, v.token, udpPort, GameConstants.TICK_HZ, inSession(), v.keyHi, v.keyLo));
        out.lobby(connId, MsgType.WELCOME, scratch.array(), scratch.position());
        broadcastLobbyState();
    }

    private void onSpectatorMessage(int id, int channel, int type, ByteBuffer body) {
        Spectators.Viewer v = spectators.byId(id);
        if (channel == Connection.CH_CONTROL && type == MsgType.JOIN_REQ) {
            SessionCodec.JoinReq req = SessionCodec.decodeJoinReq(body);
            if (!acceptsToken(req.token(), req.playerId()) || req.playerId() != id) { invalidMessages++; return; }
            v.udpConnected = true;
            scratch.clear();
            SessionCodec.encodeJoinAck(scratch, new SessionCodec.JoinAck(id, tick, GameConstants.TICK_HZ));
            out.reliable(id, Connection.CH_CONTROL, MsgType.JOIN_ACK, scratch.array(), scratch.position());
            if (inSession()) sendCatchUp(id);
        } else if (channel == Connection.CH_CONTROL && type == MsgType.DISCONNECT) {
            out.dropUdp(id);
            v.udpConnected = false;
        } else {
            invalidMessages++;
        }
    }

    private void reject(int connId, String reason) {
        Log.info("rejecting connection %d: %s", connId, reason);
        scratch.clear();
        LobbyCodec.encodeReject(scratch, reason);
        out.lobby(connId, MsgType.REJECT, scratch.array(), scratch.position());
        out.closeLobby(connId);
    }

    private void onSetReady(int connId, boolean ready) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null || inSession()) return;
        s.ready = ready;
        if (state == State.COUNTDOWN && !ready) {
            cancelCountdown();
        } else if (state == State.LOBBY && allReady()) {
            setState(State.COUNTDOWN);
            Log.info("everyone ready, starting in %d ticks", COUNTDOWN_TICKS);
        }
        broadcastLobbyState();
    }

    private void onSetTransport(int connId, int mode) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null || (mode != LobbyCodec.TRANSPORT_UDP && mode != LobbyCodec.TRANSPORT_TCP)) return;
        out.setTransport(s.id, connId, mode == LobbyCodec.TRANSPORT_TCP);
    }

    private void onSetAvatar(int connId, int avatarIdx) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null) return;
        if (inSession() || avatarIdx < 0 || avatarIdx >= PlayerInfo.AVATARS) {
            invalidMessages++;
            return;
        }
        s.avatarIdx = avatarIdx;
        chooseColour(s);
        broadcastLobbyState();
    }

    /**
     * A driver's car colour is the colour of the helmet they picked (helmet i = colour i), unless another driver already
     * has it, then the first free colour. Bots keep their seat's colour so they do not take the colours people choose.
     * It used to be the seat number for everyone: the host was always colour 0 (amber) whatever they picked.
     */
    private void chooseColour(PlayerSlot s) {
        int want = s.bot ? s.id : s.avatarIdx;
        s.colorIdx = -1;
        if (!colourTaken(want, s)) {
            s.colorIdx = want;
            return;
        }
        for (int c = 0; c < GameConstants.MAX_PLAYERS; c++) {
            if (!colourTaken(c, s)) {
                s.colorIdx = c;
                return;
            }
        }
    }

    private boolean colourTaken(int colour, PlayerSlot self) {
        for (PlayerSlot o : slots) {
            if (o == self || !o.occupied) continue;
            if ((o.colorIdx >= 0 ? o.colorIdx : o.id) == colour) return true;
        }
        return false;
    }

    /** Teams can be changed only in the lobby; out-of-range values are ignored. */
    private void onSetTeam(int connId, int team) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null || inSession() || team < 0 || team >= PlayerInfo.TEAMS) {
            invalidMessages++;
            return;
        }
        s.team = team;
        broadcastLobbyState();
    }

    /**
     * The host (seat 0) picks the race length in the lobby; anyone else, or a value out of range, or once the session
     * has started, is ignored and counted.
     */
    private void onSetLength(int connId, int length) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null || s.id != 0 || inSession() || length < 0 || length >= LobbyCodec.LENGTHS) {
            invalidMessages++;
            return;
        }
        config = config.withLength(LobbyCodec.LENGTH_NAMES[length]);
        broadcastLobbyState();
    }

    /** The host (seat 0) switches the damage rule in the lobby; anyone else, or once the session runs, is ignored. */
    private void onSetDamage(int connId, boolean on) {
        PlayerSlot s = slotByConn.get(connId);
        if (s == null || s.id != 0 || inSession()) {
            invalidMessages++;
            return;
        }
        config = config.withDamage(on);
        broadcastLobbyState();
    }

    private int lengthIndex() {
        int i = java.util.Arrays.asList(LobbyCodec.LENGTH_NAMES).indexOf(config.length());
        return Math.max(0, i);
    }

    /** Constructors' championship: points per team over the drivers in this session. */
    public Map<Integer, Integer> teamTotals() {
        Map<Integer, Integer> scores = new HashMap<>(), teams = new HashMap<>();
        for (PlayerSlot s : slots) {
            if (!s.inSession) continue;
            scores.put(s.id, s.score);
            teams.put(s.id, s.team);
        }
        return Scoring.teamTotals(scores, teams);
    }

    private void onClosed(int connId) {
        Spectators.Viewer watcher = spectators.byConn(connId);
        if (watcher != null) {
            int id = watcher.id;
            spectators.closed(connId);
            out.dropUdp(id);
            Log.info("spectator %d left", id);
            broadcastLobbyState();
            return;
        }
        PlayerSlot s = slotByConn.remove(connId);
        if (s == null || s.connId != connId) return;
        s.connId = -1;
        if (inSession()) {
            Log.info("%s closed TCP, seat kept", s.name);
            return;
        }
        Log.info("%s left the lobby", s.name);
        freeSeat(s);
        if (state == State.COUNTDOWN) cancelCountdown();
        broadcastLobbyState();
    }

    private void cancelCountdown() {
        setState(State.LOBBY);
        Log.info("countdown cancelled");
    }

    private boolean allReady() {
        int n = 0;
        for (PlayerSlot s : slots) {
            if (!s.occupied) continue;
            if (!s.ready) return false;
            n++;
        }
        return n >= (config.timeTrial() ? 1 : GameConstants.MIN_PLAYERS);
    }

    private void broadcastLobbyState() {
        int phase = switch (state) {
            case LOBBY -> LobbyCodec.PHASE_LOBBY;
            case COUNTDOWN -> LobbyCodec.PHASE_COUNTDOWN;
            default -> LobbyCodec.PHASE_IN_SESSION;
        };
        int countdown = state == State.COUNTDOWN ? Math.max(0, COUNTDOWN_TICKS - ticksInState()) : 0;
        List<LobbyCodec.LobbySeat> seats = new ArrayList<>();
        for (PlayerSlot s : slots) {
            if (s.occupied) seats.add(new LobbyCodec.LobbySeat(s.info(), s.ready));
        }
        lobbyInfo = new LobbyInfo(seats.size(), phase, trackForRound(Math.min(round, rounds() - 1)));
        scratch.clear();
        LobbyCodec.encodeLobbyState(scratch, new LobbyCodec.LobbyState(phase, countdown, seats, spectators.count(), lengthIndex(),
                config.damage()));
        for (PlayerSlot s : slots) {
            if (s.occupied && s.connId >= 0) out.lobby(s.connId, MsgType.LOBBY_STATE, scratch.array(), scratch.position());
        }
        for (Spectators.Viewer v : spectators.all()) {
            if (v.occupied && v.connId >= 0) out.lobby(v.connId, MsgType.LOBBY_STATE, scratch.array(), scratch.position());
        }
    }

    private PlayerSlot slotByToken(long token) {
        for (PlayerSlot s : slots) if (s.occupied && s.token == token) return s;
        return null;
    }

    private PlayerSlot freeSlot() {
        for (PlayerSlot s : slots) if (!s.occupied) return s;
        return null;
    }

    private long newToken() {
        long t;
        do t = secureRandom.nextInt() & 0xFFFFFFFFL; while (t == 0 || slotByToken(t) != null || spectators.byToken(t) != null);
        return t;
    }

    private void freeSeat(PlayerSlot s) {
        if (s.connId >= 0) slotByConn.remove(s.connId);
        out.dropUdp(s.id);
        s.clear();
    }

    @Override
    public boolean acceptsToken(long token, int playerId) {
        Spectators.Viewer v = spectators.byId(playerId);
        if (v != null) return v.occupied && v.token == token;
        return playerId >= 0 && playerId < slots.length && slots[playerId].occupied && slots[playerId].token == token;
    }

    @Override
    public byte[] sessionKey(int playerId) {
        Spectators.Viewer v = spectators.byId(playerId);
        if (v != null) return v.occupied ? PacketAuth.key(v.keyHi, v.keyLo) : null;
        if (playerId < 0 || playerId >= slots.length) return null;
        PlayerSlot s = slots[playerId];
        return s.occupied ? PacketAuth.key(s.keyHi, s.keyLo) : null;
    }

    @Override
    public void onMessage(int playerId, int channel, int type, ByteBuffer body) {
        try {
            if (GameConstants.isSpectatorId(playerId)) onSpectatorMessage(playerId, channel, type, body);
            else if (channel == Connection.CH_CONTROL) onControl(playerId, type, body);
            else if (channel == Connection.CH_TURN || channel == Connection.CH_REALTIME) onGameMessage(playerId, type, body);
            else invalidMessages++;
        } catch (BufferUnderflowException | IllegalArgumentException e) {
            invalidMessages++;
        }
    }

    private void onControl(int playerId, int type, ByteBuffer body) {
        PlayerSlot s = slots[playerId];
        if (type == MsgType.JOIN_REQ) {
            SessionCodec.JoinReq req = SessionCodec.decodeJoinReq(body);
            if (!acceptsToken(req.token(), req.playerId()) || req.playerId() != playerId) { invalidMessages++; return; }
            onJoined(s);
        } else if (type == MsgType.DISCONNECT) {
            Log.info("%s disconnected (reason %d)", s.name, SessionCodec.decodeDisconnect(body));
            out.dropUdp(playerId);
            onConnectionLost(s);
        } else {
            invalidMessages++;
        }
    }

    private void onJoined(PlayerSlot s) {
        boolean wasConnected = s.udpConnected;
        s.udpConnected = true;
        scratch.clear();
        SessionCodec.encodeJoinAck(scratch, new SessionCodec.JoinAck(s.id, tick, GameConstants.TICK_HZ));
        out.reliable(s.id, Connection.CH_CONTROL, MsgType.JOIN_ACK, scratch.array(), scratch.position());
        if (inSession() && s.inSession) {
            Log.info("%s reconnected to seat %d", s.name, s.id);
            sendCatchUp(s.id);
            if (!wasConnected) broadcastPlayerStatus(s);
        } else {
            Log.info("%s joined UDP", s.name);
            broadcastLobbyState();
        }
    }

    private void onGameMessage(int playerId, int type, ByteBuffer body) {
        if (state != State.ON_TRACK || race == null || !slots[playerId].inSession) { invalidMessages++; return; }
        int code = body.get() & 0xFF;
        if (code != part.code) { invalidMessages++; return; }
        try {
            race.onMessage(playerId, type, body);
        } catch (RuntimeException e) {
            raceCrashed("onMessage", e);
        }
    }

    @Override
    public void onPacketAcked(int playerId, int tag) {
        if (tag < 0 || state != State.ON_TRACK || race == null) return;
        try {
            race.onSnapshotAcked(playerId, tag);
        } catch (RuntimeException e) {
            raceCrashed("onSnapshotAcked", e);
        }
    }

    @Override
    public void onTimeout(int playerId) {
        Spectators.Viewer v = spectators.byId(playerId);
        if (v != null) {
            v.udpConnected = false;
            return;
        }
        PlayerSlot s = slots[playerId];
        Log.info("%s timed out", s.name);
        onConnectionLost(s);
    }

    private void onConnectionLost(PlayerSlot s) {
        if (!s.udpConnected) return;
        s.udpConnected = false;
        if (!inSession()) {
            broadcastLobbyState();
            return;
        }
        broadcastPlayerStatus(s);
        if (race != null) {
            try {
                race.onConnectionChanged(s.id, false);
            } catch (RuntimeException e) {
                raceCrashed("onConnectionChanged", e);
            }
        }
        if (nobodyLeft()) {
            Log.info("no players left, back to lobby");
            enterLobby();
        }
    }

    private boolean nobodyLeft() {
        boolean anyone = false, anyHuman = false;
        for (PlayerSlot s : slots) {
            if (!s.inSession || !s.udpConnected) continue;
            anyone = true;
            if (!s.bot) anyHuman = true;
        }
        return !anyone || (humansAtStart && !anyHuman);
    }

    private void broadcastPlayerStatus(PlayerSlot s) {
        scratch.clear();
        SessionCodec.encodePlayerStatus(scratch, new SessionCodec.PlayerStatus(s.id, s.udpConnected));
        broadcastSession(MsgType.PLAYER_STATUS);
    }

    private void startSession() {
        round = 0;
        humansAtStart = false;
        for (PlayerSlot s : slots) {
            s.inSession = s.occupied;
            s.score = 0;
            s.lastDelta = 0;
            if (s.occupied && !s.bot) humansAtStart = true;
        }
        Log.info("championship starts: %d rounds, calendar %s", rounds(), config.calendar());
        scratch.clear();
        SessionCodec.encodeSessionStart(scratch, sessionStart());
        broadcastSession(MsgType.SESSION_START);
        sendCustomTracks(-1);
        enterStandings();
        broadcastLobbyState();
    }

    private int rounds() {
        return config.calendar().size();
    }

    private int trackForRound(int r) {
        return config.calendar().get(r);
    }

    private SessionCodec.SessionStart sessionStart() {
        return new SessionCodec.SessionStart(rounds(), config.calendar(), sessionPlayers());
    }

    private List<PlayerInfo> sessionPlayers() {
        List<PlayerInfo> players = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) players.add(s.info());
        return players;
    }

    private void enterStandings() {
        setState(State.STANDINGS);
        Log.info("standings: round %d/%d next %s", round + 1, rounds(), Tracks.byId(trackForRound(round)).name);
        scratch.clear();
        SessionCodec.encodeStandings(scratch, standings(STANDINGS_TICKS));
        broadcastSession(MsgType.STANDINGS);
    }

    private SessionCodec.Standings standings(int duration) {
        List<SessionCodec.StandingsEntry> entries = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) entries.add(new SessionCodec.StandingsEntry(s.id, s.score, s.lastDelta));
        return new SessionCodec.Standings(round + 1, rounds(), trackForRound(round), duration, entries);
    }

    private void startWeekend() {
        grid = seatOrder();
        qualiGrid = grid;
        for (PlayerSlot s : slots) s.lastDelta = 0;
        if (config.qualiSeconds() != 0 || config.timeTrial()) startPart(WeekendPart.QUALIFYING);
        else startAfterQualifying();
    }

    /** Sprint (reversed top half of the qualifying order) if --sprint=on, else straight to the race. */
    private void startAfterQualifying() {
        if (config.sprint()) {
            grid = Scoring.reverseTopHalf(qualiGrid);
            startPart(WeekendPart.SPRINT);
        } else {
            grid = qualiGrid;
            startPart(WeekendPart.RACE);
        }
    }

    static final int QUALI_MIN_S = 90, QUALI_MAX_S = 300;
    static final double QUALI_PACE_PX_S = 130, QUALI_LAPS_WORTH = 3.2;

    /**
     * --quali-seconds if given, else time for about three laps at a typical pace on this track (drivers
     * can vote to end it early), plus the time the last garage waits to be released.
     */
    private int qualiSeconds(int trackId) {
        if (config.timeTrial()) return config.timeTrialMinutes() * 60;
        if (config.qualiSeconds() > 0) return config.qualiSeconds();
        var t = Tracks.byId(trackId);
        double lap = 0;
        for (int i = 0; i < t.xs.length; i++) {
            int j = (i + 1) % t.xs.length;
            lap += Math.hypot(t.xs[j] - t.xs[i], t.ys[j] - t.ys[i]);
        }
        int release = evogen.common.game.race.Paddock.releaseTick(seatOrder().size() - 1) / GameConstants.TICK_HZ;
        return release + (int) Math.max(QUALI_MIN_S, Math.min(QUALI_MAX_S, Math.round(lap / QUALI_PACE_PX_S * QUALI_LAPS_WORTH)));
    }

    private List<Integer> seatOrder() {
        List<Integer> ids = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) ids.add(s.id);
        return ids;
    }

    private void startPart(WeekendPart p) {
        setState(State.ON_TRACK);
        part = p;
        raceFailed = false;
        race = new RaceGame(p, trackForRound(round));
        int duration = p == WeekendPart.QUALIFYING ? qualiSeconds(trackForRound(round)) * GameConstants.TICK_HZ : 0;
        List<PlayerInfo> gridPlayers = new ArrayList<>();
        for (int id : grid) gridPlayers.add(slots[id].info());
        try {
            race.onStart(ctx, gridPlayers, START_COUNTDOWN_TICKS, duration);
        } catch (RuntimeException e) {
            raceCrashed("onStart", e);
        }
        lastStart = new SessionCodec.PartStart(p.code, race.trackId(), raceFailed ? 0 : race.laps(),
                START_COUNTDOWN_TICKS, duration, grid, raceFailed ? 0 : race.weather(), config.timeFor(race.trackId()));
        Log.info("%s starts, grid %s", p.displayName, grid);
        scratch.clear();
        SessionCodec.encodePartStart(scratch, lastStart);
        broadcastSession(MsgType.PART_START);
    }

    private void tickRace() {
        if (!raceFailed) {
            try {
                race.tick(tick);
                sendSnapshots();
            } catch (RuntimeException e) {
                raceCrashed("tick", e);
            }
        }
        boolean done;
        try {
            done = raceFailed || race.isComplete() || ticksInState() >= race.maxDurationTicks();
        } catch (RuntimeException e) {
            raceCrashed("isComplete", e);
            done = true;
        }
        if (done) enterClassification();
    }

    private void sendSnapshots() {
        for (PlayerSlot s : slots) {
            if (!s.inSession || !s.udpConnected) continue;
            snapshot.clear();
            snapshot.put((byte) part.code);
            snapshot.putInt(tick);
            race.writeSnapshotFor(s.id, tick, snapshot);
            snapshot.flip();
            if (!out.allowSnapshot(s.id, snapshot.remaining() + Header.SIZE)) continue;
            out.unreliable(s.id, MsgType.SNAPSHOT, snapshot, tick);
        }
        for (Spectators.Viewer v : spectators.all()) {
            if (!v.occupied || !v.udpConnected) continue;
            snapshot.clear();
            snapshot.put((byte) part.code);
            snapshot.putInt(tick);
            race.writeSnapshotFor(v.id, tick, snapshot);
            snapshot.flip();
            if (!out.allowSnapshot(v.id, snapshot.remaining() + Header.SIZE)) continue;
            out.unreliable(v.id, MsgType.SNAPSHOT, snapshot, tick);
        }
    }

    private void raceCrashed(String where, RuntimeException e) {
        Log.error("%s crashed in %s: %s", part, where, e);
        e.printStackTrace();
        raceFailed = true;
    }

    private void enterClassification() {
        Map<Integer, Integer> placements = safePlacements();
        List<SessionCodec.ResultEntry> entries = new ArrayList<>();
        boolean scores = part != WeekendPart.QUALIFYING;
        Map<Integer, Integer> bestLaps = new HashMap<>();
        for (PlayerSlot s : slots) if (s.inSession) bestLaps.put(s.id, safeBestLap(s.id));
        int fastestLap = part == WeekendPart.RACE ? Scoring.fastestLapBonusHolder(placements, bestLaps) : -1;
        if (fastestLap >= 0) Log.info("fastest lap point: player %d (%d ticks)", fastestLap, bestLaps.get(fastestLap));
        for (PlayerSlot s : slots) {
            if (!s.inSession) continue;
            int placement = placements.get(s.id);
            int points = !scores ? 0 : part == WeekendPart.SPRINT ? Scoring.sprintPointsFor(placement)
                    : Scoring.pointsFor(placement) + (s.id == fastestLap ? Scoring.FASTEST_LAP_BONUS : 0);
            if (scores) {
                s.score += points;
                s.lastDelta += points;
            }
            entries.add(new SessionCodec.ResultEntry(s.id, placement, points, s.score, bestLaps.get(s.id)));
        }
        entries.sort((a, b) -> a.placement() != b.placement() ? Integer.compare(a.placement(), b.placement()) : Integer.compare(a.id(), b.id()));
        if (part == WeekendPart.QUALIFYING) {
            List<Integer> order = new ArrayList<>();
            for (SessionCodec.ResultEntry e : entries) order.add(e.id());
            grid = List.copyOf(order);
            qualiGrid = grid;
        }
        int trackId = race.trackId();
        if (!raceFailed) race.saveReplay();
        if (!raceFailed && config.timeTrial()) race.saveGhost();
        race = null;
        setState(State.CLASSIFICATION);
        Log.info("%s classification: %s", part.displayName, placements);
        lastEnd = new SessionCodec.PartEnd(part.code, trackId, CLASSIFICATION_TICKS, entries);
        scratch.clear();
        SessionCodec.encodePartEnd(scratch, lastEnd);
        broadcastSession(MsgType.PART_END);
    }

    private int safeBestLap(int id) {
        try {
            return raceFailed ? SessionCodec.NO_LAP : race.bestLapTicks(id);
        } catch (RuntimeException e) {
            return SessionCodec.NO_LAP;
        }
    }

    private Map<Integer, Integer> safePlacements() {
        Map<Integer, Integer> fromRace = Map.of();
        try {
            if (!raceFailed && race.placements() != null) fromRace = race.placements();
        } catch (RuntimeException e) {
            Log.error("placements() failed: %s", e);
        }
        int seats = sessionPlayers().size();
        Map<Integer, Integer> result = new HashMap<>();
        int fallback = 1;
        for (int id : grid) {
            Integer p = fromRace.get(id);
            result.put(id, p != null && p >= 1 && p <= seats ? p : fromRace.isEmpty() ? fallback : seats);
            fallback++;
        }
        return result;
    }

    private void afterClassification() {
        if (part == WeekendPart.QUALIFYING && !config.timeTrial()) {
            startAfterQualifying();
            return;
        }
        if (part == WeekendPart.SPRINT) {
            grid = qualiGrid;
            startPart(WeekendPart.RACE);
            return;
        }
        round++;
        if (round < rounds()) enterStandings();
        else enterFinal();
    }

    private void enterFinal() {
        setState(State.FINAL);
        Map<Integer, Integer> totals = new HashMap<>();
        for (PlayerSlot s : slots) if (s.inSession) totals.put(s.id, s.score);
        Map<Integer, Integer> places = Scoring.placementsFromScores(totals);
        List<SessionCodec.FinalEntry> entries = new ArrayList<>();
        for (PlayerSlot s : slots) {
            if (s.inSession) entries.add(new SessionCodec.FinalEntry(s.id, s.score, places.get(s.id)));
        }
        lastFinal = entries;
        Log.info("championship standings: %s, constructors %s", places, teamTotals());
        scratch.clear();
        SessionCodec.encodeSessionEnd(scratch, new SessionCodec.SessionEnd(FINAL_TICKS, entries));
        broadcastSession(MsgType.SESSION_END);
    }

    private void enterLobby() {
        race = null;
        for (PlayerSlot s : slots) {
            if (!s.occupied) continue;
            if (s.connId < 0) {
                freeSeat(s);
                continue;
            }
            s.ready = false;
            s.score = 0;
            s.lastDelta = 0;
            s.inSession = false;
        }
        setState(State.LOBBY);
        Log.info("back to lobby");
        broadcastLobbyState();
    }

    private void sendCatchUp(int id) {
        scratch.clear();
        SessionCodec.encodeSessionStart(scratch, sessionStart());
        sendSession(id, MsgType.SESSION_START);
        sendCustomTracks(id);

        int remaining;
        scratch.clear();
        switch (state) {
            case STANDINGS -> {
                remaining = Math.max(0, STANDINGS_TICKS - ticksInState());
                SessionCodec.encodeStandings(scratch, standings(remaining));
                sendSession(id, MsgType.STANDINGS);
            }
            case ON_TRACK -> {
                remaining = Math.max(0, START_COUNTDOWN_TICKS - ticksInState());
                SessionCodec.encodePartStart(scratch, new SessionCodec.PartStart(lastStart.part(), lastStart.trackId(),
                        lastStart.laps(), remaining, lastStart.durationTicks(), lastStart.grid(), lastStart.weather(),
                        lastStart.timeOfDay()));
                sendSession(id, MsgType.PART_START);
                try {
                    race.onConnectionChanged(id, true);
                } catch (RuntimeException e) {
                    raceCrashed("onConnectionChanged", e);
                }
            }
            case CLASSIFICATION -> {
                remaining = Math.max(0, CLASSIFICATION_TICKS - ticksInState());
                SessionCodec.encodePartEnd(scratch, new SessionCodec.PartEnd(lastEnd.part(), lastEnd.trackId(), remaining, lastEnd.entries()));
                sendSession(id, MsgType.PART_END);
            }
            case FINAL -> {
                remaining = Math.max(0, FINAL_TICKS - ticksInState());
                SessionCodec.encodeSessionEnd(scratch, new SessionCodec.SessionEnd(remaining, lastFinal));
                sendSession(id, MsgType.SESSION_END);
            }
            default -> { }
        }
    }

    /** TRACK_DATA for every custom circuit on the calendar, so screens can name it; -1 = everyone. */
    private void sendCustomTracks(int playerId) {
        for (int id : config.calendar().stream().distinct().toList()) {
            if (!evogen.common.game.race.Tracks.isCustom(id)) continue;
            byte[] data = evogen.common.game.race.TrackFile.message(id);
            if (playerId >= 0) {
                out.reliable(playerId, Connection.CH_SESSION, MsgType.TRACK_DATA, data, data.length);
                continue;
            }
            for (PlayerSlot s : slots) {
                if (s.inSession && s.udpConnected) out.reliable(s.id, Connection.CH_SESSION, MsgType.TRACK_DATA, data, data.length);
            }
        }
    }

    private void broadcastSession(int type) {
        for (PlayerSlot s : slots) {
            if (s.inSession && s.udpConnected) sendSession(s.id, type);
        }
        for (Spectators.Viewer v : spectators.all()) if (v.occupied && v.udpConnected) sendSession(v.id, type);
    }

    private void sendSession(int playerId, int type) {
        out.reliable(playerId, Connection.CH_SESSION, type, scratch.array(), scratch.position());
    }

    private final class Context implements GameContext {
        @Override public int tick() { return tick; }

        @Override
        public void sendTo(int playerId, int channel, int type, byte[] body, int len) {
            if (isConnected(playerId)) out.reliable(playerId, channel, type, body, len);
        }

        @Override
        public void broadcast(int channel, int type, byte[] body, int len) {
            for (PlayerSlot s : slots) {
                if (s.inSession && s.udpConnected) out.reliable(s.id, channel, type, body, len);
            }
            for (Spectators.Viewer v : spectators.all()) if (v.occupied && v.udpConnected) out.reliable(v.id, channel, type, body, len);
        }

        @Override
        public boolean isConnected(int playerId) {
            Spectators.Viewer v = spectators.byId(playerId);
            if (v != null) return v.occupied && v.udpConnected;
            return playerId >= 0 && playerId < slots.length && slots[playerId].udpConnected;
        }

        @Override public long rttMicros(int playerId) { return out.rttMicros(playerId); }
        @Override public SplittableRandom random() { return random; }
        @Override public ServerConfig config() { return config; }
        @Override public void log(String message) { Log.info("[%s] %s", part, message); }
    }
}
