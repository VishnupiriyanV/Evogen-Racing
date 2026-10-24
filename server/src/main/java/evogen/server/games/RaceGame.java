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
import evogen.common.game.race.CarCollisions;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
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
    private static final int NO_INPUT = 0xFFFF;
    private static final int BUTTON_MASK = 0x1F;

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
    private final int[] baselineTick = new int[GameConstants.MAX_PLAYERS];
    private final boolean[] seated = new boolean[GameConstants.MAX_PLAYERS];
    private final RemoteCar[][] history = new RemoteCar[HISTORY][GameConstants.MAX_PLAYERS];
    private final int[] historyTick = new int[HISTORY];
    private final int[] inSeq = new int[RaceCodec.MAX_INPUTS], inButtons = new int[RaceCodec.MAX_INPUTS];
    private final ByteBuffer scratch = ByteBuffer.allocate(16);
    private final CarState[] colliding = new CarState[GameConstants.MAX_PLAYERS];
    private final int[] lapStartTick = new int[GameConstants.MAX_PLAYERS];
    private final int[] bestLap = new int[GameConstants.MAX_PLAYERS];
    private final int[] lapsDone = new int[GameConstants.MAX_PLAYERS];
    private int durationTicks;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int phaseTick;
    private int countdownTicks;
    private int tick;

    public long skipped, starved;

    // Interest management (E-NET-2)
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

    public RaceGame(WeekendPart part, int trackId) {
        this.part = part;
        this.trackId = trackId;
        java.util.Arrays.fill(drsZone, -1);
    }

    public WeekendPart part() { return part; }
    public int trackId() { return trackId; }
    public int laps() { return track.laps; }

    private boolean qualifying() { return part == WeekendPart.QUALIFYING; }

    /** grid: players in starting order (index = grid slot). durationTicks: qualifying length, ignored for a race. */
    public void onStart(GameContext ctx, List<PlayerInfo> grid, int countdownTicks, int durationTicks) {
        this.ctx = ctx;
        this.seats = grid;
        this.countdownTicks = countdownTicks;
        this.durationTicks = durationTicks;
        Track base = Tracks.byId(trackId);
        int laps = qualifying() ? QUALI_LAPS : ctx.config().laps() > 0 ? ctx.config().laps() : base.laps;
        track = laps == base.laps ? base : base.withLaps(laps);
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
        }
        storeHistory(tick);
        sendTrack(-1);
    }

    private void sendTrack(int playerId) {
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeTrack(scratch, trackId, track.laps);
        if (playerId < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(playerId, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    public void onMessage(int playerId, int type, ByteBuffer body) {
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
                if (fresh && !buf.contains(s)) buf.add(s, inButtons[i] & BUTTON_MASK);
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
        } else {
            b = lastButtons[id];
            starved++;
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
            if (p.id() == id || cars[p.id()].finished) continue;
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

    public void tick(int t) {
        tick = t;
        updateDrs();
        boolean frozen = phase == RaceSnapshot.PHASE_COUNTDOWN;
        for (PlayerInfo p : seats) {
            int id = p.id();
            int b = consume(id);
            int lapBefore = cars[id].lap;
            CarSim.step(cars[id], b, frozen, track, drsAllowed(id));
            if (cars[id].lap > lapBefore) completedLap(id, t);
            if (cars[id].finished && finishTick[id] < 0) {
                finishTick[id] = t;
                ctx.log("player " + id + " finished at tick " + t);
            }
        }
        if (!frozen && !qualifying()) collide();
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

    private void startRunning() {
        setPhase(RaceSnapshot.PHASE_RUNNING);
        for (PlayerInfo p : seats) lapStartTick[p.id()] = tick;
    }

    private void completedLap(int id, int t) {
        int lapTicks = Math.min(SessionCodec.NO_LAP - 1, t - lapStartTick[id]);
        lapStartTick[id] = t;
        lapsDone[id]++;
        if (lapTicks < bestLap[id]) bestLap[id] = lapTicks;
        scratch.clear();
        scratch.put((byte) part.code);
        RaceCodec.writeLap(scratch, id, Math.min(255, lapsDone[id]), lapTicks, bestLap[id]);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    /** Fastest completed lap in ticks, or {@link SessionCodec#NO_LAP}. */
    public int bestLapTicks(int id) { return bestLap[id]; }

    private void collide() {
        for (int id = 0; id < colliding.length; id++) {
            colliding[id] = seated[id] && !cars[id].finished ? cars[id] : null;
        }
        CarCollisions.resolve(colliding, track);
    }

    private void setPhase(int p) {
        phase = p;
        phaseTick = tick;
    }

    private boolean anyFinished() {
        for (PlayerInfo p : seats) if (finishTick[p.id()] >= 0) return true;
        return false;
    }

    private boolean allFinished() {
        for (PlayerInfo p : seats) if (finishTick[p.id()] < 0) return false;
        return true;
    }

    private void storeHistory(int t) {
        RemoteCar[] row = history[t & (HISTORY - 1)];
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            if (seated[id]) row[id].set(cars[id]);
            else row[id].present = false;
        }
        historyTick[t & (HISTORY - 1)] = t;
    }

    public void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {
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
                baseRow, drsAllowed(viewerId), send);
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
        if (connected) sendTrack(playerId);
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
        if (finishTick[id] >= 0) return finishTick[id];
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
        return qualifying() ? countdownTicks + durationTicks + DONE_TICKS + GameConstants.TICK_HZ : MAX_DURATION_TICKS;
    }

    CarState car(int id) { return cars[id]; }
    int phase() { return phase; }
    int lastProcessed(int id) { return lastProcessed[id]; }
}
