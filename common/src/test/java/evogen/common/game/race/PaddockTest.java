package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PaddockTest {
    @Test void everyCircuitHasAGarageForEveryGridSlot() {
        for (Track base : TracksTest.everyTrack()) {
            Track t = base.withPaddock();
            assertTrue(t.hasPaddock(), base.name + " has room for the paddock");
            assertSame(t, t.withPaddock());
            assertEquals(Tracks.GRID_SLOTS, t.startX.length, t.name);
            assertEquals(Tracks.GRID_SLOTS / Paddock.CARS_PER_GARAGE, t.garageXs.length, t.name);
            CarState[] cars = new CarState[Tracks.GRID_SLOTS];
            for (int s = 0; s < cars.length; s++) {
                assertTrue(t.inPaddock(t.startX[s], t.startY[s]), t.name + " slot " + s + " is in the paddock");
                assertFalse(t.isOnRoad(t.startX[s], t.startY[s]), t.name + " slot " + s + " is off the road");
                cars[s] = new CarState();
                cars[s].reset(t, s);
                CarState held = new CarState();
                held.copyFrom(cars[s]);
                assertFalse(CarSim.barrier(held, t), t.name + " slot " + s + " is not held by a barrier");
                for (int o = 0; o < s; o++) assertFalse(CarCollisions.overlap(cars[o], cars[s]), t.name + " slots " + o + " and " + s);
                // the car starts in its garage, nose to the pit lane: driving straight on, the pit wall stops it
                CarState out = new CarState();
                out.copyFrom(cars[s]);
                for (int k = 0; k < 90; k++) CarSim.step(out, Buttons.THROTTLE, false, t);
                if (t.pitWallSpan(out.x >> 16, out.y >> 16)) {
                    assertFalse(t.isOnRoad(out.x >> 16, out.y >> 16), t.name + " slot " + s + " drove through the pit wall");
                }
            }
            assertFalse(base.hasPaddock(), "races keep the plain track");
        }
    }

    @Test void theBarrierStillHoldsCarsBeyondTheGarages() {
        Track t = Tracks.MONZA.withPaddock();
        CarState s = new CarState();
        s.reset(t, 0);
        s.heading = (s.heading + 32768) & 0xFFFF;   // reverse into the back wall
        for (int i = 0; i < 90; i++) CarSim.step(s, Buttons.THROTTLE, false, t);
        assertTrue(t.inPaddock(s.x >> 16, s.y >> 16), "stopped by the garage's back wall");
    }

    @Test void paddockIsTarmacOnlyInQualifying() {
        Track race = Tracks.MONZA, quali = race.withPaddock();
        int x = quali.startX[1], y = quali.startY[1];
        assertNotEquals(race.startHeading, quali.startHeadingOf(1), "garage cars face the pit lane");
        assertTrue(quali.isOnTrack(x, y));
        assertFalse(race.isOnTrack(x, y), "in a race the strip is run-off");
    }

    @Test void thePitWallHoldsCarsOnTheTrackSide() {
        for (Track base : TracksTest.everyTrack()) {
            Track t = base.withPaddock();
            if (!t.hasPaddock()) continue;
            int mid = t.paddockXs.length / 2;
            // a car on the road beside the middle of the garage row, steering hard towards the lane
            int seg = t.nearestSegment(t.paddockXs[mid], t.paddockYs[mid]);
            CarState s = new CarState();
            s.x = t.xs[seg] << 16;
            s.y = t.ys[seg] << 16;
            long dx = t.paddockXs[mid] - t.xs[seg], dy = t.paddockYs[mid] - t.ys[seg];
            for (int k = 0; k < 120; k++) {
                s.heading = (int) Math.round(Math.atan2(dy, dx) / (2 * Math.PI) * 65536) & 0xFFFF;
                CarSim.step(s, Buttons.THROTTLE, false, t);
            }
            long[] c = new long[2];
            t.nearestCentrelinePoint(s.x, s.y, c);
            double off = Math.hypot(s.x - c[0], s.y - c[1]) / 65536.0;
            assertTrue(off <= t.halfWidth + Paddock.PIT_WALL, t.name + " car went " + off + " px out, through the pit wall");
        }
    }

    @Test void carsDriveOutOfThePaddockAndSetALap() {
        for (Track base : TracksTest.everyTrack()) {
            Track t = base.withPaddock().withLaps(1);
            for (int slot : new int[] {0, Tracks.GRID_SLOTS - 1}) {
                CarState s = new CarState();
                s.reset(t, slot);
                // the garages are beside the start straight (the segment nearest a garage can be another part of the lap)
                int target = t.nearestSegment(t.cpX[0], t.cpY[0]) + 1, ticks = 0;
                target %= t.xs.length;
                while (!s.finished && ticks < 30 * 300) {
                    double px = s.x / 65536.0, py = s.y / 65536.0;
                    if (Math.hypot(t.xs[target] - px, t.ys[target] - py) < 45) target = (target + 1) % t.xs.length;
                    // the pit lane's autopilot can carry the car past points far from it: skip any already behind
                    for (int guard = 0; guard < 4; guard++) {
                        int nx = (target + 1) % t.xs.length;
                        double dx = t.xs[nx] - t.xs[target], dy = t.ys[nx] - t.ys[target];
                        if ((t.xs[target] - px) * dx + (t.ys[target] - py) * dy >= 0) break;
                        target = nx;
                    }
                    double want = Math.atan2(t.ys[target] - py, t.xs[target] - px);
                    double have = s.heading / 65536.0 * 2 * Math.PI;
                    double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
                    int b = err > 0.06 ? Buttons.LEFT : err < -0.06 ? Buttons.RIGHT : 0;
                    CarSim.step(s, b | TracksTest.pedals(t, s, target, have), false, t);
                    ticks++;
                }
                assertTrue(s.finished, t.name + " from garage " + slot);
            }
        }
    }

    @Test void trackEventAndReplayCarryThePaddock() {
        Track quali = Tracks.SPA.withPaddock();
        int flags = RaceCodec.trackFlags(quali);
        assertTrue(RaceCodec.trackOf(new int[] {Tracks.idOf("spa"), quali.laps, flags}).hasPaddock());
        assertFalse(RaceCodec.trackOf(new int[] {Tracks.idOf("spa"), quali.laps, 0}).hasPaddock());
        assertNotEquals(0, ReplayFile.rulesOf(quali) & ReplayFile.FLAG_PADDOCK);
    }
}
