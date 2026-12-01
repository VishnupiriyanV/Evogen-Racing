package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TracksTest {
    /** The built-ins plus every custom circuit shipped in the repo's tracks/ folder: same rules. */
    static Track[] everyTrack() {
        java.util.List<Track> all = new java.util.ArrayList<>(java.util.List.of(Tracks.ALL));
        java.nio.file.Path dir = java.nio.file.Path.of("..", "tracks");
        try (var files = java.nio.file.Files.list(dir)) {
            for (var f : files.filter(p -> p.toString().endsWith(TrackFile.EXTENSION)).sorted().toList()) {
                all.add(TrackFile.build(TrackFile.parse(java.nio.file.Files.readString(f))));
            }
        } catch (java.io.IOException e) {
            throw new AssertionError("cannot read " + dir.toAbsolutePath(), e);
        }
        assertTrue(all.size() > Tracks.ALL.length, "tracks/ ships at least one custom circuit");
        return all.toArray(new Track[0]);
    }

    @Test void noShortcutsBetweenRoadSegments() {
        for (Track t : everyTrack()) {
            int n = t.xs.length;
            long minGap = 2L * t.halfWidth + 8;
            double[] at = new double[n + 1];
            for (int i = 0; i < n; i++) at[i + 1] = at[i] + Math.hypot(t.xs[(i + 1) % n] - t.xs[i], t.ys[(i + 1) % n] - t.ys[i]);
            double loop = at[n];
            for (int i = 0; i < n; i++) {
                for (int j = i + 2; j < n; j++) {
                    double along = Math.min(at[j] - at[i + 1], loop - (at[j + 1] - at[i]));
                    if (along < 4.0 * t.halfWidth) continue;
                    int i2 = (i + 1) % n, j2 = (j + 1) % n;
                    long d2 = Math.min(Math.min(
                            Track.distSqToSegment(t.xs[i], t.ys[i], t.xs[j], t.ys[j], t.xs[j2], t.ys[j2]),
                            Track.distSqToSegment(t.xs[i2], t.ys[i2], t.xs[j], t.ys[j], t.xs[j2], t.ys[j2])),
                            Math.min(Track.distSqToSegment(t.xs[j], t.ys[j], t.xs[i], t.ys[i], t.xs[i2], t.ys[i2]),
                                    Track.distSqToSegment(t.xs[j2], t.ys[j2], t.xs[i], t.ys[i], t.xs[i2], t.ys[i2])));
                    assertTrue(d2 >= minGap * minGap, t.name + ": segments " + i + " and " + j + " are only "
                            + Math.sqrt(d2) + " px apart");
                }
            }
        }
    }

    @Test void startSlotsAndCheckpointsAreOnTheRoad() {
        for (Track t : everyTrack()) {
            assertEquals(Tracks.GRID_SLOTS, t.startX.length, t.name + " grid size");
            for (int s = 0; s < Tracks.GRID_SLOTS; s++) {
                assertTrue(t.isOnTrack(t.startX[s], t.startY[s]), t.name + " slot " + s);
                for (int o = 0; o < s; o++) {
                    long dx = t.startX[s] - t.startX[o], dy = t.startY[s] - t.startY[o];
                    assertTrue(dx * dx + dy * dy >= 4L * CarCollisions.RADIUS * CarCollisions.RADIUS,
                            t.name + " slots " + o + " and " + s + " overlap");
                }
            }
            for (int c = 0; c < t.checkpointCount(); c++) assertTrue(t.isOnTrack(t.cpX[c], t.cpY[c]), t.name + " cp " + c);
            for (int x : t.xs) assertTrue(x > t.halfWidth && x < t.worldW - t.halfWidth, t.name + " fits");
            for (int y : t.ys) assertTrue(y > t.halfWidth && y < t.worldH - t.halfWidth, t.name + " fits");
        }
    }

    @Test void autopilotFinishesEveryTrack() {
        for (Track t : everyTrack()) {
            CarState s = new CarState();
            s.reset(t, 0);
            int target = 1, ticks = 0;
            while (!s.finished && ticks < 30 * 900) {
                double px = s.x / 65536.0, py = s.y / 65536.0;
                double tx = t.xs[target], ty = t.ys[target];
                if (Math.hypot(tx - px, ty - py) < 45 * SCALE) {
                    target = (target + 1) % t.xs.length;
                    tx = t.xs[target];
                    ty = t.ys[target];
                }
                double want = Math.atan2(ty - py, tx - px);
                double have = s.heading / 65536.0 * 2 * Math.PI;
                double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
                int b = 0;
                if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
                b |= pedals(t, s, target, have);
                CarSim.step(s, b, false, t);
                ticks++;
            }
            System.out.printf("  %s: finished=%b in %.1f s%n", t.name, s.finished, ticks / 30.0);
            assertTrue(s.finished, t.name + " should be finishable");
        }
    }

    /** Sideways speed (Q16.16 px/tick) above which the test autopilot stops pushing. */
    private static final int SLIDE_LIFT = (3 << 15) * CarSim.SCALE_NUM / CarSim.SCALE_DEN;
    /** The sim's speed scale (real-scale circuits): the test autopilot's speeds and distances are its old ones times this. */
    static final double SCALE = CarSim.SCALE_NUM / (double) CarSim.SCALE_DEN;

    static int pedals(Track t, CarState s, int target, double heading) {
        int far = (target + Math.max(3, 120 * t.xs.length / 2400)) % t.xs.length;
        double fx = t.xs[far] - s.x / 65536.0, fy = t.ys[far] - s.y / 65536.0;
        double want = Math.atan2(fy, fx);
        double bend = Math.abs(Math.atan2(Math.sin(want - heading), Math.cos(want - heading)));
        double speed = s.speed / 65536.0;
        if (Math.abs(s.lat) > SLIDE_LIFT) return Buttons.BRAKE;   // sliding hard: lift and brake until the tyres bite
        double limit = SCALE * (bend > 0.8 ? 2.6 : bend > 0.5 ? 3.4 : bend > 0.3 ? 4.6 : 9);
        if (speed > limit + 0.2 * SCALE) return Buttons.BRAKE;
        return Buttons.THROTTLE;
    }

    @Test void fullLockAtTopSpeedStillSlides() {
        // grip 0.35 (0.25 felt too slippery): the car holds every normal line, but full lock
        // at top speed asks for 6 px/tick x 0.07 rad = 0.42 px/tick^2 sideways and the car slides wide
        Track t = Tracks.MONZA;
        CarState s = new CarState();
        s.reset(t, 0);
        for (int i = 0; i < 60; i++) CarSim.step(s, Buttons.THROTTLE, false, t);
        assertEquals(CarSim.MAX_SPEED, s.speed);
        CarSim.step(s, Buttons.THROTTLE | Buttons.LEFT, false, t);
        assertTrue(Math.abs(s.lat) > 0, "full lock at top speed slides");
        CarState gentle = new CarState();
        gentle.reset(t, 0);
        for (int i = 0; i < 60; i++) CarSim.step(gentle, Buttons.THROTTLE, false, t);
        gentle.speed = 4 << 16;
        CarSim.step(gentle, Buttons.THROTTLE | Buttons.LEFT, false, t);
        assertEquals(0, gentle.lat, "at 4 px/tick full lock holds its line");
    }

    @Test void collisionsPushCarsApart() {
        Track t = Tracks.MONZA;
        CarState a = new CarState(), b = new CarState();
        a.reset(t, 0);
        b.reset(t, 0);
        b.x += 5 << 16;
        a.speed = b.speed = 4 << 16;
        int mask = CarCollisions.resolve(new CarState[] {a, b, null, null}, t);
        assertEquals(0b11, mask);
        assertFalse(CarCollisions.overlap(a, b), "pushed apart");
        assertEquals(0, CarCollisions.resolve(new CarState[] {a, b}, t), "already apart");
    }

    /** Two cars side by side, b's centre {@code gap} px to a's left, b moving towards a at {@code inward} px/tick. */
    private static CarState[] sideBySide(int gap, int inward) {
        Track t = Tracks.MONZA;
        CarState a = new CarState(), b = new CarState();
        a.reset(t, 0);
        b.copyFrom(a);
        b.x -= (int) (((long) evogen.common.math.FixedTrig.sin(a.heading) * gap));
        b.y += (int) (((long) evogen.common.math.FixedTrig.cos(a.heading) * gap));
        a.speed = b.speed = 5 << 16;
        b.lat = -(inward << 16);
        return new CarState[] {a, b};
    }

    @Test void wheelToWheelContactNudgesSidewaysAndKeepsSpeed() {
        CarState[] c = sideBySide(11, 1);
        CarCollisions.resolve(c, Tracks.MONZA);
        assertTrue(c[0].speed > (5 << 16) * 63 / 64, "a keeps its pace: " + c[0].speed);
        assertTrue(c[1].speed > (5 << 16) * 63 / 64, "b keeps its pace: " + c[1].speed);
        assertTrue(c[0].lat < 0, "a is nudged away (to its right)");
        assertTrue(c[1].lat > -(1 << 16) / 2, "b's push into a is mostly gone: " + c[1].lat);
    }

    @Test void aRearEndHitGivesSpeedToTheCarAhead() {
        Track t = Tracks.MONZA;
        CarState front = new CarState(), back = new CarState();
        front.reset(t, 0);
        back.copyFrom(front);
        back.x -= (int) (((long) evogen.common.math.FixedTrig.cos(front.heading) * 28));
        back.y -= (int) (((long) evogen.common.math.FixedTrig.sin(front.heading) * 28));
        front.speed = 3 << 16;
        back.speed = 5 << 16;
        CarCollisions.resolve(new CarState[] {front, back}, t);
        assertTrue(front.speed > 3 << 16 && back.speed < 5 << 16, front.speed + " / " + back.speed);
        assertTrue(front.speed + back.speed > (8 << 16) * 63 / 64, "momentum kept");
    }

    @Test void carsCollideNoseToTailWhereTheBodiesMeet() {
        Track t = Tracks.MONZA;
        CarState a = new CarState(), b = new CarState();
        a.reset(t, 0);
        b.copyFrom(a);
        int back = 26;                                             // 26 px apart along the heading: bodies (30 px) overlap
        b.x -= (int) (((long) evogen.common.math.FixedTrig.cos(a.heading) * back));
        b.y -= (int) (((long) evogen.common.math.FixedTrig.sin(a.heading) * back));
        assertTrue(CarCollisions.overlap(a, b), "a 22 px circle would have missed this rear-end hit");
        CarCollisions.resolve(new CarState[] {a, b}, t);
        assertFalse(CarCollisions.overlap(a, b));
        b.copyFrom(a);
        int side = 13;                                             // side by side, 13 px apart: no contact (12 px wide)
        b.x -= (int) (((long) evogen.common.math.FixedTrig.sin(a.heading) * side));
        b.y += (int) (((long) evogen.common.math.FixedTrig.cos(a.heading) * side));
        assertFalse(CarCollisions.overlap(a, b));
    }

    @Test void drsZonesLieOnStraightsAndOpenTheFlap() {
        for (Track t : everyTrack()) {
            assertTrue(t.drsFrom.length > 0, t.name + " has a DRS zone");
            for (int z = 0; z < t.drsFrom.length; z++) {
                int span = Math.floorMod(t.drsTo[z] - t.drsFrom[z], t.xs.length);
                int seg = (t.drsFrom[z] + span / 2) % t.xs.length;
                int x = (t.xs[seg] + t.xs[(seg + 1) % t.xs.length]) / 2, y = (t.ys[seg] + t.ys[(seg + 1) % t.ys.length]) / 2;
                assertEquals(z, t.drsZoneAt(x, y), t.name + " zone " + z);
            }
        }
        Track t = Tracks.MONZA;
        CarState s = new CarState();
        s.reset(t, 0);
        for (int i = 0; i < 60; i++) CarSim.step(s, Buttons.THROTTLE | Buttons.ACTION, false, t, true);
        assertTrue(s.drsOpen);
        assertTrue(s.speed > CarSim.MAX_SPEED, "DRS raises the top speed");
        CarSim.step(s, Buttons.THROTTLE, false, t, false);
        assertFalse(s.drsOpen, "leaving the allowance closes the flap");
    }

    @Test void isqrtIsExact() {
        for (long v : new long[] {0, 1, 2, 3, 4, 15, 16, 17, 1L << 40, (1L << 40) + 12345, Long.MAX_VALUE / 4}) {
            long r = CarCollisions.isqrt(v);
            assertTrue(r * r <= v && (r + 1) * (r + 1) > v, "isqrt(" + v + ")");
        }
    }
}
