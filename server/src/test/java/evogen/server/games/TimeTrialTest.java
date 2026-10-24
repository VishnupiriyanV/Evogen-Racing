package evogen.server.games;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.CarState;
import evogen.common.game.race.GhostLap;
import evogen.common.game.race.ReplayFile;
import static org.junit.jupiter.api.Assertions.*;

/** E-TOOL-6: the ghost of a time trial's best lap. */
class TimeTrialTest {
    private static final int MINUTES_2 = 2 * 60 * 30;

    private static RecordedRace timeTrial(int trackId, String... args) {
        RecordedRace tt = new RecordedRace(WeekendPart.QUALIFYING, trackId, 1, MINUTES_2, args);
        tt.run(tt.game.maxDurationTicks());
        return tt;
    }

    @Test void ghostLapEndsOnTheLineAtBestTicks() {
        for (int trackId : new int[] {0, 1}) {
            RecordedRace tt = timeTrial(trackId);
            int best = tt.game.bestLapTicks(0);
            assertNotEquals(evogen.common.game.SessionCodec.NO_LAP, best, "a lap was timed on track " + trackId);
            ReplayFile file = ReplayFile.read(ByteBuffer.wrap(tt.game.ghostReplay().toBytes()));
            assertEquals(1, file.cars());
            GhostLap ghost = new GhostLap(file);
            assertEquals(best, ghost.bestTicks());
            int lapAtStart = ghost.car().lap;
            for (int t = 1; t < best; t++) {
                assertTrue(ghost.step());
                assertEquals(lapAtStart, ghost.car().lap, "still on the lap at tick " + t);
            }
            assertTrue(ghost.step());
            assertEquals(lapAtStart + 1, ghost.car().lap, "crosses the line on the last tick");
            assertEquals(best, ghost.lapTicks());
            assertTrue(ghost.lapDone());
            assertFalse(ghost.step(), "then waits on the line");
            assertEquals(best, ghost.ticksAtCheckpoint(0));

            CarState end = new CarState();
            end.copyFrom(ghost.car());
            ghost.restart();
            assertEquals(0, ghost.lapTicks());
            while (ghost.step()) { }
            assertTrue(end.sameAs(ghost.car()), "a restarted lap follows exactly the same line");
        }
    }

    @Test void checkpointTicksIncrease() {
        GhostLap ghost = new GhostLap(timeTrial(0).game.ghostReplay());
        int prev = 0;
        for (int cp = 1; cp < ghost.track().checkpointCount(); cp++) {
            assertTrue(ghost.ticksAtCheckpoint(cp) > prev, "checkpoint " + cp);
            prev = ghost.ticksAtCheckpoint(cp);
        }
        assertTrue(ghost.ticksAtCheckpoint(0) > prev);
    }

    @Test void onlyAFasterLapReplacesTheSavedGhost(@TempDir Path dir) throws Exception {
        RecordedRace tt = timeTrial(0, "--ghost-dir=" + dir);
        Path saved = tt.game.saveGhost();
        assertNotNull(saved);
        assertEquals(dir.resolve("neon-loop.evr"), saved);
        int best = ReplayFile.read(ByteBuffer.wrap(Files.readAllBytes(saved))).results[0].bestLapTicks();
        assertEquals(tt.game.bestLapTicks(0), best);
        assertNull(timeTrial(0, "--ghost-dir=" + dir).game.saveGhost(), "an equal lap keeps the old ghost");

        ReplayFile slower = tt.game.ghostReplay();
        ReplayFile.Result r = slower.results[0];
        Files.write(saved, slower.withResults(new ReplayFile.Result[] {
                new ReplayFile.Result(r.id(), 1, r.finishTick(), r.bestLapTicks() + 50, 0)}).toBytes());
        assertNotNull(timeTrial(0, "--ghost-dir=" + dir).game.saveGhost(), "a faster lap replaces it");
    }

    @Test void noLapNoGhost() {
        RecordedRace tt = new RecordedRace(WeekendPart.QUALIFYING, 0, 1, 100);
        tt.game.tick(++tt.ctx.tick);
        assertNull(tt.game.ghostReplay());
    }
}
