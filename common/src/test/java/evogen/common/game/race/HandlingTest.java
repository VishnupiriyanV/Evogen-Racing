package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Grip is a limit on sideways velocity (a slide), not a clamp on the steering. */
class HandlingTest {
    private static CarState atSpeed(Track t, int speed) {
        CarState s = new CarState();
        s.reset(t, 0);
        s.speed = speed;
        return s;
    }

    @Test void gentleTurnWithinGripDoesNotSlide() {
        Track t = Tracks.MONZA;
        CarState s = atSpeed(t, 2 << 16);
        for (int i = 0; i < 10; i++) CarSim.step(s, Buttons.LEFT, false, t);
        assertEquals(0, s.lat, "2 px/tick at full lock asks 0.14 px/tick^2 < grip 0.2");
    }

    @Test void fullLockAtTopSpeedSlidesOutwardAndScrubsSpeed() {
        Track t = Tracks.MONZA;
        CarState s = atSpeed(t, CarSim.MAX_SPEED);
        int h0 = s.heading;
        for (int i = 0; i < 8; i++) CarSim.step(s, Buttons.THROTTLE | Buttons.LEFT, false, t);
        assertTrue(s.lat < 0, "a left turn slides the car to its right (outwards): " + s.lat);
        int turned = (s.heading - h0) & 0xFFFF;
        assertEquals(8 * CarSim.TURN_RATE, turned, "the nose still turns at the full rate");
        assertTrue(s.speed < CarSim.MAX_SPEED, "sliding costs speed");
    }

    @Test void slideDecaysOnceTheWheelIsStraight() {
        Track t = Tracks.MONZA;
        CarState s = atSpeed(t, CarSim.MAX_SPEED);
        for (int i = 0; i < 8; i++) CarSim.step(s, Buttons.LEFT, false, t);
        int ticks = 0;
        while (s.lat != 0 && ticks < 60) {
            CarSim.step(s, Buttons.THROTTLE, false, t);
            ticks++;
        }
        assertEquals(0, s.lat, "grip catches the slide");
        // grip 0.35: a slide from 8 ticks of full lock at top speed is caught on the first straight tick
        assertTrue(ticks >= 1 && ticks < 30, "in a controllable time: " + ticks + " ticks");
    }

    @Test void counterSteerCatchesASlideFaster() {
        Track t = Tracks.MONZA;
        int straight = recovery(t, Buttons.THROTTLE), counter = recovery(t, Buttons.THROTTLE | Buttons.RIGHT);
        assertTrue(counter < straight, "counter-steer " + counter + " ticks vs " + straight);
    }

    private static int recovery(Track t, int buttons) {
        CarState s = atSpeed(t, CarSim.MAX_SPEED);
        for (int i = 0; i < 10; i++) CarSim.step(s, Buttons.THROTTLE | Buttons.LEFT, false, t);
        int ticks = 0;
        while (s.lat < 0 && ticks < 90) {
            CarSim.step(s, buttons, false, t);
            ticks++;
        }
        return ticks;
    }

    @Test void velocityCurvatureIsLimitedByGripNotSteering() {
        Track t = Tracks.MONZA;
        CarState s = atSpeed(t, CarSim.MAX_SPEED);
        int x0 = s.x, y0 = s.y;
        CarSim.step(s, Buttons.THROTTLE | Buttons.LEFT, false, t);
        int x1 = s.x, y1 = s.y;
        for (int i = 0; i < 20; i++) CarSim.step(s, Buttons.THROTTLE | Buttons.LEFT, false, t);
        double a0 = Math.atan2(y1 - y0, x1 - x0), a1 = Math.atan2(s.y - y1, s.x - x1);
        double travel = Math.abs(Math.atan2(Math.sin(a1 - a0), Math.cos(a1 - a0)));
        double nose = 21 * CarSim.TURN_RATE * 2 * Math.PI / 65536;
        assertTrue(travel < nose * 0.75, "the path bends less than the nose: path " + travel + " rad, nose " + nose);
    }

    @Test void arcadeTrackNeverSlides() {
        Track t = Tracks.NEON_LOOP;
        CarState s = atSpeed(t, CarSim.MAX_SPEED);
        for (int i = 0; i < 60; i++) CarSim.step(s, Buttons.THROTTLE | (i % 20 < 10 ? Buttons.LEFT : Buttons.RIGHT), false, t);
        assertEquals(0, s.lat);
    }

    /** Distance in px from the centreline to the car's centre. */
    private static double offCentre(Track t, CarState s) {
        long[] c = new long[2];
        t.nearestCentrelinePoint(s.x, s.y, c);
        return Math.hypot(s.x - c[0], s.y - c[1]) / 65536.0;
    }

    @Test void barriersHoldACarDrivenStraightAtThem() {
        for (Track t : new Track[] {Tracks.NEON_LOOP, Tracks.MONZA, Tracks.SPA}) {
            CarState s = new CarState();
            s.reset(t, 0);
            s.heading = (s.heading + 16384) & 0xFFFF;              // square to the road, flat out
            s.speed = CarSim.MAX_SPEED;
            double limit = t.barrierDistance() - CarSim.BARRIER_CLEARANCE_PX + 1;
            for (int i = 0; i < 120; i++) {
                CarSim.step(s, Buttons.THROTTLE, false, t);
                assertTrue(offCentre(t, s) <= limit, t.name + " tick " + i + ": " + offCentre(t, s) + " px from the centreline");
            }
        }
    }

    @Test void aGlancingHitScrapesAlongTheBarrier() {
        Track t = Tracks.MONZA;
        CarState s = new CarState();
        s.reset(t, 0);
        s.heading = (s.heading + 2048) & 0xFFFF;                   // 11 degrees off the straight
        s.speed = 5 << 16;
        boolean hit = false;
        for (int i = 0; i < 150 && !hit; i++) {
            CarSim.step(s, Buttons.THROTTLE, false, t);
            hit = offCentre(t, s) >= t.barrierDistance() - CarSim.BARRIER_CLEARANCE_PX - 0.5;
        }
        assertTrue(hit, "the car reached the barrier");
        for (int i = 0; i < 30; i++) CarSim.step(s, Buttons.THROTTLE, false, t);   // keep leaning on it
        // a scrape slows, it does not stop: with combined grip the throttle leaves less grip to pull off the wall,
        // so the car keeps leaning on it and holds about 70 % of grass speed (90 % before)
        assertTrue(s.speed >= CarSim.OFFTRACK_MAX_SPEED * 6 / 10,
                "scraping along keeps most of grass speed: " + s.speed / 65536.0);
    }

    @Test void slidingStateReplaysExactly() {
        Track t = Tracks.SPA;
        int[] in = CarSimTest.inputs(9, 400);
        CarState a = new CarState(), b = new CarState();
        a.reset(t, 1);
        b.reset(t, 1);
        int slid = 0;
        for (int i = 0; i < 250; i++) {
            CarSim.step(a, in[i], false, t);
            if (a.lat != 0) slid++;
        }
        b.copyFrom(a);
        for (int i = 250; i < 400; i++) {
            CarSim.step(a, in[i], false, t);
            CarSim.step(b, in[i], false, t);
        }
        assertTrue(slid > 0, "the random inputs slide sometimes");
        assertTrue(a.sameAs(b));
    }
}
