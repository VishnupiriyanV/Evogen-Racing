package party.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.race.CarCollisions;
import party.common.game.race.CarSim;
import party.common.game.race.CarState;
import party.common.game.race.RaceCodec;
import party.common.game.race.RaceSnapshot;
import party.common.game.race.RemoteCar;
import party.common.game.race.Track;
import party.common.game.race.Tracks;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.net.Seq;

/**
 * Neon Race (docs/games/30 §3): the authoritative simulation. Clients send inputs with sequence
 * numbers; the server applies one per car per tick and sends every viewer its own snapshot,
 * delta-encoded against the newest tick that viewer acknowledged.
 */
public final class NeonRaceGame implements Minigame {
    public static final int FINISHING_TICKS = 600;
    public static final int DONE_TICKS = 60;
    public static final int MAX_DURATION_TICKS = 4500;
    public static final int HISTORY = 64;
    public static final int DELTA_WINDOW = 32;
    public static final int INPUT_CAPACITY = 32;
    private static final int NO_INPUT = 0xFFFF;
    private static final int BUTTON_MASK = 0x1F;

    private enum Mode { NAIVE, QUANT, DELTA }

    /** Pending inputs of one car: up to 32 (seq, buttons), unordered. */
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
    private int trackId;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int phaseTick;
    private int countdownTicks;
    private int tick;

    public long skipped, starved;

