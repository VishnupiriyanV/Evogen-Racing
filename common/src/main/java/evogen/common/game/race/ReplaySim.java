package evogen.common.game.race;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import evogen.common.game.GameConstants;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;

/**
 * Re-runs a {@link ReplayFile} tick by tick with the same steps the server's RaceGame takes:
 * frozen during the countdown, slipstream tow (in CarSim, on {@code file.track()}, which has the qualifying paddock), CarSim per car, CarCollisions in every part,
 * lap times from the moment the lights go out, and the same classification rules.
 * Integer only, so the result is bit-identical on every machine.
 */
public final class ReplaySim {
    private static final int MAX = GameConstants.MAX_PLAYERS;
    private static final long UNTIMED = 1L << 50, PROGRESS_BASE = 1L << 40, PER_CHECKPOINT = 100_000L;

    private final ReplayFile file;
    private Track track;
    private final boolean qualifying;
    private final CarState[] cars = new CarState[MAX];
    private final CarState[] previous = new CarState[MAX];
    private final CarState[] colliding = new CarState[MAX];
    private final int[] finishTick = new int[MAX];
    private final int[] lapStartTick = new int[MAX];
    private final int[] bestLap = new int[MAX];
    private final int[] lastLap = new int[MAX];
    private final int[] lapsDone = new int[MAX];
    private final int[] tow = new int[MAX];
    // elimination mode, mirrored from the server's RaceGame/Elimination
    private static final int FIRST_ELIMINATION_LAP = 2;
    private static final long ELIMINATED_KEY = 1L << 44;
    private final boolean elimination;
    private final boolean[] out = new boolean[MAX];
    private final List<Integer> outOrder = new ArrayList<>();
    private int lapsJudged;
    private int tick;
    /** The race start rule (RaceStart): cars that jumped the start, for the ranking. */
    private final boolean[] jumped = new boolean[256];
    private final Forecast forecast;
    private Track startTrack, afterTrack;
    private boolean running;

    public ReplaySim(ReplayFile file) {
        this.file = file;
        track = file.track();
        startTrack = track;
        forecast = (file.flags & ReplayFile.FLAG_CHANGING) != 0
                ? Forecast.of(file.seed, file.trackId, file.laps, file.countdownTicks, track) : Forecast.NONE;
        afterTrack = track.withWeather(forecast.weatherAfter());
        qualifying = file.part == WeekendPart.QUALIFYING.code;
        elimination = file.elimination() && !qualifying;
        reset();
    }

    public ReplayFile file() { return file; }
    public Track track() { return track; }
    public int tick() { return tick; }
    public boolean atEnd() { return tick >= file.ticks; }
    /** True once the lights are out (the countdown ticks are over). */
    public boolean running() { return running; }

    public CarState car(int id) { return cars[id]; }
    public CarState previous(int id) { return previous[id]; }
    public int finishTick(int id) { return finishTick[id]; }
    public int bestLapTicks(int id) { return bestLap[id]; }
    public int lastLapTicks(int id) { return lastLap[id]; }
    public int lapsDone(int id) { return lapsDone[id]; }
    /** Elimination mode: out cars stay where they stopped and are no longer stepped. */
    public boolean isOut(int id) { return out[id]; }
    /** Ticks since the car's current lap started (0 before the start). */
    public int currentLapTicks(int id) { return running ? tick - lapStartTick[id] : 0; }

    public void reset() {
        tick = 0;
        java.util.Arrays.fill(jumped, false);
        track = startTrack;
        running = false;
        java.util.Arrays.fill(out, false);
        outOrder.clear();
        lapsJudged = FIRST_ELIMINATION_LAP - 1;
        for (int s = 0; s < file.grid.length; s++) {
            int id = file.grid[s];
            cars[id] = new CarState();
            cars[id].reset(track, s);
            previous[id] = new CarState();
            previous[id].copyFrom(cars[id]);
            finishTick[id] = -1;
            lapStartTick[id] = 0;
            bestLap[id] = SessionCodec.NO_LAP;
            lastLap[id] = SessionCodec.NO_LAP;
            lapsDone[id] = 0;
        }
    }

