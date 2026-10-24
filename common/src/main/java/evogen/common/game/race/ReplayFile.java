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
 * seed u64, n u8, grid u8[n] (player ids by grid slot), ticks u32,
 * n x { runs u32, {value u8, length u16}[runs] }      run-length encoded per car, slot order
 * count u8, {id u8, placement u8, finishTick i32, bestLapTicks u16, hash i64}[count]   the server's classification
 * [rules u8]   optional trailer, only when non-zero: bit0 tyres (E-GAME-4), bit1 wet (E-GAME-5)
 * </pre>
 * A tick value is the buttons the server stepped the car with (bits 0-4) plus {@link #DRS_ALLOWED}:
 * the server decides DRS from the gap to the car ahead, so the replay carries that decision instead
 * of recomputing it. finishTick counts ticks from the start of the part (-1 = did not finish).
 */
public final class ReplayFile {
    public static final int MAGIC = 0x45565231;
    public static final int VERSION = 1;
    public static final int BUTTON_BITS = 0x1F;
    public static final int DRS_ALLOWED = 1 << 5;
    public static final int MAX_RUN = 0xFFFF;
    public static final String EXTENSION = ".evr";
    private static final int HEADER_BYTES = 4 + 1 + 1 + 1 + 1 + 2 + 4 + 8 + 1;
    private static final int RESULT_BYTES = 1 + 1 + 4 + 2 + 8;

    public record Result(int id, int placement, int finishTick, int bestLapTicks, long hash) {}

    public final int trackId, part, laps, countdownTicks, durationTicks;
    public final long seed;
    public final int[] grid;
    public final int ticks;
    private final byte[][] values;
    public final Result[] results;
    /** Rules the track ran with ({@link #RULE_TYRES}, ...); 0 = plain. */
    public final int rules;
    public static final int RULE_TYRES = 1, RULE_WET = 1 << 1;

    public ReplayFile(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed, int[] grid,
                      int ticks, byte[][] values, Result[] results) {
        this(trackId, part, laps, countdownTicks, durationTicks, seed, grid, ticks, values, results, 0);
    }

    public ReplayFile(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed, int[] grid,
                      int ticks, byte[][] values, Result[] results, int rules) {
        this.rules = rules;
        if (grid.length != values.length || grid.length > GameConstants.MAX_PLAYERS) throw new IllegalArgumentException("grid");
        for (byte[] v : values) if (v.length < ticks) throw new IllegalArgumentException("short input stream");
        this.trackId = trackId;
        this.part = part;
        this.laps = laps;
        this.countdownTicks = countdownTicks;
        this.durationTicks = durationTicks;
        this.seed = seed;
        this.grid = grid.clone();
        this.ticks = ticks;
        this.values = values;
        this.results = results.clone();
    }

    /** Value (buttons | DRS_ALLOWED) of the car in grid slot {@code slot} at tick {@code tick} (0-based). */
    public int value(int slot, int tick) { return values[slot][tick] & 0xFF; }

    public int cars() { return grid.length; }

    public Result resultFor(int id) {
        for (Result r : results) if (r.id() == id) return r;
        return null;
    }

    /** A copy with another classification: used to check a replay against a doctored or logged result. */
    public ReplayFile withResults(Result[] other) {
        return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, seed, grid, ticks, values, other, rules);
    }

    /** The track the part ran on: id, laps and rules. */
    public Track track() {
        Track base = Tracks.byId(trackId);
        Track t = base.laps == laps ? base : base.withLaps(laps);
        if ((rules & RULE_TYRES) != 0) t = t.withTyres();
        if ((rules & RULE_WET) != 0) t = t.withWeather(Track.WET);
        return t;
    }

    /** The replay rule bits for a track. */
    public static int rulesOf(Track t) {
        return (t.tyres ? RULE_TYRES : 0) | (t.wet() ? RULE_WET : 0);
    }

    public int encodedSize() {
        int n = HEADER_BYTES + grid.length + 4;
        for (int s = 0; s < grid.length; s++) n += 4 + runs(s) * 3;
        return n + 1 + results.length * RESULT_BYTES + (rules != 0 ? 1 : 0);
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
        byte v = values[slot][from];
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
        b.putLong(seed);
        b.put((byte) grid.length);
        for (int id : grid) b.put((byte) id);
        b.putInt(ticks);
        for (int s = 0; s < grid.length; s++) {
            b.putInt(runs(s));
            for (int t = 0; t < ticks; ) {
                int len = runLength(s, t);
                b.put(values[s][t]);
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
        if (rules != 0) b.put((byte) rules);
    }

    /** Throws IllegalArgumentException on a file that is not a valid replay. */
    public static ReplayFile read(ByteBuffer b) {
        try {
            if (b.getInt() != MAGIC) throw new IllegalArgumentException("not an Evogen replay");
            int version = b.get() & 0xFF;
            if (version != VERSION) throw new IllegalArgumentException("replay version " + version);
            int trackId = b.get() & 0xFF, part = b.get() & 0xFF, laps = b.get() & 0xFF;
            int countdown = b.getShort() & 0xFFFF;
            int duration = b.getInt();
            long seed = b.getLong();
            int n = b.get() & 0xFF;
            if (n > GameConstants.MAX_PLAYERS) throw new IllegalArgumentException("too many cars: " + n);
            int[] grid = new int[n];
            for (int i = 0; i < n; i++) grid[i] = b.get() & 0xFF;
            int ticks = b.getInt();
            if (ticks < 0 || (n > 0 && ticks > (long) (b.remaining() / 3) * MAX_RUN)) throw new IllegalArgumentException("bad tick count");
            byte[][] values = new byte[n][ticks];
            for (int s = 0; s < n; s++) {
                long runs = b.getInt() & 0xFFFFFFFFL;
                int t = 0;
                for (long r = 0; r < runs; r++) {
                    byte v = b.get();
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
            int rules = b.hasRemaining() ? b.get() & 0xFF : 0;
            return new ReplayFile(trackId, part, laps, countdown, duration, seed, grid, ticks, values, results, rules);
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("truncated replay", e);
        }
    }

    /** Collects the per-tick values while a part runs. Grows as needed; one byte per car per tick. */
    public static final class Recorder {
        private static final int INITIAL_TICKS = 1024;
        private final int[] grid;
        private byte[][] values;
        private int ticks;

        public Recorder(int[] grid) {
            this.grid = grid.clone();
            values = new byte[grid.length][INITIAL_TICKS];
        }

        /** One tick: values[slot] for every grid slot. */
        public void tick(int[] valueBySlot) {
            if (values.length > 0 && ticks == values[0].length) grow();
            for (int s = 0; s < grid.length; s++) values[s][ticks] = (byte) valueBySlot[s];
            ticks++;
        }

        private void grow() {
            int cap = values[0].length * 2;
            for (int s = 0; s < values.length; s++) values[s] = Arrays.copyOf(values[s], cap);
        }

        public int ticks() { return ticks; }

        public ReplayFile build(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed,
                                Result[] results) {
            return build(trackId, part, laps, countdownTicks, durationTicks, seed, results, 0);
        }

        public ReplayFile build(int trackId, int part, int laps, int countdownTicks, int durationTicks, long seed,
                                Result[] results, int rules) {
            byte[][] exact = new byte[grid.length][];
            for (int s = 0; s < grid.length; s++) exact[s] = Arrays.copyOf(values[s], ticks);
            return new ReplayFile(trackId, part, laps, countdownTicks, durationTicks, seed, grid, ticks, exact, results, rules);
        }
    }
}
