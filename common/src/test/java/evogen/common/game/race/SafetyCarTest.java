package evogen.common.game.race;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SafetyCarTest {
    @Test void theLimiterHoldsACarToTheSafetyCarSpeed() {
        Track t = Tracks.MONZA;
        CarState s = new CarState();
        s.reset(t, 0);
        s.speed = CarSim.MAX_SPEED;
        for (int i = 0; i < 150; i++) CarSim.step(s, SafetyCar.limit(Buttons.THROTTLE, s), false, t);
        assertTrue(s.speed <= SafetyCar.SPEED + CarSim.MAX_SPEED / 20, "slowed to the safety car: " + s.speed);
        assertTrue(s.speed > SafetyCar.SPEED / 2, "but still driving");
    }

    @Test void theLimiterLeavesASlowCarAlone() {
        CarState s = new CarState();
        s.speed = SafetyCar.SPEED / 2;
        assertEquals(Buttons.THROTTLE | Buttons.LEFT, SafetyCar.limit(Buttons.THROTTLE | Buttons.LEFT, s));
    }

    @Test void aNoseFirstHitDamagesTheFrontWingAndCostsGrip() {
        Track t = Tracks.MONZA.withDamage(true);
        CarState s = new CarState();
        s.reset(t, 0);
        // straight at the wall: nose on
        long[] c = new long[2];
        t.nearestCentrelinePoint(s.x, s.y, c);
        s.heading = (s.heading + 16384) & 0xFFFF;
        s.speed = CarSim.MAX_SPEED;
        for (int i = 0; i < 40 && s.frontWing == 0; i++) CarSim.step(s, Buttons.THROTTLE, false, t);
        assertTrue(s.frontWing > 0, "front wing damaged");
        assertTrue(CarSim.damaged(CarSim.GRIP, s.frontWing, CarSim.WING_GRIP_LOSS_PCT) < CarSim.GRIP);
    }

    @Test void aStopRepairsTheCar() {
        Track t = Tracks.MONZA.withLaps(10).withTyres(true).withDamage(true);
        CarState s = new CarState();
        s.reset(t, 0);
        s.damage = 60;
        s.frontWing = 70;
        PitLane.finishStop(s, t);
        assertEquals(0, s.damage);
        assertEquals(0, s.frontWing);
    }
}
