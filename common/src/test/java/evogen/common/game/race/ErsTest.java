package evogen.common.game.race;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ErsTest {
    private static final Track T = Tracks.MONZA.withLaps(5).withTyres(true);

    private static CarState onStraight() {
        CarState s = new CarState();
        s.reset(T, 0);
        return s;
    }

    @Test void deployingPullsAwayAndDrainsTheBattery() {
        CarState plain = onStraight(), boost = onStraight();
        for (int i = 0; i < 60; i++) {
            CarSim.step(plain, Buttons.THROTTLE, false, T);
            CarSim.step(boost, Buttons.THROTTLE | Buttons.ACTION, false, T);
        }
        assertTrue(boost.speed > plain.speed, "ERS adds push");
        assertEquals(Ers.BATTERY_MAX - 60 * Ers.DRAIN, boost.battery);
        assertEquals(Ers.BATTERY_MAX, plain.battery, "no button, no spending");
    }

    @Test void brakingHarvestsUpToFull() {
        CarState s = onStraight();
        s.battery = 0;
        s.speed = CarSim.MAX_SPEED;
        for (int i = 0; i < 20; i++) CarSim.step(s, Buttons.BRAKE, false, T);
        assertTrue(s.battery > 0, "braking charges");
        s.battery = Ers.BATTERY_MAX;
        s.speed = CarSim.MAX_SPEED;
        for (int i = 0; i < 20; i++) CarSim.step(s, Buttons.BRAKE, false, T);
        assertEquals(Ers.BATTERY_MAX, s.battery, "never past full");
    }

    @Test void withoutTheRuleNothingChanges() {
        CarState s = new CarState();
        s.reset(Tracks.MONZA, 0);
        for (int i = 0; i < 30; i++) CarSim.step(s, Buttons.THROTTLE | Buttons.ACTION, false, Tracks.MONZA);
        assertEquals(0, s.battery);
    }
}
