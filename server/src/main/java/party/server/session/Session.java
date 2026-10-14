package party.server.session;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import party.common.game.GameConstants;
import party.common.game.LobbyCodec;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.Scoring;
import party.common.game.SessionCodec;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.util.Log;
import party.server.ServerConfig;
import party.server.games.GameContext;
import party.server.games.Minigame;
import party.server.games.MinigameRegistry;
import party.server.net.LobbyEvent;
import party.server.net.UdpServer;

/**
 * The party flow (docs/02 §5): lobby, countdown, then board / intro / minigame / results for
 * each round, and a final podium. Runs entirely on the server loop thread; TCP threads only
 * queue LobbyEvents and the UDP server calls the Handler methods from the same loop.
 */
public final class Session implements UdpServer.Handler {
    public enum State { LOBBY, COUNTDOWN, BOARD, INTRO, MINIGAME, RESULTS, FINAL }

    public static final int COUNTDOWN_TICKS = 90;
    public static final int BOARD_TICKS = 150;
    public static final int INTRO_TICKS = 180;
    public static final int RESULTS_TICKS = 150;
    public static final int FINAL_TICKS = 240;
    public static final int GAME_COUNTDOWN_TICKS = 90;

    private final ServerConfig config;
    private final ServerOutbox out;
    private final MinigameRegistry registry;
    private final int udpPort;
    private final SecureRandom secureRandom;
    private final SplittableRandom random;
    private final ConcurrentLinkedQueue<LobbyEvent> lobbyEvents = new ConcurrentLinkedQueue<>();
    private final PlayerSlot[] slots = new PlayerSlot[GameConstants.MAX_PLAYERS];
    private final Map<Integer, PlayerSlot> slotByConn = new HashMap<>();
    private final ByteBuffer scratch = ByteBuffer.allocate(Connection.MAX_PACKET);
    private final ByteBuffer snapshot = ByteBuffer.allocate(Connection.MAX_PAYLOAD);
    private final Context ctx = new Context();

    private State state = State.LOBBY;
    private int tick = -1; // last tick processed; events before the first tick count from here
    private int stateStartTick;
    private int round;
    private Minigame game;
    private MinigameId gameId;
    private boolean gameFailed;
    private boolean humansAtStart;
    private List<SessionCodec.EndEntry> lastEnd = List.of();
    private List<SessionCodec.FinalEntry> lastFinal = List.of();

    public long invalidMessages;

    public Session(ServerConfig config, ServerOutbox out, MinigameRegistry registry, int udpPort,
                   SecureRandom secureRandom, SplittableRandom random) {
        this.config = config;
        this.out = out;
        this.registry = registry;
        this.udpPort = udpPort;
        this.secureRandom = secureRandom;
        this.random = random;
        for (int i = 0; i < slots.length; i++) slots[i] = new PlayerSlot(i);
    }

    public ConcurrentLinkedQueue<LobbyEvent> lobbyEvents() { return lobbyEvents; }
    public State state() { return state; }
    public PlayerSlot slot(int id) { return slots[id]; }
    public int round() { return round; }

    private boolean inSession() {
        return state != State.LOBBY && state != State.COUNTDOWN;
    }

    private int ticksInState() {
        return tick - stateStartTick;
    }

    // =====================================================================================
    // Tick
    // =====================================================================================

    public void tick(int tick, long nowNs) {
        this.tick = tick;
        switch (state) {
            case LOBBY -> { }
            case COUNTDOWN -> { if (ticksInState() >= COUNTDOWN_TICKS) startSession(); }
            case BOARD -> { if (ticksInState() >= BOARD_TICKS) enterIntro(); }
            case INTRO -> { if (ticksInState() >= INTRO_TICKS) enterMinigame(); }
            case MINIGAME -> tickGame();
            case RESULTS -> { if (ticksInState() >= RESULTS_TICKS) afterResults(); }
            case FINAL -> { if (ticksInState() >= FINAL_TICKS) enterLobby(); }
        }
    }

    private void setState(State s) {
        state = s;
        stateStartTick = tick;
    }

    // =====================================================================================
    // Lobby (TCP)
    // =====================================================================================

    public void drainLobbyEvents(long nowNs) {
        for (LobbyEvent e; (e = lobbyEvents.poll()) != null; ) onLobbyEvent(e);
    }

