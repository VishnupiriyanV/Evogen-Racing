package evogen.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import evogen.common.game.GameConstants;
import evogen.common.game.WeekendPart;
import evogen.common.game.SessionCodec;
import evogen.common.game.PlayerInfo;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarCollisions;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Paddock;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Forecast;
import evogen.common.game.race.RaceStart;
import evogen.common.game.race.SafetyCar;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.Slipstream;
import evogen.common.game.race.Track;
import evogen.common.game.race.TrackFile;
import evogen.common.game.race.Tracks;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.common.net.Seq;

public final class RaceGame {
    public static final int FINISHING_TICKS = 600;
    public static final int DONE_TICKS = 60;
    public static final int MAX_DURATION_TICKS = 30 * 60 * 5;
    public static final int QUALI_LAPS = 255;
    public static final int HISTORY = 64;
    public static final int DELTA_WINDOW = 32;
    public static final int INPUT_CAPACITY = 32;
    /** Ranks every eliminated car behind every running one (progress keys stay below 2^41). */
    private static final long ELIMINATED_KEY = 1L << 44;
    private static final int NO_INPUT = 0xFFFF;

    private enum Mode { NAIVE, QUANT, DELTA }

    private static final class InputBuffer {
        final int[] seq = new int[INPUT_CAPACITY];
        final int[] buttons = new int[INPUT_CAPACITY];
        int count;

        boolean contains(int s) {
            for (int i = 0; i < count; i++) if (seq[i] == s) return true;
            return false;
        }

        void add(int s, int b) {
            if (count == INPUT_CAPACITY) removeAt(oldestIndex());
            seq[count] = s;
            buttons[count] = b;
            count++;
        }

        int indexOf(int s) {
            for (int i = 0; i < count; i++) if (seq[i] == s) return i;
            return -1;
        }

        int oldestIndex() {
            int best = 0;
            for (int i = 1; i < count; i++) if (Seq.isMoreRecent(seq[best], seq[i])) best = i;
            return best;
        }

        void removeAt(int i) {
            count--;
            seq[i] = seq[count];
            buttons[i] = buttons[count];
        }
    }

    private final WeekendPart part;
    private final int trackId;
    private GameContext ctx;
    private Track track;
    private Mode mode = Mode.DELTA;
    private List<PlayerInfo> seats = List.of();
    private final CarState[] cars = new CarState[GameConstants.MAX_PLAYERS];
    private final InputBuffer[] inputs = new InputBuffer[GameConstants.MAX_PLAYERS];
    private final int[] lastProcessed = new int[GameConstants.MAX_PLAYERS];
    private final int[] lastButtons = new int[GameConstants.MAX_PLAYERS];
    private final int[] finishTick = new int[GameConstants.MAX_PLAYERS];
    /** Per viewer (seats and spectator ids up to 255): the last snapshot tick it acked, -1 = none. */
    private final int[] baselineTick = new int[VIEWER_IDS];
    private static final int VIEWER_IDS = 256;
    private final boolean[] seated = new boolean[GameConstants.MAX_PLAYERS];
    private final RemoteCar[][] history = new RemoteCar[HISTORY][GameConstants.MAX_PLAYERS];
    private final int[] historyTick = new int[HISTORY];
    private final int[] inSeq = new int[RaceCodec.MAX_INPUTS], inButtons = new int[RaceCodec.MAX_INPUTS];
    private final ByteBuffer scratch = ByteBuffer.allocate(16);
    private final CarState[] colliding = new CarState[GameConstants.MAX_PLAYERS];
    private final int[] lapStartTick = new int[GameConstants.MAX_PLAYERS];
    private final int[] bestLap = new int[GameConstants.MAX_PLAYERS];
    private final int[] lapsDone = new int[GameConstants.MAX_PLAYERS];
    private final int[] tow = new int[GameConstants.MAX_PLAYERS];
    /** Car-ticks spent in a slipstream this part. */
    public long towTicks;
    private int durationTicks;
    /** Non-null in elimination mode (races and sprints). */
    private Elimination elimination;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int phaseTick;
    private int countdownTicks;
    private int tick;

    public long skipped, starved;
    /** Per player, logged every {@link #STATS_LOG_TICKS} and when the part ends. */
    private final long[] skippedBy = new long[GameConstants.MAX_PLAYERS], starvedBy = new long[GameConstants.MAX_PLAYERS];
    public static final int STATS_LOG_TICKS = 10 * GameConstants.TICK_HZ;
    private int statsTicks;

    // Interest management
    private final SnapshotPriority priority = new SnapshotPriority(GameConstants.MAX_PLAYERS, GameConstants.MAX_PLAYERS);
    private boolean priorityOn;
    private int snapshotBudget;
    /** Which cars each viewer's snapshot for tick t carried, so a later delta only uses a baseline the viewer has. */
    private final int[][] sentMask = new int[GameConstants.MAX_PLAYERS][HISTORY];
    private final int[][] sentTick = new int[GameConstants.MAX_PLAYERS][HISTORY];
    private final RemoteCar[] baseView = new RemoteCar[GameConstants.MAX_PLAYERS];
    private final double[] lapPos = new double[GameConstants.MAX_PLAYERS];
    private final double[] raceProgress = new double[GameConstants.MAX_PLAYERS];
    private int progressTick = Integer.MIN_VALUE;
    private final int[] pWeight = new int[GameConstants.MAX_PLAYERS];
    private final int[] pDist = new int[GameConstants.MAX_PLAYERS];
    private final int[] pCost = new int[GameConstants.MAX_PLAYERS];

