package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.ReplayFile;
import evogen.server.ReplayVerifier;
import static org.junit.jupiter.api.Assertions.*;

class InputAuditTest {

    private static ReplayFile recordedRace() {
        RecordedRace race = new RecordedRace(WeekendPart.RACE, 0, 4, 0, "--laps=3");
        race.run(RaceGame.MAX_DURATION_TICKS);
        assertTrue(race.game.isComplete());
        return ReplayFile.read(ByteBuffer.wrap(race.game.replay().toBytes()));
    }

    @Test void untouchedReplayMatchesItsClassification() {
        ReplayVerifier.Report r = ReplayVerifier.verify(recordedRace());
        assertTrue(r.matches(), r.mismatches().toString());
        assertTrue(r.flags().isEmpty(), "autopilot is not flagged: " + r.flags());
    }

    @Test void doctoredFinishTickIsAMismatch() {
        ReplayFile f = recordedRace();
        ReplayFile.Result[] doctored = f.results.clone();
        int i = 0;
        while (doctored[i].finishTick() < 0) i++;
        ReplayFile.Result r = doctored[i];
        doctored[i] = new ReplayFile.Result(r.id(), r.placement(), r.finishTick() - 30, r.bestLapTicks(), r.hash());
        ReplayVerifier.Report report = ReplayVerifier.verify(f.withResults(doctored));
        assertFalse(report.matches());
        assertEquals(1, report.mismatches().size(), report.mismatches().toString());
        assertTrue(report.mismatches().get(0).contains("driver " + r.id() + " finish tick"), report.mismatches().get(0));
    }

    @Test void swappedPlacementsAreAMismatch() {
        ReplayFile f = recordedRace();
        ReplayFile.Result[] doctored = f.results.clone();
        for (int i = 0; i < doctored.length; i++) {
            ReplayFile.Result r = doctored[i];
            if (r.placement() <= 2) doctored[i] = new ReplayFile.Result(r.id(), 3 - r.placement(), r.finishTick(), r.bestLapTicks(), r.hash());
        }
        assertEquals(2, ReplayVerifier.verify(f.withResults(doctored)).mismatches().size());
    }

    private static List<InputAudit.Flag> feed(int[] values) {
        InputAudit.Stream s = new InputAudit.Stream(7);
        for (int v : values) s.feed(v);
        return s.flags();
    }

    @Test void steeringFlippedEveryTickIsFrameExact() {
        int[] v = new int[300];
        for (int t = 0; t < v.length; t++) v[t] = Buttons.THROTTLE | (t % 2 == 0 ? Buttons.LEFT : Buttons.RIGHT);
        List<InputAudit.Flag> flags = feed(v);
        assertTrue(flags.stream().anyMatch(f -> f.rule() == InputAudit.Rule.FRAME_EXACT), flags.toString());
        assertEquals(7, flags.get(0).playerId());
    }

    @Test void sustainedMashingIsRapidButAShortBurstIsNot() {
        SplittableRandom rnd = new SplittableRandom(3);
        int[] mash = new int[30 * 10], burst = new int[mash.length];
        for (int t = 0; t < mash.length; t++) {
            // 25 changes per second: throttle/brake swapped on 25 of every 30 ticks
            int prev = t == 0 ? 0 : mash[t - 1];
            mash[t] = t % 30 < 25 ? ((prev & Buttons.THROTTLE) != 0 ? Buttons.BRAKE : Buttons.THROTTLE) : prev;
            burst[t] = t < 60 ? mash[t] : burst[t - 1];
        }
        assertTrue(feed(mash).stream().anyMatch(f -> f.rule() == InputAudit.Rule.RAPID));
        assertTrue(feed(burst).isEmpty(), "two seconds of mashing is human");
        int[] calm = new int[30 * 20];
        for (int t = 0; t < calm.length; t++) calm[t] = rnd.nextInt(10) == 0 ? Buttons.LEFT : Buttons.THROTTLE;
        assertTrue(feed(calm).isEmpty());
    }

    @Test void drsBitIsNotAnInput() {
        int[] v = new int[300];
        for (int t = 0; t < v.length; t++) v[t] = Buttons.THROTTLE | (t % 2 == 0 ? ReplayFile.DRS_ALLOWED : 0);
        assertTrue(feed(v).isEmpty());
    }
}