    void onLobbyEvent(LobbyEvent e) {
        switch (e) {
            case LobbyEvent.Hello h -> onHello(h.connId(), h.hello());
            case LobbyEvent.SetReady r -> onSetReady(r.connId(), r.ready());
            case LobbyEvent.SetAvatar a -> onSetAvatar(a.connId(), a.avatarIdx());
            case LobbyEvent.SetTransport t -> onSetTransport(t.connId(), t.mode());
            case LobbyEvent.Tunnel t -> {
                PlayerSlot s = slotByConn.get(t.connId());
                if (s != null) out.tunnelIn(s.id, t.packet());
            }
            case LobbyEvent.Closed c -> onClosed(c.connId());
        }
    }

    private void onHello(int connId, LobbyCodec.Hello h) {
        if (h.protoVersion() != LobbyCodec.PROTO_VERSION) { reject(connId, LobbyCodec.REJECT_BAD_VERSION); return; }
        if (h.name().isBlank()) { reject(connId, LobbyCodec.REJECT_BAD_NAME); return; }

        PlayerSlot s = h.prevToken() != 0 ? slotByToken(h.prevToken()) : null;
        if (s != null) {
            if (s.connId >= 0) slotByConn.remove(s.connId);
            s.connId = connId;
            slotByConn.put(connId, s);
            Log.info("%s (seat %d) is back on TCP", s.name, s.id);
        } else {
            if (inSession()) { reject(connId, LobbyCodec.REJECT_IN_PROGRESS); return; }
            s = freeSlot();
            if (s == null) { reject(connId, LobbyCodec.REJECT_FULL); return; }
            s.occupied = true;
            s.name = h.name().trim();
            s.avatarIdx = h.avatarIdx();
            s.bot = h.bot();
            s.token = newToken();
            s.connId = connId;
            slotByConn.put(connId, s);
            Log.info("%s joined seat %d%s", s.name, s.id, s.bot ? " (bot)" : "");
            if (state == State.COUNTDOWN) cancelCountdown();
        }
        scratch.clear();
        LobbyCodec.encodeWelcome(scratch, new LobbyCodec.Welcome(s.id, s.token, udpPort,
                GameConstants.TICK_HZ, inSession()));
        out.lobby(connId, MsgType.WELCOME, scratch.array(), scratch.position());
        broadcastLobbyState();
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
        s.avatarIdx = avatarIdx;
        broadcastLobbyState();
    }