    // Replay: the value each car was stepped with, per tick.
    private ReplayFile.Recorder recorder;
    private final int[] recordRow = new int[GameConstants.MAX_PLAYERS];
    private int startTick;
    private final int[] bestLapEnd = new int[GameConstants.MAX_PLAYERS];

    public RaceGame(WeekendPart part, int trackId) {
        this.part = part;
        this.trackId = trackId;
        java.util.Arrays.fill(drsZone, -1);
        java.util.Arrays.fill(baselineTick, -1);
    }

    public WeekendPart part() { return part; }
    public int trackId() { return trackId; }
    public int laps() { return track.laps; }
    /** Track.DRY or Track.WET for this part. */
    public int weather() { return track.weather; }

    private boolean qualifying() { return part == WeekendPart.QUALIFYING; }

    /** grid: players in starting order (index = grid slot). durationTicks: qualifying length, ignored for a race. */
    public void onStart(GameContext ctx, List<PlayerInfo> grid, int countdownTicks, int durationTicks) {
        this.ctx = ctx;
        this.seats = grid;
        this.countdownTicks = countdownTicks;
        this.durationTicks = durationTicks;
        Track base = Tracks.byId(trackId);
        int laps = qualifying() ? QUALI_LAPS : ctx.config().lapsFor(base);
        if (part == WeekendPart.SPRINT) laps = Math.max(1, laps / 2);
        track = laps == base.laps ? base : base.withLaps(laps);
        track = track.withWeather(ctx.config().weatherFor(trackId));
        if (qualifying()) track = track.withPaddock();   // qualifying starts from the garages
        else if (ctx.config().damage()) track = track.withDamage(true);   // a clean lap is the point of qualifying: races and sprints only
        if (!qualifying() && ctx.config().tyres()) track = track.withTyres(true);   // wear and a race pit lane
        // weather that changes in the race: worked out from the seed, so a replay finds the same change
        forecast = !qualifying() && ctx.config().changingWeather()
                ? Forecast.of(ctx.config().seed(), trackId, track.laps, countdownTicks, track) : Forecast.NONE;
        ctx.log(part.displayName + " at " + track.name + ", " + (qualifying() ? durationTicks / GameConstants.TICK_HZ + " s" : track.laps + " laps"));
        mode = switch (ctx.config().snapshotMode()) {
            case "naive" -> Mode.NAIVE;
            case "quant" -> Mode.QUANT;
            default -> Mode.DELTA;
        };
        priorityOn = ctx.config().priority();
        snapshotBudget = ctx.config().snapshotBudget();
        for (int[] row : sentTick) java.util.Arrays.fill(row, -1);
        tick = ctx.tick();
        phaseTick = tick;
        for (int i = 0; i < HISTORY; i++) {
            historyTick[i] = -1;
            for (int p = 0; p < GameConstants.MAX_PLAYERS; p++) history[i][p] = new RemoteCar();
        }
        for (int s = 0; s < seats.size(); s++) {
            int id = seats.get(s).id();
            seated[id] = true;
            cars[id] = new CarState();
            cars[id].reset(track, s);
            inputs[id] = new InputBuffer();
            lastProcessed[id] = NO_INPUT;
            finishTick[id] = -1;
            baselineTick[id] = -1;
            bestLap[id] = SessionCodec.NO_LAP;
            connected[id] = seats.get(s).connected();
        }
        if (!qualifying() && ctx.config().elimination()) elimination = new Elimination();
        storeHistory(tick);
        startTick = tick;
        startTrack = track;
        afterTrack = track.withWeather(forecast.weatherAfter());
        int[] gridIds = new int[seats.size()];
        for (int s = 0; s < gridIds.length; s++) gridIds[s] = seats.get(s).id();
        recorder = new ReplayFile.Recorder(gridIds);
        sendTrack(-1);
    }

    private boolean isOut(int id) {
        return elimination != null && elimination.isOut(id);
    }

