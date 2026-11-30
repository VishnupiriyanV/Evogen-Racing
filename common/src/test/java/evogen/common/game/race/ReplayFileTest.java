package evogen.common.game.race;

import java.nio.ByteBuffer;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.WeekendPart;
import static org.junit.jupiter.api.Assertions.*;

class ReplayFileTest {
    private static final int COUNTDOWN = 90;

    /** Held buttons that change every few ticks, like a driver: full throttle with steering bursts. */
    private static ReplayFile synthetic(int cars, int ticks, long seed) {
        int[] grid = new int[cars];
        for (int i = 0; i < cars; i++) grid[i] = cars - 1 - i;
        ReplayFile.Recorder rec = new ReplayFile.Recorder(grid);
        SplittableRandom rnd = new SplittableRandom(seed);
        int[] row = new int[cars], hold = new int[cars];
        for (int t = 0; t < ticks; t++) {
            for (int s = 0; s < cars; s++) {
                if (hold[s]-- <= 0) {
                    row[s] = Buttons.THROTTLE | (rnd.nextInt(4) == 0 ? Buttons.LEFT : 0) | (rnd.nextInt(8) == 0 ? ReplayFile.DRS_ALLOWED : 0);
                    hold[s] = rnd.nextInt(1, 20);
                }
            }
            rec.tick(row);
        }
        return rec.build(1, WeekendPart.RACE.code, 3, COUNTDOWN, 0, seed, new ReplayFile.Result[] {
                new ReplayFile.Result(0, 1, 1234, 400, 99L), new ReplayFile.Result(1, 2, -1, 0xFFFF, -5L)});
    }

    @Test void roundTripKeepsEveryTickAndTheHeader() {
        ReplayFile a = synthetic(4, 3000, 7);
        byte[] bytes = a.toBytes();
        assertEquals(a.encodedSize(), bytes.length);
        ReplayFile b = ReplayFile.read(ByteBuffer.wrap(bytes));
        assertEquals(a.trackId, b.trackId);
        assertEquals(a.part, b.part);
        assertEquals(a.laps, b.laps);
        assertEquals(a.countdownTicks, b.countdownTicks);
        assertEquals(a.seed, b.seed);
        assertArrayEquals(a.grid, b.grid);
        assertEquals(a.ticks, b.ticks);
        for (int s = 0; s < a.cars(); s++) for (int t = 0; t < a.ticks; t++) assertEquals(a.value(s, t), b.value(s, t));
        assertArrayEquals(a.results, b.results);
        assertArrayEquals(bytes, b.toBytes());
    }

    @Test void runLengthEncodingIsSmallerThanOneBytePerTick() {
        ReplayFile a = synthetic(4, 3000, 3);
        assertTrue(a.encodedSize() < 4 * 3000 / 2, "size " + a.encodedSize());
    }

    @Test void longRunsAreSplit() {
        ReplayFile.Recorder rec = new ReplayFile.Recorder(new int[] {0});
        int[] row = {Buttons.THROTTLE};
        for (int t = 0; t < ReplayFile.MAX_RUN * 2 + 5; t++) rec.tick(row);
        ReplayFile a = rec.build(0, 2, 3, COUNTDOWN, 0, 1, new ReplayFile.Result[0]);
        ReplayFile b = ReplayFile.read(ByteBuffer.wrap(a.toBytes()));
        assertEquals(a.ticks, b.ticks);
        assertEquals(Buttons.THROTTLE, b.value(0, b.ticks - 1));
    }

    @Test void analogTicksRoundTripWithTheDrsDecision() {
        ReplayFile.Recorder rec = new ReplayFile.Recorder(new int[] {0, 1});
        int[][] rows = {
                {Buttons.analog(9, 0, -40, false) | ReplayFile.DRS_ALLOWED, Buttons.THROTTLE},
                {Buttons.analog(9, 0, -40, false), Buttons.THROTTLE},
                {Buttons.analog(0, 15, 127, true), Buttons.BRAKE | ReplayFile.DRS_ALLOWED}};
        for (int[] r : rows) rec.tick(r);
        ReplayFile a = rec.build(1, WeekendPart.RACE.code, 1, COUNTDOWN, 0, 3L, new ReplayFile.Result[0]);
        byte[] bytes = a.toBytes();
        assertEquals(a.encodedSize(), bytes.length);
        ReplayFile b = ReplayFile.read(ByteBuffer.wrap(bytes));
        for (int t = 0; t < rows.length; t++) for (int s = 0; s < 2; s++) assertEquals(rows[t][s], b.value(s, t), "tick " + t + " slot " + s);
    }

    @Test void versionTwoFilesStillLoad() {
        ReplayFile a = synthetic(2, 50, 5);
        byte[] bytes = a.toBytes();
        bytes[4] = 2;   // the version byte: a keyboard-only file has the same layout in version 2
        ReplayFile b = ReplayFile.read(ByteBuffer.wrap(bytes));
        for (int t = 0; t < a.ticks; t++) assertEquals(a.value(0, t), b.value(0, t));
    }

    @Test void rejectsGarbageAndTruncatedFiles() {
        byte[] bytes = synthetic(2, 500, 1).toBytes();
        byte[] bad = bytes.clone();
        bad[0] = 'X';
        assertThrows(IllegalArgumentException.class, () -> ReplayFile.read(ByteBuffer.wrap(bad)));
        byte[] cut = java.util.Arrays.copyOf(bytes, bytes.length - 7);
        assertThrows(IllegalArgumentException.class, () -> ReplayFile.read(ByteBuffer.wrap(cut)));
    }

    @Test void simIsDeterministicAndSeekMatchesAFreshRun() {
        ReplayFile f = synthetic(4, 1500, 11);
        ReplaySim a = new ReplaySim(f), b = new ReplaySim(ReplayFile.read(ByteBuffer.wrap(f.toBytes())));
        a.runToEnd();
        b.seek(900);
        b.seek(300);
        b.seek(f.ticks);
        for (int id : f.grid) assertEquals(a.car(id).hash(), b.car(id).hash(), "car " + id);
        assertEquals(a.placements(), b.placements());
        assertFalse(a.step());
    }

    @Test void carsAreFrozenDuringTheCountdown() {
        ReplaySim sim = new ReplaySim(synthetic(2, 400, 5));
        CarState start = new CarState();
        start.copyFrom(sim.car(0));
        sim.seek(COUNTDOWN);
        assertTrue(start.sameAs(sim.car(0)));
        assertTrue(sim.running());
        sim.step();
        assertNotEquals(start.hash(), sim.car(0).hash());
    }
}