    private void onClosed(int connId) {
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
        return n >= GameConstants.MIN_PLAYERS;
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
        scratch.clear();
        LobbyCodec.encodeLobbyState(scratch, new LobbyCodec.LobbyState(phase, countdown, seats));
        for (PlayerSlot s : slots) {
            if (s.occupied && s.connId >= 0) out.lobby(s.connId, MsgType.LOBBY_STATE, scratch.array(), scratch.position());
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
        do t = secureRandom.nextInt() & 0xFFFFFFFFL; while (t == 0 || slotByToken(t) != null);
        return t;
    }

    private void freeSeat(PlayerSlot s) {
        if (s.connId >= 0) slotByConn.remove(s.connId);
        out.dropUdp(s.id);
        s.clear();
    }

    // =====================================================================================
    // UDP (UdpServer.Handler)
    // =====================================================================================

    @Override
    public boolean acceptsToken(long token, int playerId) {
        return playerId >= 0 && playerId < slots.length && slots[playerId].occupied && slots[playerId].token == token;
    }

    @Override
    public void onMessage(int playerId, int channel, int type, ByteBuffer body) {
        try {
            if (channel == Connection.CH_CONTROL) onControl(playerId, type, body);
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
            sendCatchUp(s);
            if (!wasConnected) broadcastPlayerStatus(s);
        } else {
            Log.info("%s joined UDP", s.name);
            broadcastLobbyState();
        }
    }

    private void onGameMessage(int playerId, int type, ByteBuffer body) {
        if (state != State.MINIGAME || game == null || !slots[playerId].inSession) { invalidMessages++; return; }
        int id = body.get() & 0xFF;
        if (id != gameId.code) { invalidMessages++; return; }
        try {
            game.onMessage(playerId, type, body);
        } catch (RuntimeException e) {
            gameCrashed("onMessage", e);
        }
    }

    @Override
    public void onPacketAcked(int playerId, int tag) {
        if (tag < 0 || state != State.MINIGAME || game == null || !gameId.realtime) return;
        try {
            game.onSnapshotAcked(playerId, tag);
        } catch (RuntimeException e) {
            gameCrashed("onSnapshotAcked", e);
        }
    }

    @Override
    public void onTimeout(int playerId) {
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
        if (game != null) {
            try {
                game.onConnectionChanged(s.id, false);
            } catch (RuntimeException e) {
                gameCrashed("onConnectionChanged", e);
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

    // =====================================================================================
    // Session flow
    // =====================================================================================

    private void startSession() {
        round = 0;
        humansAtStart = false;
        for (PlayerSlot s : slots) {
            s.inSession = s.occupied;
            s.score = 0;
            s.lastDelta = 0;
            if (s.occupied && !s.bot) humansAtStart = true;
        }
        Log.info("session starts: %d rounds, playlist %s", config.rounds(), config.playlist());
        scratch.clear();
        SessionCodec.encodeSessionStart(scratch, sessionStart());
        broadcastSession(MsgType.SESSION_START);
        enterBoard();
        broadcastLobbyState(); // now says "in session"
    }

    private SessionCodec.SessionStart sessionStart() {
        List<Integer> games = new ArrayList<>();
        for (int i = 0; i < config.rounds(); i++) games.add(gameCodeForRound(i));
        return new SessionCodec.SessionStart(config.rounds(), games, sessionPlayers());
    }

    private List<PlayerInfo> sessionPlayers() {
        List<PlayerInfo> players = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) players.add(s.info());
        return players;
    }

    private int gameCodeForRound(int r) {
        List<Integer> playlist = config.playlist();
        return playlist.get(r % playlist.size());
    }

    private void enterBoard() {
        setState(State.BOARD);
        Log.info("board: round %d/%d next %s", round + 1, config.rounds(), MinigameId.fromCode(gameCodeForRound(round)));
        scratch.clear();
        SessionCodec.encodeBoardState(scratch, boardState(BOARD_TICKS));
        broadcastSession(MsgType.BOARD_STATE);
    }

    private SessionCodec.BoardState boardState(int duration) {
        List<SessionCodec.BoardEntry> entries = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) entries.add(new SessionCodec.BoardEntry(s.id, s.score, s.lastDelta));
        return new SessionCodec.BoardState(round + 1, config.rounds(), gameCodeForRound(round), duration, entries);
    }

    private void enterIntro() {
        setState(State.INTRO);
        gameId = MinigameId.fromCode(gameCodeForRound(round));
        scratch.clear();
        SessionCodec.encodeMinigameIntro(scratch, new SessionCodec.MinigameIntro(gameId.code, INTRO_TICKS));
        broadcastSession(MsgType.MINIGAME_INTRO);
    }

    private void enterMinigame() {
        setState(State.MINIGAME);
        gameFailed = false;
        game = registry.create(gameId);
        Log.info("minigame %s starts", gameId.displayName);
        scratch.clear();
        SessionCodec.encodeMinigameStart(scratch, minigameStart(GAME_COUNTDOWN_TICKS));
        broadcastSession(MsgType.MINIGAME_START);
        try {
            game.onStart(ctx, sessionPlayers(), GAME_COUNTDOWN_TICKS);
        } catch (RuntimeException e) {
            gameCrashed("onStart", e);
        }
    }

    private SessionCodec.MinigameStart minigameStart(int countdown) {
        List<Integer> seats = new ArrayList<>();
        for (PlayerSlot s : slots) if (s.inSession) seats.add(s.id);
        return new SessionCodec.MinigameStart(gameId.code, countdown, seats);
    }

    private void tickGame() {
        if (!gameFailed) {
            try {
                game.tick(tick);
                if (game.wantsSnapshots()) sendSnapshots();
            } catch (RuntimeException e) {
                gameCrashed("tick", e);
            }
        }
        boolean done;
        try {
            done = gameFailed || game.isComplete() || ticksInState() >= game.maxDurationTicks();
        } catch (RuntimeException e) {
            gameCrashed("isComplete", e);
            done = true;
        }
        if (done) enterResults();
    }

    private void sendSnapshots() {
        for (PlayerSlot s : slots) {
            if (!s.inSession || !s.udpConnected) continue;
            snapshot.clear();
            snapshot.put((byte) gameId.code);
            snapshot.putInt(tick);
            game.writeSnapshotFor(s.id, tick, snapshot);
            snapshot.flip();
            out.unreliable(s.id, MsgType.SNAPSHOT, snapshot, tick);
        }
    }

    private void gameCrashed(String where, RuntimeException e) {
        Log.error("minigame %s crashed in %s: %s", gameId, where, e);
        e.printStackTrace();
        gameFailed = true;
    }

    private void enterResults() {
        Map<Integer, Integer> placements = safePlacements();
        List<SessionCodec.EndEntry> entries = new ArrayList<>();
        for (PlayerSlot s : slots) {
            if (!s.inSession) continue;
            int placement = placements.get(s.id);
            int points = Scoring.pointsFor(placement);
            s.score += points;
            s.lastDelta = points;
            entries.add(new SessionCodec.EndEntry(s.id, placement, points, s.score));
        }
        lastEnd = entries;
        game = null;
        setState(State.RESULTS);
        Log.info("minigame %s over: %s", gameId.displayName, placements);
        scratch.clear();
        SessionCodec.encodeMinigameEnd(scratch, new SessionCodec.MinigameEnd(gameId.code, RESULTS_TICKS, entries));
        broadcastSession(MsgType.MINIGAME_END);
    }

    /** The game's placements, with any missing seat put last. Never throws. */
    private Map<Integer, Integer> safePlacements() {
        Map<Integer, Integer> fromGame = Map.of();
        try {
            if (game.placements() != null) fromGame = game.placements();
        } catch (RuntimeException e) {
            Log.error("placements() failed: %s", e);
        }
        int seats = sessionPlayers().size();
        Map<Integer, Integer> result = new HashMap<>();
        for (PlayerSlot s : slots) {
            if (!s.inSession) continue;
            Integer p = fromGame.get(s.id);
            result.put(s.id, p != null && p >= 1 && p <= seats ? p : seats);
        }
        return result;
    }

    private void afterResults() {
        round++;
        if (round < config.rounds()) enterBoard();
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
        Log.info("final standings: %s", places);
        scratch.clear();
        SessionCodec.encodeSessionEnd(scratch, new SessionCodec.SessionEnd(FINAL_TICKS, entries));
        broadcastSession(MsgType.SESSION_END);
    }

    private void enterLobby() {
        game = null;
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

    // =====================================================================================
    // Reconnection catch-up (docs/04 §6)
    // =====================================================================================

    private void sendCatchUp(PlayerSlot s) {
        scratch.clear();
        SessionCodec.encodeSessionStart(scratch, sessionStart());
        sendSession(s.id, MsgType.SESSION_START);

        int remaining;
        scratch.clear();
        switch (state) {
            case BOARD -> {
                remaining = Math.max(0, BOARD_TICKS - ticksInState());
                SessionCodec.encodeBoardState(scratch, boardState(remaining));
                sendSession(s.id, MsgType.BOARD_STATE);
            }
            case INTRO -> {
                remaining = Math.max(0, INTRO_TICKS - ticksInState());
                SessionCodec.encodeMinigameIntro(scratch, new SessionCodec.MinigameIntro(gameId.code, remaining));
                sendSession(s.id, MsgType.MINIGAME_INTRO);
            }
            case MINIGAME -> {
                remaining = Math.max(0, GAME_COUNTDOWN_TICKS - ticksInState());
                SessionCodec.encodeMinigameStart(scratch, minigameStart(remaining));
                sendSession(s.id, MsgType.MINIGAME_START);
                try {
                    game.onConnectionChanged(s.id, true);
                } catch (RuntimeException e) {
                    gameCrashed("onConnectionChanged", e);
                }
            }
            case RESULTS -> {
                remaining = Math.max(0, RESULTS_TICKS - ticksInState());
                SessionCodec.encodeMinigameEnd(scratch, new SessionCodec.MinigameEnd(gameId.code, remaining, lastEnd));
                sendSession(s.id, MsgType.MINIGAME_END);
            }
            case FINAL -> {
                remaining = Math.max(0, FINAL_TICKS - ticksInState());
                SessionCodec.encodeSessionEnd(scratch, new SessionCodec.SessionEnd(remaining, lastFinal));
                sendSession(s.id, MsgType.SESSION_END);
            }
            default -> { }
        }
    }

    // =====================================================================================
    // Sending helpers (scratch holds the encoded body)
    // =====================================================================================

    private void broadcastSession(int type) {
        for (PlayerSlot s : slots) {
            if (s.inSession && s.udpConnected) sendSession(s.id, type);
        }
    }

    private void sendSession(int playerId, int type) {
        out.reliable(playerId, Connection.CH_SESSION, type, scratch.array(), scratch.position());
    }

    /** The GameContext handed to minigames. */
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
        }

        @Override
        public boolean isConnected(int playerId) {
            return playerId >= 0 && playerId < slots.length && slots[playerId].udpConnected;
        }

        @Override public boolean isBot(int playerId) { return slots[playerId].bot; }
        @Override public long rttMicros(int playerId) { return out.rttMicros(playerId); }
        @Override public SecureRandom secureRandom() { return secureRandom; }
        @Override public SplittableRandom random() { return random; }
        @Override public ServerConfig config() { return config; }
        @Override public void log(String message) { Log.info("[%s] %s", gameId, message); }
    }
}