    private void sendTrack(int playerId) {
        if (Tracks.isCustom(trackId)) {
            // a custom circuit's data first, so the client can build it before the event names it
            byte[] data = TrackFile.message(trackId);
            if (playerId < 0) ctx.broadcast(Connection.CH_SESSION, MsgType.TRACK_DATA, data, data.length);
            else ctx.sendTo(playerId, Connection.CH_SESSION, MsgType.TRACK_DATA, data, data.length);
        }
        scratch.clear();
        scratch.put((byte) part.code);
        if (forecast.changes()) {
            RaceCodec.writeTrack(scratch, trackId, track.laps, RaceCodec.trackFlags(startTrack), changeTick(), forecast.weatherAfter());
        } else {
            RaceCodec.writeTrack(scratch, trackId, track.laps, RaceCodec.trackFlags(track));
        }
        if (playerId < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(playerId, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    public void onMessage(int playerId, int type, ByteBuffer body) {
        if (type == MsgType.VOTE_SKIP && playerId < seated.length && seated[playerId]) {
            try {
                onVoteSkip(playerId, RaceCodec.readVoteSkip(body));
            } catch (BufferUnderflowException e) {
                ctx.log("short vote from " + playerId);
            }
            return;
        }
        if (type != MsgType.INPUT_CMD || playerId >= seated.length || !seated[playerId]) {
            ctx.log("unexpected " + MsgType.name(type) + " from " + playerId);
            return;
        }
        try {
            int n = RaceCodec.readInput(body, inSeq, inButtons);
            InputBuffer buf = inputs[playerId];
            for (int i = 0; i < n; i++) {
                int s = inSeq[i];
                boolean fresh = lastProcessed[playerId] == NO_INPUT || Seq.isMoreRecent(s, lastProcessed[playerId]);
                if (fresh && !buf.contains(s)) buf.add(s, Buttons.sanitize(inButtons[i]));
            }
        } catch (BufferUnderflowException e) {
            ctx.log("short input from " + playerId);
        }
    }

    private int consume(int id) {
        InputBuffer buf = inputs[id];
        int want = Seq.next(lastProcessed[id]);
        int i = buf.indexOf(want);
        int b;
        if (i >= 0) {
            b = buf.buttons[i];
            buf.removeAt(i);
            lastProcessed[id] = want;
        } else if (buf.count > 0) {
            int o = buf.oldestIndex();
            b = buf.buttons[o];
            lastProcessed[id] = buf.seq[o];
            buf.removeAt(o);
            skipped++;
            skippedBy[id]++;
        } else {
            b = lastButtons[id];
            // during the countdown inputs are zeros and the first ones are still in flight: not a starved driver
            if (phase != RaceSnapshot.PHASE_COUNTDOWN) {
                starved++;
                starvedBy[id]++;
            }
        }
        if (!ctx.isConnected(id)) b = 0;
        lastButtons[id] = b;
        return b;
    }

    private final boolean[] drsEligible = new boolean[GameConstants.MAX_PLAYERS];
    private final int[] drsZone = new int[GameConstants.MAX_PLAYERS];
    private double[] segStart;
    private double lapLength;
    private static final double DRS_GAP_SECONDS = 1.0;
    private static final double PX_PER_SECOND = (CarSim.MAX_SPEED / 65536.0) * GameConstants.TICK_HZ;

    private boolean drsAllowed(int id) {
        return drsEligible[id] && drsZone[id] >= 0;
    }

    private void updateDrs() {
        for (PlayerInfo p : seats) {
            int id = p.id();
            CarState c = cars[id];
            int zone = track.drsZoneAt(c.x >> 16, c.y >> 16);
            if (zone < 0) drsEligible[id] = false;
            else if (zone != drsZone[id]) drsEligible[id] = qualifying() || (c.lap >= 1 && gapToCarAhead(id) <= DRS_GAP_SECONDS);
            drsZone[id] = zone;
        }
    }

    private double gapToCarAhead(int id) {
        double mine = progress(cars[id]), best = Double.MAX_VALUE;
        for (PlayerInfo p : seats) {
            if (p.id() == id || cars[p.id()].finished || isOut(p.id())) continue;
            double d = progress(cars[p.id()]) - mine;
            if (d > 0 && d < best) best = d;
        }
        return best / PX_PER_SECOND;
    }

    private double progress(CarState c) {
        if (segStart == null) {
            int n = track.xs.length;
            segStart = new double[n + 1];
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                segStart[i + 1] = segStart[i] + Math.hypot(track.xs[j] - track.xs[i], track.ys[j] - track.ys[i]);
            }
            lapLength = segStart[n];
        }
        int px = c.x >> 16, py = c.y >> 16;
        int seg = track.nearestSegment(px, py), j = (seg + 1) % track.xs.length;
        double sx = track.xs[j] - track.xs[seg], sy = track.ys[j] - track.ys[seg];
        double len = Math.hypot(sx, sy);
        double along = len == 0 ? 0 : Math.max(0, Math.min(len, ((px - track.xs[seg]) * sx + (py - track.ys[seg]) * sy) / len));
        return c.lap * lapLength + segStart[seg] + along;
    }

    /** The absolute tick the weather changes at: the step count from the part's first tick, startTick + 1. */
    private int changeTick() { return startTick + 1 + forecast.changeStep(); }

    private Forecast forecast = Forecast.NONE;
    private Track startTrack, afterTrack;

    public void tick(int t) {
        tick = t;
        if (forecast.changes()) {
            Track now = t >= changeTick() ? afterTrack : startTrack;   // the clients switch on this tick too
            if (now != track) {
                track = now;
                ctx.log("weather changes: " + (track.wet() ? "rain" : "dry") + " at tick " + t);
            }
        }
        updateDrs();
        boolean frozen = phase == RaceSnapshot.PHASE_COUNTDOWN;
        updateTow();
        int slot = 0;
        for (PlayerInfo p : seats) hurtBefore[p.id()] = cars[p.id()].damage + cars[p.id()].frontWing;
        for (PlayerInfo p : seats) {
            int id = p.id();
            int b = consume(id);
            if (inGarage(slot, t)) b = 0;   // still waiting for its turn to leave the garage
            if (vscFrom >= 0 && t >= vscFrom && t < vscTo) b = SafetyCar.limit(b, cars[id]);   // recorded as limited
            int lapBefore = cars[id].lap;
            boolean drs = drsAllowed(id);
            recordRow[slot++] = b | (drs ? ReplayFile.DRS_ALLOWED : 0);
            if (!qualifying()) judgeStart(id, b, t);
            if (isOut(id)) continue;
            boolean wasStopped = cars[id].pitStop > 0;
            CarSim.step(cars[id], b, frozen, track, drs, tow[id]);
            if (!wasStopped && cars[id].pitStop > 0) ctx.log("player " + id + " pit stop at tick " + t + " (lap " + cars[id].lap + ")");
            if (cars[id].lap > lapBefore) completedLap(id, t);
            if (cars[id].finished && finishTick[id] < 0) {
                finishTick[id] = t;
                ctx.log("player " + id + " finished at tick " + t);
            }
        }
        recorder.tick(recordRow);
        if (phase != RaceSnapshot.PHASE_DONE) {
            for (PlayerInfo p : seats) bufferedSum[p.id()] += inputs[p.id()].count;
            if (++statsTicks % STATS_LOG_TICKS == 0) logInputStats();
        }
        if (!frozen) collide();
        if (track.damage && phase == RaceSnapshot.PHASE_RUNNING) judgeIncidents(t);
        switch (phase) {
            case RaceSnapshot.PHASE_COUNTDOWN -> { if (t - phaseTick >= countdownTicks) startRunning(); }
            case RaceSnapshot.PHASE_RUNNING -> {
                if (qualifying() ? t - phaseTick >= durationTicks : anyFinished()) {
                    setPhase(qualifying() ? RaceSnapshot.PHASE_DONE : RaceSnapshot.PHASE_FINISHING);
                }
            }
            case RaceSnapshot.PHASE_FINISHING -> {
                if (allFinished() || t - phaseTick >= FINISHING_TICKS) setPhase(RaceSnapshot.PHASE_DONE);
            }
            default -> { }
        }
        storeHistory(t);
    }

    /**
     * Race start (E-GAME-12): the throttle in the last {@link #JUMP_WINDOW_TICKS} before lights out is a jump start and
     * costs {@link #JUMP_PENALTY_TICKS} on the finish; after lights out the first throttle is the driver's reaction,
     * told to everyone in an EVENT 7 START (a driver who has not pressed it after REACTION_CAP_TICKS is reported at
     * the cap). Decided by the server from the inputs it processed.
     */
    public static final int JUMP_PENALTY_TICKS = RaceStart.JUMP_PENALTY_TICKS;
    /** A reaction slower than this is not reported (the driver was not trying). */
    private static final int REACTION_CAP_TICKS = 2 * GameConstants.TICK_HZ;
    private final boolean[] jumped = new boolean[GameConstants.MAX_PLAYERS], reacted = new boolean[GameConstants.MAX_PLAYERS];

    private void judgeStart(int id, int b, int t) {
        if (reacted[id]) return;
        boolean throttle = Buttons.throttle(b) > 0;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN) {
            if (RaceStart.jumps(b, countdownTicks - (t - phaseTick))) jumped[id] = true;
            return;
        }
        if (phase != RaceSnapshot.PHASE_RUNNING) return;
        int since = t - phaseTick;
        if (!throttle && !jumped[id] && since <= REACTION_CAP_TICKS) return;
        reacted[id] = true;
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeStart(scratch, id, jumped[id] ? RaceCodec.START_JUMPED : Math.min(since, REACTION_CAP_TICKS),
                jumped[id] ? JUMP_PENALTY_TICKS : 0);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        if (jumped[id]) ctx.log("player " + id + " jumped the start: +" + JUMP_PENALTY_TICKS / GameConstants.TICK_HZ + " s");
    }

    /**
     * Marshals (E-GAME-14, the damage rule): a hit that costs a car {@link #YELLOW_HURT} or more (body plus front wing)
     * shows a yellow flag there for {@link #YELLOW_TICKS}; {@link #VSC_HURT} or more, or a car left at
     * {@link #VSC_WRECKED} % or worse, brings out the virtual safety car for {@link #VSC_TICKS} after a
     * {@link #VSC_WARNING} warning. Flags are broadcast as EVENT 8 FLAG; the safety car is applied to the inputs above.
     */
    static final int YELLOW_HURT = 15, VSC_HURT = 35, VSC_WRECKED = 80;
    static final int YELLOW_TICKS = 10 * GameConstants.TICK_HZ, VSC_TICKS = 20 * GameConstants.TICK_HZ, VSC_WARNING = 45;
    private final int[] hurtBefore = new int[GameConstants.MAX_PLAYERS];
    private int vscFrom = -1, vscTo = -1;

    private void judgeIncidents(int t) {
        for (PlayerInfo p : seats) {
            int id = p.id();
            CarState c = cars[id];
            int hurt = c.damage + c.frontWing - hurtBefore[id];
            if (hurt < YELLOW_HURT) continue;
            boolean vsc = (hurt >= VSC_HURT || c.damage >= VSC_WRECKED) && t >= vscTo;
            if (vsc) {
                vscFrom = t + VSC_WARNING;
                vscTo = vscFrom + VSC_TICKS;
                flag(RaceCodec.FLAG_VSC, vscFrom, vscTo, c);
                ctx.log("virtual safety car " + vscFrom + ".." + vscTo + " after player " + id + "'s crash");
            } else {
                flag(RaceCodec.FLAG_YELLOW, t, t + YELLOW_TICKS, c);
            }
        }
    }

    private int vscX, vscY;

    private void flag(int kind, int from, int to, CarState at) {
        if (kind == RaceCodec.FLAG_VSC) {
            vscX = at.x >> 16;
            vscY = at.y >> 16;
        }
        flagTo(-1, kind, from, to, at.x >> 16, at.y >> 16);
    }

    /** One flag event, to everyone (playerId -1) or to one driver. */
    private void flagTo(int playerId, int kind, int from, int to, int x, int y) {
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeFlag(scratch, kind, from, to, x, y);
        if (playerId < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(playerId, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    /** Ticks added to a car's finish for a jump start. */
    public int startPenalty(int id) { return jumped[id] ? JUMP_PENALTY_TICKS : 0; }

    /** Every car's tow is decided from the positions at the start of the tick, before anyone moves. */
    private void updateTow() {
        for (PlayerInfo p : seats) {
            int id = p.id();
            tow[id] = Slipstream.towFactor(cars[id], cars);
            if (tow[id] != Slipstream.NONE) towTicks++;
        }
    }

    /** The tow factor this car drove with on the last tick (for tests and logs). */
    int towOf(int id) { return tow[id]; }

    /** Qualifying from the paddock: a car may leave its garage only at its release tick (Paddock.releaseTick). */
    private boolean inGarage(int slot, int t) {
        if (!qualifying() || !track.hasPaddock()) return false;
        return phase == RaceSnapshot.PHASE_COUNTDOWN || phase == RaceSnapshot.PHASE_RUNNING && t - phaseTick < Paddock.releaseTick(slot);
    }

    // Qualifying skip vote: when every connected human driver has voted, the session ends now.
    private final boolean[] skipVote = new boolean[GameConstants.MAX_PLAYERS];
    private final boolean[] connected = new boolean[GameConstants.MAX_PLAYERS];

    private void onVoteSkip(int playerId, boolean skip) {
        PlayerInfo p = seat(playerId);
        if (!qualifying() || p == null || p.bot() || phase != RaceSnapshot.PHASE_RUNNING) return;
        if (skipVote[playerId] == skip) return;
        skipVote[playerId] = skip;
        ctx.log("player " + playerId + (skip ? " votes" : " takes back the vote") + " to end qualifying");
        countSkipVotes(-1);
    }

    /** Broadcasts (to = -1) or sends the tally, and ends qualifying when every connected human has voted. */
    private void countSkipVotes(int to) {
        if (!qualifying()) return;
        int votes = 0, needed = 0;
        for (PlayerInfo p : seats) {
            if (p.bot() || !connected[p.id()]) continue;
            needed++;
            if (skipVote[p.id()]) votes++;
        }
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeSkipVotes(scratch, votes, needed);
        if (to < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(to, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        if (needed > 0 && votes == needed && phase == RaceSnapshot.PHASE_RUNNING) {
            ctx.log("every driver voted: qualifying ends now");
            setPhase(RaceSnapshot.PHASE_DONE);
        }
    }

    private PlayerInfo seat(int id) {
        for (PlayerInfo p : seats) if (p.id() == id) return p;
        return null;
    }

    private void startRunning() {
        setPhase(RaceSnapshot.PHASE_RUNNING);
        for (PlayerInfo p : seats) lapStartTick[p.id()] = tick;
    }

    private void completedLap(int id, int t) {
        int lapTicks = Math.min(SessionCodec.NO_LAP - 1, t - lapStartTick[id]);
        lapStartTick[id] = t;
        lapsDone[id]++;
        if (lapTicks < bestLap[id]) {
            bestLap[id] = lapTicks;
            bestLapEnd[id] = t;
        }
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeLap(scratch, id, Math.min(255, lapsDone[id]), lapTicks, bestLap[id]);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        if (elimination != null && elimination.leaderCompleted(lapsDone[id])) eliminateLastCar(lapsDone[id]);
    }

    /** The slowest car still running (not finished, not out) is out, if at least two cars are still in. */
    private void eliminateLastCar(int leaderLap) {
        int in = 0, last = -1;
        long worst = Long.MIN_VALUE;
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (isOut(id)) continue;
            in++;
            if (cars[id].finished) continue;
            long key = rankKey(id);
            if (key > worst || (key == worst && id > last)) {
                worst = key;
                last = id;
            }
        }
        if (in < 2 || last < 0) return;
        elimination.eliminate(last);
        cars[last].speed = 0;
        cars[last].drsOpen = false;
        ctx.log("player " + last + " eliminated after lap " + leaderLap);
        sendEliminated(-1, last, leaderLap);
    }

    private void sendEliminated(int to, int id, int leaderLap) {
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeEliminated(scratch, id, Math.min(255, leaderLap), seats.size() - elimination.index(id));
        if (to < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(to, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    /** Fastest completed lap in ticks, or {@link SessionCodec#NO_LAP}. */
    public int bestLapTicks(int id) { return bestLap[id]; }

    private void collide() {
        for (int id = 0; id < colliding.length; id++) {
            colliding[id] = seated[id] && !cars[id].finished && !isOut(id) ? cars[id] : null;
        }
        CarCollisions.resolve(colliding, track);
    }

    private void setPhase(int p) {
        phase = p;
        phaseTick = tick;
        if (p == RaceSnapshot.PHASE_DONE) {
            ctx.log(part.displayName + " done: " + towTicks + " car-ticks in a slipstream");
            logInputStats();
        }
    }

    /** Inputs left waiting after each tick, summed per player (average = input latency the buffer adds). */
    private final long[] bufferedSum = new long[GameConstants.MAX_PLAYERS];

    /** Cumulative for this part: "input stats 40.0 s: id=skipped/starved/avgBuffer ...", parsed by experiment scripts. */
    private void logInputStats() {
        StringBuilder sb = new StringBuilder("input stats ");
        sb.append(statsTicks / GameConstants.TICK_HZ).append('.').append(statsTicks % GameConstants.TICK_HZ * 10 / GameConstants.TICK_HZ)
                .append(" s:");
        for (PlayerInfo p : seats) {
            int id = p.id();
            long avg10 = statsTicks == 0 ? 0 : bufferedSum[id] * 10 / statsTicks;
            sb.append(' ').append(id).append('=').append(skippedBy[id]).append('/').append(starvedBy[id])
                    .append('/').append(avg10 / 10).append('.').append(avg10 % 10);
        }
        ctx.log(sb.toString());
    }

    long skippedBy(int id) { return skippedBy[id]; }
    long starvedBy(int id) { return starvedBy[id]; }

    private boolean anyFinished() {
        for (PlayerInfo p : seats) if (finishTick[p.id()] >= 0) return true;
        return false;
    }

    private boolean allFinished() {
        for (PlayerInfo p : seats) if (finishTick[p.id()] < 0 && !isOut(p.id())) return false;
        return true;
    }

    private void storeHistory(int t) {
        RemoteCar[] row = history[t & (HISTORY - 1)];
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            if (seated[id] && !isOut(id)) row[id].set(cars[id]);
            else row[id].present = false;
        }
        historyTick[t & (HISTORY - 1)] = t;
    }

    public void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {
        if (viewerId < 0 || viewerId >= VIEWER_IDS) throw new IllegalArgumentException("viewer " + viewerId);
        if (viewerId >= GameConstants.MAX_PLAYERS) {
            writeSpectatorSnapshot(viewerId, serverTick, out);
            return;
        }
        int base = baselineTick[viewerId];
        boolean useDelta = mode == Mode.DELTA && base >= 0 && serverTick - base <= DELTA_WINDOW
                && historyTick[base & (HISTORY - 1)] == base;
        RemoteCar[] cur = history[serverTick & (HISTORY - 1)];
        if (historyTick[serverTick & (HISTORY - 1)] != serverTick) storeHistory(serverTick);
        int format = mode == Mode.NAIVE ? RaceCodec.FORMAT_NAIVE : RaceCodec.FORMAT_QUANT;
        RemoteCar[] baseRow = null;
        if (useDelta) {
            RemoteCar[] h = history[base & (HISTORY - 1)];
            int had = sentTick[viewerId][base & (HISTORY - 1)] == base ? sentMask[viewerId][base & (HISTORY - 1)] : 0;
            for (int id = 0; id < baseView.length; id++) baseView[id] = (had & (1 << id)) != 0 ? h[id] : null;
            baseRow = baseView;
        }
        int send = priorityOn ? chooseRemotes(viewerId, cur, baseRow, format) : RaceCodec.ALL_CARS;
        sentMask[viewerId][serverTick & (HISTORY - 1)] = send;
        sentTick[viewerId][serverTick & (HISTORY - 1)] = serverTick;
        RaceCodec.writeSnapshot(out, base, phase, ticksLeft(), lastProcessed[viewerId], format,
                cars[viewerId] != null ? cars[viewerId] : new CarState(), viewerId, cur,
                baseRow, drsAllowed(viewerId), send, inputs[viewerId].count);
    }

    /** Weights from track distance and running order, sizes after delta encoding, then the accumulator picks. */
    private int chooseRemotes(int viewerId, RemoteCar[] cur, RemoteCar[] baseRow, int format) {
        updateProgress();
        double lap = lapLength;
        int ahead = -1, behind = -1;
        double mine = raceProgress[viewerId];
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id == viewerId) continue;
            double d = raceProgress[id] - mine;
            if (d > 0 && (ahead < 0 || d < raceProgress[ahead] - mine)) ahead = id;
            if (d <= 0 && (behind < 0 || d > raceProgress[behind] - mine)) behind = id;
        }
        java.util.Arrays.fill(pWeight, 0);
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id == viewerId || !cur[id].present) continue;
            double fwd = ((lapPos[id] - lapPos[viewerId]) % lap + lap) % lap;
            int dist = (int) Math.min(fwd, lap - fwd);
            pDist[id] = dist;
            pWeight[id] = SnapshotPriority.weight(dist, (int) fwd, id == ahead || id == behind);
            RemoteCar b = baseRow != null ? baseRow[id] : null;
            int mask = b != null && b.present ? cur[id].diff(b) : RemoteCar.ALL;
            pCost[id] = RaceCodec.remoteBytes(mask, format, baseRow != null);
        }
        return priority.choose(viewerId, pWeight, pDist, pCost, snapshotBudget - RaceCodec.SNAPSHOT_FIXED_BYTES);
    }

    private void updateProgress() {
        if (progressTick == tick) return;
        progressTick = tick;
        for (PlayerInfo p : seats) {
            int id = p.id();
            raceProgress[id] = progress(cars[id]);
            lapPos[id] = raceProgress[id] - cars[id].lap * lapLength;
        }
    }

    private final CarState noCar = new CarState();

    /**
     * A spectator's snapshot: the leader's car in the own-car block (the "leader's view") and every
     * car, the leader too, in the remote list (no car is excluded because the viewer drives none).
     */
    private void writeSpectatorSnapshot(int viewerId, int serverTick, ByteBuffer out) {
        int base = baselineTick[viewerId];
        boolean useDelta = mode == Mode.DELTA && base >= 0 && serverTick - base <= DELTA_WINDOW
                && historyTick[base & (HISTORY - 1)] == base;
        if (historyTick[serverTick & (HISTORY - 1)] != serverTick) storeHistory(serverTick);
        RemoteCar[] cur = history[serverTick & (HISTORY - 1)];
        int leader = leaderId();
        int format = mode == Mode.NAIVE ? RaceCodec.FORMAT_NAIVE : RaceCodec.FORMAT_QUANT;
        RaceCodec.writeSnapshot(out, base, phase, ticksLeft(), 0, format, leader >= 0 ? cars[leader] : noCar,
                viewerId, cur, useDelta ? history[base & (HISTORY - 1)] : null, false);
    }

    /** The car classified first right now, or -1 with nobody seated. */
    int leaderId() {
        int best = -1;
        long bestKey = Long.MAX_VALUE;
        for (PlayerInfo p : seats) {
            long k = rankKey(p.id());
            if (k < bestKey) {
                bestKey = k;
                best = p.id();
            }
        }
        return best;
    }

    private int ticksLeft() {
        return switch (phase) {
            case RaceSnapshot.PHASE_COUNTDOWN -> Math.max(0, countdownTicks - (tick - phaseTick));
            case RaceSnapshot.PHASE_RUNNING -> qualifying() ? Math.max(0, durationTicks - (tick - phaseTick)) : 0;
            case RaceSnapshot.PHASE_FINISHING -> Math.max(0, FINISHING_TICKS - (tick - phaseTick));
            default -> 0;
        };
    }

    public void onSnapshotAcked(int viewerId, int ackedTick) {
        if (viewerId < baselineTick.length && ackedTick > baselineTick[viewerId]) baselineTick[viewerId] = ackedTick;
    }

    public void onConnectionChanged(int playerId, boolean connected) {
        if (playerId < baselineTick.length) {
            baselineTick[playerId] = -1;
            priority.reset(playerId);
        }
        if (playerId < this.connected.length) this.connected[playerId] = connected;
        if (connected) {
            sendTrack(playerId);
            if (elimination != null) for (int id : elimination.order()) sendEliminated(playerId, id, 0);
            // a safety car still to come or out: the reconnected predictor needs its window too
            if (vscTo > tick) flagTo(playerId, RaceCodec.FLAG_VSC, vscFrom, vscTo, vscX, vscY);
        }
        if (qualifying() && phase == RaceSnapshot.PHASE_RUNNING) countSkipVotes(-1);   // who is needed has changed
    }

    public boolean isComplete() {
        return phase == RaceSnapshot.PHASE_DONE && tick - phaseTick >= DONE_TICKS;
    }

    public Map<Integer, Integer> placements() {
        List<long[]> keys = new ArrayList<>();
        for (PlayerInfo p : seats) keys.add(new long[] {p.id(), rankKey(p.id())});
        Map<Integer, Integer> out = new TreeMap<>();
        for (long[] k : keys) {
            int better = 0;
            for (long[] o : keys) if (o[1] < k[1]) better++;
            out.put((int) k[0], better + 1);
        }
        return out;
    }

    private long rankKey(int id) {
        if (qualifying()) return bestLap[id] != SessionCodec.NO_LAP ? bestLap[id] : (1L << 50) + progressKey(id);
        if (isOut(id)) return ELIMINATED_KEY - elimination.index(id);
        if (finishTick[id] >= 0) return finishTick[id] + startPenalty(id);
        return progressKey(id);
    }

    private long progressKey(int id) {
        CarState c = cars[id];
        int n = track.checkpointCount();
        int passed = c.lap * n + Math.floorMod(c.nextCp - 1, n);
        long dx = (c.x >> 16) - track.cpX[c.nextCp], dy = (c.y >> 16) - track.cpY[c.nextCp];
        long dist = (long) Math.sqrt(dx * dx + dy * dy);
        return (1L << 40) - (long) passed * 100_000L + dist;
    }

    public int maxDurationTicks() {
        if (qualifying()) return countdownTicks + durationTicks + DONE_TICKS + GameConstants.TICK_HZ;
        // real-scale laps take 1-2 minutes: every lap gets the time it takes at half the top speed, at least the old cap
        Track t = track != null ? track : Tracks.byId(trackId);
        long lapPx = t.lapPx();
        long lapTicks = (lapPx << 16) / (CarSim.MAX_SPEED / 2);
        return (int) Math.max(MAX_DURATION_TICKS, countdownTicks + t.laps * lapTicks + FINISHING_TICKS);
    }

    /** The part so far as a replay, with the current classification (finish ticks relative to the start). */
    public ReplayFile replay() {
        Map<Integer, Integer> places = placements();
        ReplayFile.Result[] results = new ReplayFile.Result[seats.size()];
        for (int s = 0; s < results.length; s++) {
            int id = seats.get(s).id();
            results[s] = new ReplayFile.Result(id, places.get(id), finishTick[id] < 0 ? -1 : finishTick[id] - startTick,
                    bestLap[id], cars[id].hash());
        }
        return recorder.build(trackId, part.code, track.laps, countdownTicks, durationTicks, ctx.config().seed(), results)
                .withFlags((elimination != null ? ReplayFile.FLAG_ELIMINATION : 0) | ReplayFile.rulesOf(startTrack != null ? startTrack : track)
                        | (forecast.changes() ? ReplayFile.FLAG_CHANGING : 0));
    }

    /** Writes replays/<date>-<track>-<part>.evr when the config names a replay folder; returns the file or null. */
    public java.nio.file.Path saveReplay() {
        String dir = ctx.config().replayDir();
        if (dir == null || dir.isEmpty()) return null;
        String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String name = stamp + "-" + track.name.toLowerCase().replace(' ', '-') + "-" + part.name().toLowerCase()
                + ReplayFile.EXTENSION;
        try {
            java.nio.file.Path file = java.nio.file.Path.of(dir).resolve(name);
            java.nio.file.Files.createDirectories(file.getParent());
            byte[] bytes = replay().toBytes();
            java.nio.file.Files.write(file, bytes);
            ctx.log("replay " + file + " (" + bytes.length + " bytes, " + recorder.ticks() + " ticks)");
            return file;
        } catch (java.io.IOException | RuntimeException e) {
            ctx.log("replay not saved: " + e);
            return null;
        }
    }

    /**
     * Time trial: the grid-slot-0 driver from the start to the end of their best lap, as a
     * one-car replay whose result holds the lap's end tick and length. Null without a timed lap.
     */
    public ReplayFile ghostReplay() {
        if (seats.isEmpty()) return null;
        int id = seats.get(0).id();
        if (bestLap[id] == SessionCodec.NO_LAP) return null;
        int end = bestLapEnd[id] - startTick;
        ReplayFile all = recorder.build(trackId, part.code, track.laps, countdownTicks, durationTicks, ctx.config().seed(),
                new ReplayFile.Result[0]).withFlags(ReplayFile.rulesOf(track));   // the paddock start, rain
        return all.slotZeroOnly(end, new ReplayFile.Result(id, 1, end, bestLap[id], 0));
    }

    /** Writes ghosts/<track>.evr when this session's best lap beats the saved one; returns the file or null. */
    public java.nio.file.Path saveGhost() {
        String dir = ctx.config().ghostDir();
        ReplayFile ghost = ghostReplay();
        if (dir == null || dir.isEmpty() || ghost == null) return null;
        java.nio.file.Path file = java.nio.file.Path.of(dir).resolve(evogen.common.game.race.GhostLap.fileName(track.name));
        try {
            if (java.nio.file.Files.exists(file)) {
                ReplayFile old = ReplayFile.read(java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(file)));
                if (old.results.length == 1 && old.results[0].bestLapTicks() <= ghost.results[0].bestLapTicks()) {
                    ctx.log("ghost kept: " + old.results[0].bestLapTicks() + " ticks beats " + ghost.results[0].bestLapTicks());
                    return null;
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            ctx.log("old ghost unreadable, replacing it: " + e);
        }
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.write(file, ghost.toBytes());
            ctx.log("new ghost " + file + ": best lap " + ghost.results[0].bestLapTicks() + " ticks");
            return file;
        } catch (java.io.IOException e) {
            ctx.log("ghost not saved: " + e);
            return null;
        }
    }

    CarState car(int id) { return cars[id]; }
    boolean eliminated(int id) { return isOut(id); }

    // Read-only views for the browser spectator feed; server loop thread only.
    public Track track() { return track; }
    public CarState carView(int id) { return seated[id] ? cars[id] : null; }
    public double progressOf(int id) { return seated[id] ? progress(cars[id]) : 0; }
    public int finishTickOf(int id) { return finishTick[id]; }
    public boolean isQualifying() { return qualifying(); }
    int phase() { return phase; }
    int lastProcessed(int id) { return lastProcessed[id]; }
}