    /** One server tick. Returns false (and does nothing) at the end of the recording. */
    public boolean step() {
        if (tick >= file.ticks) return false;
        int index = tick;
        tick++;
        track = forecast.at(startTrack, afterTrack, index);
        boolean frozen = !running;
        // RaceGame decides every car's tow from the positions before anyone moves
        for (int id : file.grid) tow[id] = Slipstream.towFactor(cars[id], cars);
        for (int s = 0; s < file.grid.length; s++) {
            int id = file.grid[s];
            int v = file.value(s, index);
            CarState c = cars[id];
            previous[id].copyFrom(c);
            int lapBefore = c.lap;
            if (frozen && !qualifying && RaceStart.jumps(v & ReplayFile.INPUT_BITS, file.countdownTicks - (index + 1))) jumped[id] = true;
            if (out[id]) continue;
            CarSim.step(c, v & ReplayFile.INPUT_BITS, frozen, track, (v & ReplayFile.DRS_ALLOWED) != 0, tow[id]);
            if (c.lap > lapBefore) completedLap(id);
            if (c.finished && finishTick[id] < 0) finishTick[id] = tick;
        }
        if (!frozen) collide();
        if (!running && tick >= file.countdownTicks) {
            running = true;
            for (int id : file.grid) lapStartTick[id] = tick;
        }
        return true;
    }

    /** Re-simulates from the start up to {@code target} (scrubbing backwards costs a full re-run). */
    public void seek(int target) {
        int t = Math.max(0, Math.min(target, file.ticks));
        if (t < tick) reset();
        while (tick < t) step();
    }

    public void runToEnd() {
        while (step()) { }
    }

    private void completedLap(int id) {
        int lapTicks = Math.min(SessionCodec.NO_LAP - 1, tick - lapStartTick[id]);
        lapStartTick[id] = tick;
        lapsDone[id]++;
        lastLap[id] = lapTicks;
        if (lapTicks < bestLap[id]) bestLap[id] = lapTicks;
        if (elimination && lapsDone[id] > lapsJudged) {
            lapsJudged = lapsDone[id];
            eliminateLastCar();
        }
    }

    /** Same rule as the server: the slowest car still running (not finished, not out) goes out. */
    private void eliminateLastCar() {
        int in = 0, last = -1;
        long worst = Long.MIN_VALUE;
        for (int id : file.grid) {
            if (out[id]) continue;
            in++;
            if (cars[id].finished) continue;
            long key = rankKey(id);
            if (key > worst || (key == worst && id > last)) {
                worst = key;
                last = id;
            }
        }
        if (in < 2 || last < 0) return;
        out[last] = true;
        outOrder.add(last);
        cars[last].speed = 0;
        cars[last].drsOpen = false;
    }

    private void collide() {
        for (int id = 0; id < MAX; id++) colliding[id] = null;
        for (int id : file.grid) colliding[id] = cars[id].finished || out[id] ? null : cars[id];
        CarCollisions.resolve(colliding, track);
    }

    /** Placement per player id, ranked exactly as the server ranks a part. */
    public Map<Integer, Integer> placements() {
        List<long[]> keys = new ArrayList<>();
        for (int id : file.grid) keys.add(new long[] {id, rankKey(id)});
        Map<Integer, Integer> out = new TreeMap<>();
        for (long[] k : keys) {
            int better = 0;
            for (long[] o : keys) if (o[1] < k[1]) better++;
            out.put((int) k[0], better + 1);
        }
        return out;
    }

    private long rankKey(int id) {
        if (qualifying) return bestLap[id] != SessionCodec.NO_LAP ? bestLap[id] : UNTIMED + progressKey(id);
        if (out[id]) return ELIMINATED_KEY - outOrder.indexOf(id);
        if (finishTick[id] >= 0) return finishTick[id] + (jumped[id] ? RaceStart.JUMP_PENALTY_TICKS : 0);
        return progressKey(id);
    }

    private long progressKey(int id) {
        CarState c = cars[id];
        int n = track.checkpointCount();
        int passed = c.lap * n + Math.floorMod(c.nextCp - 1, n);
        long dx = (c.x >> 16) - track.cpX[c.nextCp], dy = (c.y >> 16) - track.cpY[c.nextCp];
        return PROGRESS_BASE - (long) passed * PER_CHECKPOINT + CarCollisions.isqrt(dx * dx + dy * dy);
    }

    /** The classification this re-run produces, in the replay's result format. */
    public ReplayFile.Result[] results() {
        Map<Integer, Integer> places = placements();
        ReplayFile.Result[] out = new ReplayFile.Result[file.grid.length];
        for (int s = 0; s < file.grid.length; s++) {
            int id = file.grid[s];
            out[s] = new ReplayFile.Result(id, places.get(id), finishTick[id], bestLap[id], cars[id].hash());
        }
        return out;
    }
}
