package evogen.netclient;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import evogen.common.game.LobbyCodec;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;

public final class ClientModel {
    public enum Phase { CONNECTING, LOBBY, COUNTDOWN, STANDINGS, ON_TRACK, CLASSIFICATION, FINAL, DISCONNECTED }

    public Phase phase = Phase.CONNECTING;
    public int myId = -1;
    public long token;
    public final Map<Integer, PlayerInfo> players = new TreeMap<>();
    public final Map<Integer, Boolean> ready = new TreeMap<>();
    public final Map<Integer, Integer> scores = new TreeMap<>();
    public final Map<Integer, Integer> lastDelta = new TreeMap<>();
    public List<Integer> calendar = List.of();
    public int round;
    public int rounds;
    public WeekendPart part;
    public int trackId = -1;
    public int nextTrackId = -1;
    public int laps;
    /** Weather of the part on track: 0 dry, 1 wet. */
    public int weather;
    /** SessionCodec.NIGHT / DAY / DUSK for the part on track (visual only). */
    public int timeOfDay;
    public int phaseDurationTicks;
    public int partDurationTicks;
    public int lobbyCountdownTicks;
    /** Spectators connected to the server (LOBBY_STATE). */
    public int spectators;
    /** The race length the host chose (LobbyCodec.LENGTH_*). */
    public int raceLength;
    /** The damage rule as the host set it. */
    public boolean damage;
    public int[] grid = new int[0];
    public SessionCodec.PartEnd lastResults;
    public List<SessionCodec.FinalEntry> finalStandings = List.of();
    public String lastError;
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
        spectators = s.spectators();
        raceLength = s.length();
        damage = s.damage();
        if (s.phase() == LobbyCodec.PHASE_LOBBY) setPhase(Phase.LOBBY);
        else if (s.phase() == LobbyCodec.PHASE_COUNTDOWN) setPhase(Phase.COUNTDOWN);
    }

    private void applySession(int type, ByteBuffer b) {
        switch (type) {
            case MsgType.SESSION_START -> {
                SessionCodec.SessionStart s = SessionCodec.decodeSessionStart(b);
                rounds = s.rounds();
                calendar = s.trackIds();
                players.clear();
                for (PlayerInfo p : s.players()) {
                    players.put(p.id(), p);
                    scores.putIfAbsent(p.id(), 0);
                }
            }
            case MsgType.STANDINGS -> {
                SessionCodec.Standings s = SessionCodec.decodeStandings(b);
                round = s.round();
                rounds = s.rounds();
                nextTrackId = s.nextTrackId();
                for (SessionCodec.StandingsEntry en : s.entries()) {
                    scores.put(en.id(), en.points());
                    lastDelta.put(en.id(), en.lastDelta());
                }
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.STANDINGS);
            }
            case MsgType.PART_START -> {
                SessionCodec.PartStart s = SessionCodec.decodePartStart(b);
                part = partOrNull(s.part());
                trackId = s.trackId();
                laps = s.laps();
                weather = s.weather();
                timeOfDay = s.timeOfDay();
                grid = s.grid().stream().mapToInt(Integer::intValue).toArray();
                phaseDurationTicks = s.countdownTicks();
                partDurationTicks = s.durationTicks();
                setPhase(Phase.ON_TRACK);
            }
            case MsgType.PART_END -> {
                SessionCodec.PartEnd s = SessionCodec.decodePartEnd(b);
                lastResults = s;
                part = partOrNull(s.part());
                trackId = s.trackId();
                for (SessionCodec.ResultEntry en : s.entries()) {
                    scores.put(en.id(), en.total());
                    if (s.part() == WeekendPart.RACE.code) lastDelta.put(en.id(), en.points());
                }
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.CLASSIFICATION);
            }
            case MsgType.SESSION_END -> {
                SessionCodec.SessionEnd s = SessionCodec.decodeSessionEnd(b);
                finalStandings = s.entries();
                for (SessionCodec.FinalEntry en : s.entries()) scores.put(en.id(), en.total());
                phaseDurationTicks = s.durationTicks();
                setPhase(Phase.FINAL);
            }
            case MsgType.TRACK_DATA -> {
                try {
                    evogen.common.game.race.TrackFile.receive(b);
                } catch (IllegalArgumentException e) {
                    evogen.common.util.Log.warn("bad TRACK_DATA: %s", e.getMessage());
                }
            }
            case MsgType.PLAYER_STATUS -> {
                SessionCodec.PlayerStatus s = SessionCodec.decodePlayerStatus(b);
                PlayerInfo p = players.get(s.id());
                if (p != null) {
                    players.put(p.id(), p.withConnected(s.connected()));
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

    private static WeekendPart partOrNull(int code) {
        try {
            return WeekendPart.fromCode(code);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public PlayerInfo me() { return players.get(myId); }

    public boolean isSpectator() { return evogen.common.game.GameConstants.isSpectatorId(myId); }

    public boolean isInSession() {
        return switch (phase) {
            case STANDINGS, ON_TRACK, CLASSIFICATION, FINAL -> true;
            default -> false;
        };
    }

    public List<PlayerInfo> playerList() { return new ArrayList<>(players.values()); }
}
