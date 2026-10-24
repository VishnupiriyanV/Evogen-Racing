package evogen.server.games;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.ReplaySim;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

/** E-TOOL-5: a race recorded by RaceGame and re-run by ReplaySim ends bit-identical. */
class RaceReplayTest {

    private static ReplaySim replayAndCheck(RecordedRace race) {
        RaceGame game = race.game;
        byte[] bytes = game.replay().toBytes();
        ReplayFile file = ReplayFile.read(ByteBuffer.wrap(bytes));
        ReplaySim sim = new ReplaySim(file);
        sim.runToEnd();
        for (int id = 0; id < race.players; id++) {
            assertEquals(game.car(id).hash(), sim.car(id).hash(), "car " + id + " final state");
            assertEquals(game.bestLapTicks(id), sim.bestLapTicks(id), "car " + id + " best lap");
            ReplayFile.Result logged = file.resultFor(id);
            assertEquals(logged.hash(), sim.car(id).hash());
            assertEquals(logged.finishTick(), sim.finishTick(id), "car " + id + " finish tick");
        }
        assertEquals(game.placements(), sim.placements());
        assertArrayEquals(file.results, sim.results());
        return sim;
    }

    @Test void fourCarRaceOnNeonLoopReplaysExactly() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, 0, 4, 0, "--laps=3");
        int ticks = race.run(RaceGame.MAX_DURATION_TICKS);
        assertTrue(race.game.isComplete(), "race finished in " + ticks + " ticks");
        ReplaySim sim = replayAndCheck(race);
        int finished = 0;
        for (int id = 0; id < 4; id++) if (sim.finishTick(id) >= 0) finished++;
        assertTrue(finished >= 3, "the connected cars finish");
        ReplayFile f = race.game.replay();
        System.out.printf("replay neon 3 laps 4 cars: %d ticks, %d bytes%n", f.ticks, f.encodedSize());
    }

    @Test void fourCarRaceOnMonzaReplaysExactly() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, Tracks.idOf("monza"), 4, 0, "--laps=3");
        int ticks = race.run(RaceGame.MAX_DURATION_TICKS);
        replayAndCheck(race);
        System.out.printf("replay monza 3 laps 4 cars: %d ticks (complete %b), %d bytes%n", ticks, race.game.isComplete(),
                race.game.replay().encodedSize());
    }

    @Test void qualifyingReplaysBestLapsAndGrid() {
        RecordedRace race = new RecordedRace(WeekendPart.QUALIFYING, 0, 4, 30 * 60);
        race.run(race.game.maxDurationTicks());
        ReplaySim sim = replayAndCheck(race);
        assertNotEquals(SessionCodec.NO_LAP, sim.bestLapTicks(0), "a lap was timed");
    }
}
