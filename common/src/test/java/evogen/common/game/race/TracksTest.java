package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TracksTest {
    /** The built-ins plus every custom circuit shipped in the repo's tracks/ folder (E-GAME-6): same rules. */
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
            while (!s.finished && ticks < 30 * 300) {
                double px = s.x / 65536.0, py = s.y / 65536.0;
                double tx = t.xs[target], ty = t.ys[target];
                if (Math.hypot(tx - px, ty - py) < 45) {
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
    private static final int SLIDE_LIFT = 3 << 15;

    static int pedals(Track t, CarState s, int target, double heading) {
        int far = (target + Math.max(3, 120 * t.xs.length / 2400)) % t.xs.length;
        double fx = t.xs[far] - s.x / 65536.0, fy = t.ys[far] - s.y / 65536.0;
        double want = Math.atan2(fy, fx);
        double bend = Math.abs(Math.atan2(Math.sin(want - heading), Math.cos(want - heading)));
        double speed = s.speed / 65536.0;
        if (Math.abs(s.lat) > SLIDE_LIFT) return Buttons.BRAKE;   // sliding hard: lift and brake until the tyres bite
        double limit = bend > 0.8 ? 2.6 : bend > 0.5 ? 3.4 : bend > 0.3 ? 4.6 : 9;
        if (speed > limit + 0.2) return Buttons.BRAKE;
        return Buttons.THROTTLE;
    }

    @Test void gripLimitMakesBrakingNecessary() {
        Track t = Tracks.MONZA;
        CarState s = new CarState();
        s.reset(t, 0);
        int target = 1, ticks = 0, offTrack = 0;
        while (!s.finished && ticks < 30 * 300) {
            double px = s.x / 65536.0, py = s.y / 65536.0;
            if (Math.hypot(t.xs[target] - px, t.ys[target] - py) < 45) target = (target + 1) % t.xs.length;
            double want = Math.atan2(t.ys[target] - py, t.xs[target] - px);
            double have = s.heading / 65536.0 * 2 * Math.PI;
            double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
            int b = Buttons.THROTTLE | (err > 0.06 ? Buttons.LEFT : err < -0.06 ? Buttons.RIGHT : 0);
            CarSim.step(s, b, false, t);
            if (!t.isOnTrack(s.x >> 16, s.y >> 16)) offTrack++;
            ticks++;
        }
        // grip 0.25 (2026-10-26): flat out you still run wide for over a second (57 ticks on this lap)
        assertTrue(offTrack > 30, "without braking you end up on the grass: " + offTrack + " ticks");
    }

    @Test void collisionsPushCarsApartAndSlowThem() {
        Track t = Tracks.MONZA;
        CarState a = new CarState(), b = new CarState();
        a.reset(t, 0);
        b.reset(t, 0);
        b.x += 5 << 16;
        a.speed = b.speed = 4 << 16;
        int mask = CarCollisions.resolve(new CarState[] {a, b, null, null}, t);
        assertEquals(0b11, mask);
        assertFalse(CarCollisions.overlap(a, b), "pushed apart");
        assertEquals((4 << 16) * 15 / 16, a.speed);
        assertEquals(0, CarCollisions.resolve(new CarState[] {a, b}, t), "already apart");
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

    @Test void everyTrackGetsAPitLaneThatCannotBeUsedAsAShortcut() {
        for (Track base : everyTrack()) {
            Track t = base.withTyres();
            int m = t.pitXs.length;
            assertTrue(m >= 10, t.name + " pit lane has " + m + " points");
            assertTrue(t.isOnRoad(t.pitXs[0], t.pitYs[0]) && t.isOnRoad(t.pitXs[m - 1], t.pitYs[m - 1]),
                    t.name + ": the lane leaves and rejoins the road");
            assertEquals(PitLane.STALLS, t.pitStallX.length);
            for (int k = 0; k < PitLane.STALLS; k++) {
                assertTrue(t.inPitLane(t.pitStallX[k], t.pitStallY[k]), t.name + ": stall " + k + " is in the lane, off the road");
                assertTrue(t.inPitBox(t.pitStallX[k], t.pitStallY[k]));
            }
            assertFalse(base.isOnTrack(t.pitBoxX, t.pitBoxY), t.name + ": without tyres the lane does not exist");
            boolean passesLine = false;
            for (int k = 0; k < m; k++) {
                assertTrue(t.pitXs[k] > PitLane.HALF_WIDTH && t.pitXs[k] < t.worldW - PitLane.HALF_WIDTH, t.name + " fits");
                assertTrue(t.pitYs[k] > PitLane.HALF_WIDTH && t.pitYs[k] < t.worldH - PitLane.HALF_WIDTH, t.name + " fits");
                if (t.inCheckpoint(0, t.pitXs[k], t.pitYs[k])) passesLine = true;
                // every lane point is next to the straight: within the lane offset of the road's centreline
                int seg = t.nearestSegment(t.pitXs[k], t.pitYs[k]), j = (seg + 1) % t.xs.length;
                long d2 = Track.distSqToSegment(t.pitXs[k], t.pitYs[k], t.xs[seg], t.ys[seg], t.xs[j], t.ys[j]);
                assertTrue(d2 <= (long) (PitLane.OFFSET + 2) * (PitLane.OFFSET + 2), t.name + " lane point " + k + " strays");
            }
            assertTrue(passesLine, t.name + ": a pitting car still crosses the finish line");
            for (int s = 0; s < t.startX.length; s++) {
                for (int k = 0; k < PitLane.STALLS; k++) {
                    long dx = t.startX[s] - t.pitStallX[k], dy = t.startY[s] - t.pitStallY[k];
                    assertTrue(dx * dx + dy * dy > 4L * CarCollisions.RADIUS * CarCollisions.RADIUS, t.name + ": stall " + k + " clear of slot " + s);
                }
            }
        }
    }

    @Test void isqrtIsExact() {
        for (long v : new long[] {0, 1, 2, 3, 4, 15, 16, 17, 1L << 40, (1L << 40) + 12345, Long.MAX_VALUE / 4}) {
            long r = CarCollisions.isqrt(v);
            assertTrue(r * r <= v && (r + 1) * (r + 1) > v, "isqrt(" + v + ")");
        }
    }
}
