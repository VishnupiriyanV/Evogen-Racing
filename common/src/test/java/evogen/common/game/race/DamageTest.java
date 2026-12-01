package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The optional damage rule (Track.damage) in CarSim and CarCollisions. */
class DamageTest {
    private static final Track PLAIN = Tracks.MONZA, RULE = Tracks.MONZA.withDamage(true);
    /** Long enough at full throttle with no steering to leave the start straight and meet a barrier. */
    private static final int TICKS_TO_A_BARRIER = 900;

    private static CarState drive(Track t, int ticks, int buttons) {
        CarState s = new CarState();
        s.reset(t, 0);
        for (int i = 0; i < ticks; i++) CarSim.step(s, buttons, false, t);
        return s;
    }

    @Test void theRuleIsOffUnlessTheTrackHasIt() {
        assertFalse(PLAIN.damage);
        assertTrue(RULE.damage);
        assertSame(RULE, RULE.withDamage(true));
        assertFalse(RULE.withDamage(false).damage);
        assertTrue(RULE.withLaps(2).withWeather(Track.WET).withPaddock().damage, "the other rules keep it");
    }

    @Test void barrierHitsDamageOnlyWithTheRule() {
        assertEquals(0, drive(PLAIN, TICKS_TO_A_BARRIER, Buttons.THROTTLE).damage);
        int d = drive(RULE, TICKS_TO_A_BARRIER, Buttons.THROTTLE).damage;
        assertTrue(d > 0 && d <= CarSim.DAMAGE_MAX, "damage " + d);
    }

    @Test void anUndamagedCarDrivesTheSameWithOrWithoutTheRule() {
        // on the start straight nothing is hit, so the rule must not change a single bit
        assertEquals(drive(PLAIN, 30, Buttons.THROTTLE).hash(), drive(RULE, 30, Buttons.THROTTLE).hash());
    }

    @Test void aFullyDamagedCarIsSlowerButDrivable() {
        CarState s = new CarState();
        s.reset(RULE, 0);
        s.damage = CarSim.DAMAGE_MAX;
        for (int i = 0; i < 120; i++) CarSim.step(s, Buttons.THROTTLE, false, RULE);   // the engine fades near top speed
        assertEquals(CarSim.damaged(CarSim.MAX_SPEED, CarSim.DAMAGE_MAX, CarSim.DAMAGE_TOP_LOSS_PCT), s.speed);
        assertEquals(CarSim.MAX_SPEED * 7 / 10, s.speed, 1, "30 % off the top speed");
        assertEquals(CarSim.MAX_SPEED, drive(RULE, 120, Buttons.THROTTLE).speed, "an undamaged car reaches full speed");
    }

    @Test void scrapesCostNothingAndDamageIsCapped() {
        CarState s = new CarState();
        CarSim.hit(s, CarSim.DAMAGE_MIN_IMPACT - 1);
        assertEquals(0, s.damage);
        // an impact of 2 px/tick before the scale (x 22/9 now) costs what it did
        CarSim.hit(s, (2L << 16) * CarSim.SCALE_NUM / CarSim.SCALE_DEN);
        assertEquals(2 * CarSim.DAMAGE_PER_PX, s.damage, 1);
        for (int i = 0; i < 20; i++) CarSim.hit(s, (long) CarSim.MAX_SPEED);
        assertEquals(CarSim.DAMAGE_MAX, s.damage);
    }

    @Test void aHeadOnContactDamagesBothCarsOnlyWithTheRule() {
        for (Track t : new Track[] {PLAIN, RULE}) {
            CarState a = new CarState(), b = new CarState();
            a.reset(t, 0);
            b.reset(t, 0);
            b.x = a.x + (((CarCollisions.CIRCLE_SPACING * 2 + CarCollisions.CIRCLE_R) << 16));   // nose to nose, overlapping
            a.heading = 0;
            b.heading = 0x8000;
            a.speed = b.speed = 3 << 16;
            assertTrue(CarCollisions.resolve(new CarState[] {a, b}, t) != 0, "they touch");
            if (t.damage) {
                assertTrue(a.damage > 0, "closing at 6 px/tick is a hard hit");
                assertEquals(a.damage, b.damage);
            } else {
                assertEquals(0, a.damage + b.damage);
            }
        }
    }

    @Test void damageIsPartOfTheStateAndItsHash() {
        CarState a = new CarState(), b = new CarState();
        b.damage = 12;
        assertFalse(a.sameAs(b));
        assertNotEquals(a.hash(), b.hash());
        a.copyFrom(b);
        assertTrue(a.sameAs(b));
        a.reset(PLAIN, 0);
        assertEquals(0, a.damage);
    }
}
