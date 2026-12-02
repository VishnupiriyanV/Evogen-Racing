package evogen.server.games;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.ReplaySim;
import evogen.common.game.race.Tracks;
import static org.junit.jupiter.api.Assertions.*;

/** A race recorded by RaceGame and re-run by ReplaySim ends bit-identical. */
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

    @Test void raceWithDamageReplaysExactly() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, Tracks.idOf("monza"), 4, 0, "--laps=2", "--damage=on");
        race.run(RaceGame.MAX_DURATION_TICKS);
        ReplayFile f = race.game.replay();
        assertTrue(f.track().damage, "the damage rule is in the file's flags");
        replayAndCheck(race);
    }

    @Test void rainArrivingMidRaceReplaysExactly() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, Tracks.idOf("monza"), 4, 0, "--laps=3", "--weather=changing");
        race.run(RaceGame.MAX_DURATION_TICKS);
        ReplayFile f = race.game.replay();
        assertTrue((f.flags & ReplayFile.FLAG_CHANGING) != 0, "the change is in the file's flags");
        assertFalse(f.track().wet(), "the race starts dry");
        evogen.common.game.race.Forecast fc = evogen.common.game.race.Forecast.of(f.seed, f.trackId, f.laps, f.countdownTicks, f.track());
        assertTrue(fc.changes() && fc.changeStep() < f.ticks, "rain arrives during the race");
        replayAndCheck(race);
    }

    @Test void jumpStartPenaltiesRankTheSameInTheReplay() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, Tracks.idOf("spielberg"), 4, 0, "--laps=2");
        race.run(race.game.maxDurationTicks());
        int jumped = 0, clean = 0;
        for (int id = 0; id < 4; id++) {
            if (race.game.startPenalty(id) > 0) jumped++; else clean++;
        }
        assertTrue(jumped > 0 && clean > 0, "a mix of jumped and clean starts: " + jumped + "/" + clean);
        replayAndCheck(race);   // placements, finish ticks and car hashes match the server's
    }

    @Test void eliminationRaceReplaysExactly() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, 0, 4, 0, "--laps=4", "--mode=elimination");
        race.run(RaceGame.MAX_DURATION_TICKS);
        ReplayFile f = race.game.replay();
        assertTrue(f.elimination());
        ReplaySim sim = replayAndCheck(race);
        int out = 0;
        for (int id = 0; id < 4; id++) if (sim.isOut(id)) out++;
        assertTrue(out >= 1, "cars were eliminated");
        for (int id = 0; id < 4; id++) assertEquals(race.game.eliminated(id), sim.isOut(id), "car " + id);
    }

    @Test void versionOneFilesStillLoad() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, 0, 2, 0, "--laps=1");
        race.run(RaceGame.MAX_DURATION_TICKS);
        byte[] v2 = race.game.replay().toBytes();
        // a version 1 file is the same bytes without the flags byte after durationTicks (offset 14)
        byte[] v1 = new byte[v2.length - 1];
        System.arraycopy(v2, 0, v1, 0, 14);
        System.arraycopy(v2, 15, v1, 14, v2.length - 15);
        v1[4] = 1;
        ReplayFile f = ReplayFile.read(ByteBuffer.wrap(v1));
        assertFalse(f.elimination());
        assertEquals(race.game.replay().ticks, f.ticks);
    }

    @Test void qualifyingReplaysBestLapsAndGrid() {
        RecordedRace race = new RecordedRace(WeekendPart.QUALIFYING, 0, 4, 30 * 60);
        race.run(race.game.maxDurationTicks());
        ReplaySim sim = replayAndCheck(race);
        assertNotEquals(SessionCodec.NO_LAP, sim.bestLapTicks(0), "a lap was timed");
    }
}
