package party.netclient;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.LobbyCodec;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.SessionCodec;
import party.common.net.Connection;
import party.common.net.MsgType;

/**
 * Plain data about the party that screens and bots read. Updated only by apply(), on the thread
 * that drains the session's events.
 */
public final class ClientModel {
    public enum Phase { CONNECTING, LOBBY, COUNTDOWN, BOARD, INTRO, GAME, RESULTS, FINAL, DISCONNECTED }

    public Phase phase = Phase.CONNECTING;
    public int myId = -1;
    public long token;
    public final Map<Integer, PlayerInfo> players = new TreeMap<>();
    public final Map<Integer, Boolean> ready = new TreeMap<>();
    public final Map<Integer, Integer> scores = new TreeMap<>();
    public final Map<Integer, Integer> lastDelta = new TreeMap<>();
    public List<Integer> playlist = List.of();
    public int round;
    public int rounds;
    public MinigameId currentGame;
    public MinigameId nextGame;
    /** Ticks the current phase lasts, as told by the server when it started. */
    public int phaseDurationTicks;
    public int lobbyCountdownTicks;
    public int[] seatPlayerIds = new int[0];
    public List<SessionCodec.EndEntry> lastResults = List.of();
    public List<SessionCodec.FinalEntry> finalStandings = List.of();
    public String lastError;
    /** Bumped every time the phase changes, so screens can notice a repeat of the same phase. */
    public int phaseSerial;

    public void apply(NetEvent e) {
        switch (e) {
            case NetEvent.Welcome w -> {
                myId = w.welcome().playerId();
                token = w.welcome().token();
            }
            case NetEvent.LobbyState ls -> applyLobby(ls.state());
            case NetEvent.Joined j -> myId = j.playerId();
            case NetEvent.Message m -> {
                if (m.channel() == Connection.CH_SESSION) applySession(m.type(), ByteBuffer.wrap(m.body()));
            }
            case NetEvent.Rejected r -> fail(r.reason());
            case NetEvent.ConnectFailed f -> fail(f.reason());
            case NetEvent.Disconnected d -> fail(d.reason());
        }
    }

    private void fail(String reason) {
        lastError = reason;
        setPhase(Phase.DISCONNECTED);
    }

    private void applyLobby(LobbyCodec.LobbyState s) {
        ready.clear();
        if (s.phase() != LobbyCodec.PHASE_IN_SESSION) players.clear();
        for (LobbyCodec.LobbySeat seat : s.seats()) {
            players.put(seat.player().id(), seat.player());
            ready.put(seat.player().id(), seat.ready());
        }
        lobbyCountdownTicks = s.countdownTicks();
        if (s.phase() == LobbyCodec.PHASE_LOBBY) setPhase(Phase.LOBBY);
        else if (s.phase() == LobbyCodec.PHASE_COUNTDOWN) setPhase(Phase.COUNTDOWN);
    }

    private void applySession(int type, ByteBuffer b) {
        switch (type) {
            case MsgType.SESSION_START -> {
                SessionCodec.SessionStart s = SessionCodec.decodeSessionStart(b);
                rounds = s.rounds();
                playlist = s.gameIds();
                players.clear();
                for (PlayerInfo p : s.players()) {
                    players.put(p.id(), p);
                    scores.putIfAbsent(p.id(), 0);
                }
            }
            case MsgType.BOARD_STATE -> {
                SessionCodec.BoardState s = SessionCodec.decodeBoardState(b);
                round = s.round();
                rounds = s.rounds();
                nextGame = gameOrNull(s.nextGameId());
                for (SessionCodec.BoardEntry en : s.entries()) {
                    scores.put(en.id(), en.score());
                    lastDelta.put(en.id(), en.lastDelta());
                }
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.BOARD);
            }
            case MsgType.MINIGAME_INTRO -> {
                SessionCodec.MinigameIntro s = SessionCodec.decodeMinigameIntro(b);
                currentGame = gameOrNull(s.gameId());
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.INTRO);
            }
            case MsgType.MINIGAME_START -> {
                SessionCodec.MinigameStart s = SessionCodec.decodeMinigameStart(b);
                currentGame = gameOrNull(s.gameId());
                seatPlayerIds = s.seatPlayerIds().stream().mapToInt(Integer::intValue).toArray();
                phaseDurationTicks = s.countdownTicks();
                setPhase(Phase.GAME);
            }
            case MsgType.MINIGAME_END -> {
                SessionCodec.MinigameEnd s = SessionCodec.decodeMinigameEnd(b);
                lastResults = s.entries();
                for (SessionCodec.EndEntry en : s.entries()) {
                    scores.put(en.id(), en.total());
                    lastDelta.put(en.id(), en.points());
                }
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.RESULTS);
            }
            case MsgType.SESSION_END -> {
                SessionCodec.SessionEnd s = SessionCodec.decodeSessionEnd(b);
                finalStandings = s.entries();
                for (SessionCodec.FinalEntry en : s.entries()) scores.put(en.id(), en.total());
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.FINAL);
            }
            case MsgType.PLAYER_STATUS -> {
                SessionCodec.PlayerStatus s = SessionCodec.decodePlayerStatus(b);
                PlayerInfo p = players.get(s.id());
                if (p != null) {
                    players.put(p.id(), new PlayerInfo(p.id(), p.name(), p.avatarIdx(), p.colorIdx(), p.bot(), s.connected()));
                }
            }
            default -> { }
        }
    }

    private void setPhase(Phase p) {
        if (p == Phase.LOBBY && phase != Phase.LOBBY && phase != Phase.COUNTDOWN) scores.clear();
        phase = p;
        phaseSerial++;
    }

    private static MinigameId gameOrNull(int code) {
        try {
            return MinigameId.fromCode(code);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public PlayerInfo me() { return players.get(myId); }

    public boolean isInSession() {
        return switch (phase) {
            case BOARD, INTRO, GAME, RESULTS, FINAL -> true;
            default -> false;
        };
    }

    /** Players sorted by seat. */
    public List<PlayerInfo> playerList() { return new ArrayList<>(players.values()); }
}
