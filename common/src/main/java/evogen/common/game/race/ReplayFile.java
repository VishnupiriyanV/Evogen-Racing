package evogen.common.game.race;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import evogen.common.game.GameConstants;

/**
 * A race (or qualifying) as the inputs the server consumed. The sim is deterministic, so the
 * buttons of every car per tick are enough to rebuild the whole race ({@link ReplaySim}).
 *
 * <pre>
 * magic u32 'EVR1', version u8, trackId u8, part u8, laps u8, countdownTicks u16, durationTicks u32,
 * flags u8 (version 2+, bit0 elimination mode), seed u64, n u8, grid u8[n] (player ids by grid slot), ticks u32,
 * n x { runs u32, {value u8, [levels u8, steer s8 if value has Buttons.ANALOG (version 3+)], length u16}[runs] }
 *                                                     run-length encoded per car, slot order
 * count u8, {id u8, placement u8, finishTick i32, bestLapTicks u16, hash i64}[count]   the server's classification
 * </pre>
 * A tick value is the input the server stepped the car with ({@link Buttons}: bits 0-4, the ANALOG bit 6 and
 * its levels in bits 8-23) plus {@link #DRS_ALLOWED}:
 * the server decides DRS from the gap to the car ahead, so the replay carries that decision instead
 * of recomputing it. finishTick counts ticks from the start of the part (-1 = did not finish).
 */
public final class ReplayFile {
    public static final int MAGIC = 0x45565231;
    /** 3: analog input levels. */
    public static final int VERSION = 3;
    /** Version 1 files (no flags byte) still load. */
    public static final int FIRST_VERSION = 1;
    /** Elimination mode: the last car is out each time the leader completes a lap from lap 2. */
    public static final int FLAG_ELIMINATION = 1;
    /** Track rules in the flags byte wet, the qualifying paddock start, the damage rule. Bits 1 and 3 are unused (tyres and kart mode were cut). */
    public static final int FLAG_WET = 1 << 2, FLAG_PADDOCK = 1 << 4, FLAG_DAMAGE = 1 << 5;
    /** The weather changed during the race: ReplaySim works the same Forecast out from the seed. */
    public static final int FLAG_CHANGING = 1 << 6;
    /** The tyre rule (wear and a race pit lane). */
    public static final int FLAG_TYRES = 1 << 7;
    public static final int RULE_WET = FLAG_WET;
    /** The input part of a tick value (everything but DRS_ALLOWED). */
    public static final int INPUT_BITS = Buttons.DIGITAL_BITS | Buttons.ANALOG | Buttons.LEVEL_BITS;
    public static final int DRS_ALLOWED = 1 << 5;
    public static final int MAX_RUN = 0xFFFF;
    public static final String EXTENSION = ".evr";
    private static final int HEADER_BYTES = 4 + 1 + 1 + 1 + 1 + 2 + 4 + 1 + 8 + 1;
    private static final int RESULT_BYTES = 1 + 1 + 4 + 2 + 8;

    public record Result(int id, int placement, int finishTick, int bestLapTicks, long hash) {}

    public final int trackId, part, laps, countdownTicks, durationTicks, flags;
    public final long seed;
    public final int[] grid;
    public final int ticks;
    private final int[][] values;
    public final Result[] results;

    public ReplayFile(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed, int[] grid,
                      int ticks, int[][] values, Result[] results) {
        this(trackId, part, laps, countdownTicks, durationTicks, 0, seed, grid, ticks, values, results);
    }

    public ReplayFile(int trackId, int part, int laps, int countdownTicks, int durationTicks, int flags, long seed,
                      int[] grid, int ticks, int[][] values, Result[] results) {
        if (grid.length != values.length || grid.length > GameConstants.MAX_PLAYERS) throw new IllegalArgumentException("grid");
        for (int[] v : values) if (v.length < ticks) throw new IllegalArgumentException("short input stream");
        this.trackId = trackId;
        this.part = part;
        this.laps = laps;
        this.countdownTicks = countdownTicks;
        this.durationTicks = durationTicks;
        this.flags = flags;
        this.seed = seed;
        this.grid = grid.clone();
        this.ticks = ticks;
        this.values = values;
        this.results = results.clone();
    }

