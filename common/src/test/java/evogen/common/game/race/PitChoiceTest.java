package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PitChoiceTest {
    private static final Track T = Tracks.MONZA.withLaps(5).withTyres(true);

    private static void tap(CarState s) {
        PitLane.pressBox(s, true);
        PitLane.pressBox(s, false);
    }

    @Test void firstPressBoxesAndFurtherPressesCycleThePick() {
        CarState s = new CarState();
        s.reset(T, 0);
        tap(s);
        assertNotEquals(0, s.pitFlags & CarState.PIT_REQUESTED);
        assertEquals(-1, CarState.pitChoice(s.pitFlags), "the team picks until the driver does");
        tap(s);
        assertEquals(Tyres.SOFT, CarState.pitChoice(s.pitFlags));
        tap(s);
        assertEquals(Tyres.MEDIUM, CarState.pitChoice(s.pitFlags));
        tap(s);
        assertEquals(Tyres.HARD, CarState.pitChoice(s.pitFlags));
        tap(s);
        assertEquals(-1, CarState.pitChoice(s.pitFlags), "round to the team's pick");
    }

    @Test void aHeldButtonCountsOnce() {
        CarState s = new CarState();
        s.reset(T, 0);
        for (int i = 0; i < 20; i++) PitLane.pressBox(s, true);
        assertNotEquals(0, s.pitFlags & CarState.PIT_REQUESTED);
        assertEquals(-1, CarState.pitChoice(s.pitFlags));
    }

    @Test void theStopFitsThePickedCompound() {
        CarState s = new CarState();
        s.reset(T, 0);
        tap(s);
        tap(s);
        tap(s);
        tap(s);                                  // hard
        PitLane.finishStop(s, T);
        assertEquals(Tyres.HARD, s.compound, "five laps left would get softs from the team");
        assertEquals(0, s.pitFlags & (CarState.PIT_REQUESTED | CarState.PIT_CHOICE_MASK));
        CarState auto = new CarState();
        auto.reset(T, 0);
        tap(auto);
        PitLane.finishStop(auto, T);
        assertEquals(Tyres.SOFT, auto.compound);
    }

    @Test void pressesInTheBoxAreIgnored() {
        CarState s = new CarState();
        s.reset(T, 0);
        tap(s);
        s.pitStop = 10;
        tap(s);
        assertEquals(-1, CarState.pitChoice(s.pitFlags), "too late to change once the crew has the car");
    }
}