    @Override public MinigameId id() { return MinigameId.NEON_RACE; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        this.countdownTicks = countdownTicks;
        String wanted = ctx.config().track();
        trackId = wanted.equalsIgnoreCase("random") ? ctx.random().nextInt(Tracks.ALL.length) : Tracks.idOf(wanted);
        Track base = Tracks.byId(trackId);
        int laps = ctx.config().laps();
        track = laps == base.laps ? base : base.withLaps(laps);
        ctx.log("track " + track.name + ", " + track.laps + " laps");
        mode = switch (ctx.config().snapshotMode()) {
            case "naive" -> Mode.NAIVE;
            case "quant" -> Mode.QUANT;
            default -> Mode.DELTA;
        };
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
        }
        storeHistory(tick);
        sendTrack(-1);
    }

    /** Tells everyone (playerId -1) or one returning player which circuit this is. */
    private void sendTrack(int playerId) {
        scratch.clear();
        scratch.put((byte) id().code);
        RaceCodec.writeTrack(scratch, trackId, track.laps);
        if (playerId < 0) ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
        else ctx.sendTo(playerId, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    // =====================================================================================
    // Inputs
    // =====================================================================================

    @Override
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

    /** One input per car per tick: the next in sequence, else the oldest buffered, else repeat. */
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

    // =====================================================================================
    // Simulation
    // =====================================================================================

    // =====================================================================================
    // DRS: decided here because it depends on the other cars
    // =====================================================================================

    private final boolean[] drsEligible = new boolean[GameConstants.MAX_PLAYERS];
    private final int[] drsZone = {-1, -1, -1, -1};
    private double[] segStart;
    private double lapLength;
    private static final double DRS_GAP_SECONDS = 1.0;
    private static final double PX_PER_SECOND = (CarSim.MAX_SPEED / 65536.0) * GameConstants.TICK_HZ;

    /** In a zone and within a second of the car ahead at the detection point (and past lap 1). */
    private boolean drsAllowed(int id) {
        return drsEligible[id] && drsZone[id] >= 0;
    }

    private void updateDrs() {
        for (PlayerInfo p : seats) {
            int id = p.id();
            CarState c = cars[id];
            int zone = track.drsZoneAt(c.x >> 16, c.y >> 16);
            if (zone < 0) drsEligible[id] = false;
            else if (zone != drsZone[id]) drsEligible[id] = c.lap >= 1 && gapToCarAhead(id) <= DRS_GAP_SECONDS;
            drsZone[id] = zone;
        }
    }

    /** Seconds to the nearest car ahead on the road (by distance along the centreline). */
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

    @Override
    public void tick(int t) {
        tick = t;
        updateDrs();
        boolean frozen = phase == RaceSnapshot.PHASE_COUNTDOWN;
        for (PlayerInfo p : seats) {
            int id = p.id();
            int b = consume(id);
            CarSim.step(cars[id], b, frozen, track, drsAllowed(id));
            if (cars[id].finished && finishTick[id] < 0) {
                finishTick[id] = t;
                ctx.log("player " + id + " finished at tick " + t);
            }
        }
        if (!frozen) collide();
        switch (phase) {
            case RaceSnapshot.PHASE_COUNTDOWN -> { if (t - phaseTick >= countdownTicks) setPhase(RaceSnapshot.PHASE_RUNNING); }
            case RaceSnapshot.PHASE_RUNNING -> { if (anyFinished()) setPhase(RaceSnapshot.PHASE_FINISHING); }
            case RaceSnapshot.PHASE_FINISHING -> {
                if (allFinished() || t - phaseTick >= FINISHING_TICKS) setPhase(RaceSnapshot.PHASE_DONE);
            }
            default -> { }
        }
        storeHistory(t);
    }

    /** Racing cars bump; finished cars become ghosts so they never block the line. */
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

    // =====================================================================================
    // Snapshots
    // =====================================================================================

    @Override public boolean wantsSnapshots() { return true; }

    @Override
    public void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {
        int base = baselineTick[viewerId];
        boolean useDelta = mode == Mode.DELTA && base >= 0 && serverTick - base <= DELTA_WINDOW
                && historyTick[base & (HISTORY - 1)] == base;
        RemoteCar[] cur = history[serverTick & (HISTORY - 1)];
        if (historyTick[serverTick & (HISTORY - 1)] != serverTick) storeHistory(serverTick);
        int format = mode == Mode.NAIVE ? RaceCodec.FORMAT_NAIVE : RaceCodec.FORMAT_QUANT;
        RaceCodec.writeSnapshot(out, base, phase, ticksLeft(), lastProcessed[viewerId], format,
                cars[viewerId] != null ? cars[viewerId] : new CarState(), viewerId, cur,
                useDelta ? history[base & (HISTORY - 1)] : null, drsAllowed(viewerId));
    }

    private int ticksLeft() {
        return switch (phase) {
            case RaceSnapshot.PHASE_COUNTDOWN -> Math.max(0, countdownTicks - (tick - phaseTick));
            case RaceSnapshot.PHASE_FINISHING -> Math.max(0, FINISHING_TICKS - (tick - phaseTick));
            default -> 0;
        };
    }

    @Override
    public void onSnapshotAcked(int viewerId, int ackedTick) {
        if (viewerId < baselineTick.length && ackedTick > baselineTick[viewerId]) baselineTick[viewerId] = ackedTick;
    }

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        // a returning viewer has no stored snapshots: the next one must be full
        if (playerId < baselineTick.length) baselineTick[playerId] = -1;
        if (connected) sendTrack(playerId);
    }

    // =====================================================================================
    // Results
    // =====================================================================================

    @Override
    public boolean isComplete() {
        return phase == RaceSnapshot.PHASE_DONE && tick - phaseTick >= DONE_TICKS;
    }

    /**
     * Finished cars by finish tick; the rest by checkpoints passed, then distance to the next one.
     * Equal keys share a placement.
     */
    @Override
    public Map<Integer, Integer> placements() {
        List<long[]> keys = new ArrayList<>(); // {id, rank key (lower is better)}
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
        if (finishTick[id] >= 0) return finishTick[id];
        CarState c = cars[id];
        int n = track.checkpointCount();
        int passed = c.lap * n + Math.floorMod(c.nextCp - 1, n);
        long dx = (c.x >> 16) - track.cpX[c.nextCp], dy = (c.y >> 16) - track.cpY[c.nextCp];
        long dist = (long) Math.sqrt(dx * dx + dy * dy);
        // unfinished cars rank after every finisher: more checkpoints first, then nearer the next one
        return (1L << 40) - (long) passed * 100_000L + dist;
    }

    @Override public int maxDurationTicks() { return MAX_DURATION_TICKS; }

    // visible for tests
    CarState car(int id) { return cars[id]; }
    int phase() { return phase; }
    int lastProcessed(int id) { return lastProcessed[id]; }
}