    /** Value (buttons | DRS_ALLOWED) of the car in grid slot {@code slot} at tick {@code tick} (0-based). */
    public int value(int slot, int tick) { return values[slot][tick]; }

    public int cars() { return grid.length; }

    public Result resultFor(int id) {
        for (Result r : results) if (r.id() == id) return r;
        return null;
    }

    /** A copy with another classification: used to check a replay against a doctored or logged result. */
    public ReplayFile withResults(Result[] other) {
        return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, flags, seed, grid, ticks, values, other);
    }

    public ReplayFile withFlags(int newFlags) {
        return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, newFlags, seed, grid, ticks, values, results);
    }

    public boolean elimination() { return (flags & FLAG_ELIMINATION) != 0;
    }

    /** The track the part ran on: id, laps and the rules in the flags. */
    public Track track() {
        Track base = Tracks.byId(trackId);
        Track t = base.laps == laps ? base : base.withLaps(laps);
        if ((flags & FLAG_WET) != 0) t = t.withWeather(Track.WET);
        if ((flags & FLAG_PADDOCK) != 0) t = t.withPaddock();
        if ((flags & FLAG_DAMAGE) != 0) t = t.withDamage(true);
        if ((flags & FLAG_TYRES) != 0) t = t.withTyres(true);
        return t;
    }

    /** The flag bits that describe a track's rules. */
    public static int rulesOf(Track t) {
        return (t.wet() ? FLAG_WET : 0) | (t.startsInGarages() ? FLAG_PADDOCK : 0) | (t.damage ? FLAG_DAMAGE : 0)
                | (t.tyres ? FLAG_TYRES : 0);
    }

    /**
     * The first {@code ticks} ticks of grid slot 0 alone, with one result: a ghost file. Only slot 0
     * can be cut out because a replay rebuilds each car from its grid slot's start position.
     */
    public ReplayFile slotZeroOnly(int ticks, Result result) {
        if (grid.length == 0 || ticks > this.ticks) throw new IllegalArgumentException("no such ticks");
        return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, flags, seed, new int[] {grid[0]}, ticks,
                new int[][] {Arrays.copyOf(values[0], ticks)}, new Result[] {result});
    }

    public int encodedSize() {
        int n = HEADER_BYTES + grid.length + 4;
        for (int s = 0; s < grid.length; s++) {
            n += 4;
            for (int t = 0; t < ticks; ) {
                n += 3 + (Buttons.isAnalog(values[s][t]) ? 2 : 0);
                t += runLength(s, t);
            }
        }
        return n + 1 + results.length * RESULT_BYTES;
    }

    private int runs(int slot) {
        int runs = 0;
        for (int t = 0; t < ticks; ) {
            int len = runLength(slot, t);
            runs++;
            t += len;
        }
        return runs;
    }

    private int runLength(int slot, int from) {
        int v = values[slot][from];
        int t = from + 1;
        while (t < ticks && values[slot][t] == v && t - from < MAX_RUN) t++;
        return t - from;
    }

    public byte[] toBytes() {
        ByteBuffer b = ByteBuffer.allocate(encodedSize());
        write(b);
        return b.array();
    }

    public void write(ByteBuffer b) {
        b.putInt(MAGIC);
        b.put((byte) VERSION);
        b.put((byte) trackId);
        b.put((byte) part);
        b.put((byte) laps);
        b.putShort((short) countdownTicks);
        b.putInt(durationTicks);
        b.put((byte) flags);
        b.putLong(seed);
        b.put((byte) grid.length);
        for (int id : grid) b.put((byte) id);
        b.putInt(ticks);
        for (int s = 0; s < grid.length; s++) {
            b.putInt(runs(s));
            for (int t = 0; t < ticks; ) {
                int len = runLength(s, t);
                writeValue(b, values[s][t]);
                b.putShort((short) len);
                t += len;
            }
        }
        b.put((byte) results.length);
        for (Result r : results) {
            b.put((byte) r.id());
            b.put((byte) r.placement());
            b.putInt(r.finishTick());
            b.putShort((short) r.bestLapTicks());
            b.putLong(r.hash());
        }
    }

    private static void writeValue(ByteBuffer b, int v) {
        b.put((byte) v);
        if (Buttons.isAnalog(v)) {
            b.put((byte) (Buttons.throttle(v) << 4 | Buttons.brake(v)));
            b.put((byte) Buttons.steer(v));
        }
    }

    private static int readValue(ByteBuffer b, int version) {
        int low = b.get() & 0xFF;
        if (version < 3) return low & (Buttons.DIGITAL_BITS & ~Buttons.PIT | DRS_ALLOWED);   // bits 6 and 7 meant nothing before version 3
        if (!Buttons.isAnalog(low)) return low;
        int pedals = b.get() & 0xFF, steer = b.get();
        return Buttons.analog(pedals >> 4, pedals & 0xF, steer, (low & Buttons.ACTION) != 0) | (low & (DRS_ALLOWED | Buttons.PIT));
    }

    /** Throws IllegalArgumentException on a file that is not a valid replay. */
    public static ReplayFile read(ByteBuffer b) {
        try {
            if (b.getInt() != MAGIC) throw new IllegalArgumentException("not an Evogen replay");
            int version = b.get() & 0xFF;
            if (version < FIRST_VERSION || version > VERSION) throw new IllegalArgumentException("replay version " + version);
            int trackId = b.get() & 0xFF, part = b.get() & 0xFF, laps = b.get() & 0xFF;
            int countdown = b.getShort() & 0xFFFF;
            int duration = b.getInt();
            int flags = version >= 2 ? b.get() & 0xFF : 0;
            long seed = b.getLong();
            int n = b.get() & 0xFF;
            if (n > GameConstants.MAX_PLAYERS) throw new IllegalArgumentException("too many cars: " + n);
            int[] grid = new int[n];
            for (int i = 0; i < n; i++) grid[i] = b.get() & 0xFF;
            int ticks = b.getInt();
            if (ticks < 0 || (n > 0 && ticks > (long) (b.remaining() / 3) * MAX_RUN)) throw new IllegalArgumentException("bad tick count");
            int[][] values = new int[n][ticks];
            for (int s = 0; s < n; s++) {
                long runs = b.getInt() & 0xFFFFFFFFL;
                int t = 0;
                for (long r = 0; r < runs; r++) {
                    int v = readValue(b, version);
                    int len = b.getShort() & 0xFFFF;
                    if (len == 0 || t + len > ticks) throw new IllegalArgumentException("bad run");
                    Arrays.fill(values[s], t, t + len, v);
                    t += len;
                }
                if (t != ticks) throw new IllegalArgumentException("input stream of slot " + s + " is " + t + " ticks, want " + ticks);
            }
            int count = b.get() & 0xFF;
            Result[] results = new Result[count];
            for (int i = 0; i < count; i++) {
                results[i] = new Result(b.get() & 0xFF, b.get() & 0xFF, b.getInt(), b.getShort() & 0xFFFF, b.getLong());
            }
            return new ReplayFile(trackId, part, laps, countdown, duration, flags, seed, grid, ticks, values, results);
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("truncated replay", e);
        }
    }

    /** Collects the per-tick values while a part runs. Grows as needed; one int per car per tick. */
    public static final class Recorder {
        private static final int INITIAL_TICKS = 1024;
        private final int[] grid;
        private int[][] values;
        private int ticks;

        public Recorder(int[] grid) {
            this.grid = grid.clone();
            values = new int[grid.length][INITIAL_TICKS];
        }

        /** One tick: values[slot] for every grid slot. */
        public void tick(int[] valueBySlot) {
            if (values.length > 0 && ticks == values[0].length) grow();
            for (int s = 0; s < grid.length; s++) values[s][ticks] = valueBySlot[s];
            ticks++;
        }

        private void grow() {
            int cap = values[0].length * 2;
            for (int s = 0; s < values.length; s++) values[s] = Arrays.copyOf(values[s], cap);
        }

        public int ticks() { return ticks; }

        public ReplayFile build(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed,
                                Result[] results) {
            int[][] exact = new int[grid.length][];
            for (int s = 0; s < grid.length; s++) exact[s] = Arrays.copyOf(values[s], ticks);
            return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, seed, grid, ticks, exact, results);
        }
    }
}
