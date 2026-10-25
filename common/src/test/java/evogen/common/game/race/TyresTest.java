package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** E-GAME-4: tyre wear, the pit lane and the pit stop. */
class TyresTest {
    private static final Track MONZA = Tracks.MONZA.withTyres();

    private static CarState inBox(Track t) {
        CarState s = new CarState();
        s.reset(t, 0);
        s.x = t.pitBoxX << 16;
        s.y = t.pitBoxY << 16;
        return s;
    }

    @Test void withoutTyresNothingWears() {
        CarState s = new CarState();
        s.reset(Tracks.MONZA, 0);
        for (int i = 0; i < 300; i++) CarSim.step(s, Buttons.THROTTLE, false, Tracks.MONZA);
        assertEquals(0, s.tyreWear);
        assertFalse(Tracks.MONZA.tyres);
        assertEquals(0, Tracks.MONZA.pitXs.length, "no pit lane without tyres");
    }

    @Test void drivingWearsTheTyresAndSlidingWearsThemFaster() {
        CarState straight = new CarState(), sliding = new CarState();
        straight.reset(MONZA, 0);
        sliding.reset(MONZA, 0);
        for (int i = 0; i < 60; i++) {
            CarSim.step(straight, Buttons.THROTTLE, false, MONZA);
            CarSim.step(sliding, Buttons.THROTTLE | (i > 30 ? Buttons.LEFT : 0), false, MONZA);
        }
        assertTrue(straight.tyreWear > 0, "wear " + straight.tyreWear);
        assertTrue(sliding.tyreWear > straight.tyreWear, sliding.tyreWear + " vs " + straight.tyreWear);
    }

    @Test void wornTyresHaveLessGripAndTraction() {
        int fresh = CarSim.gripOf(MONZA, true, 0), worn = CarSim.gripOf(MONZA, true, CarSim.WEAR_MAX);
        assertEquals(CarSim.GRIP, fresh);
        assertEquals(CarSim.GRIP * 4 / 10, worn, 2, "60 % of the grip is gone");
        CarState a = new CarState(), b = new CarState();
        a.reset(MONZA, 0);
        b.reset(MONZA, 0);
        b.tyreWear = CarSim.WEAR_MAX;
        CarSim.step(a, Buttons.THROTTLE, false, MONZA);
        CarSim.step(b, Buttons.THROTTLE, false, MONZA);
        assertEquals(CarSim.ACCEL, a.speed);
        assertEquals(CarSim.ACCEL / 2, b.speed, 1, "worn tyres: half the traction");
    }

    @Test void wearIsCapped() {
        CarState s = new CarState();
        s.reset(MONZA, 0);
        s.tyreWear = CarSim.WEAR_MAX - 1;
        s.speed = CarSim.MAX_SPEED;
        CarSim.step(s, Buttons.THROTTLE, false, MONZA);
        assertEquals(CarSim.WEAR_MAX, s.tyreWear);
    }

    @Test void threeSecondsStillInTheBoxFitNewTyres() {
        CarState s = inBox(MONZA);
        s.tyreWear = 40_000;
        for (int i = 1; i < CarSim.PIT_STOP_TICKS; i++) {
            CarSim.step(s, 0, false, MONZA);
            assertEquals(i, s.pitTicks);
            assertEquals(40_000, s.tyreWear, "not yet");
        }
        CarSim.step(s, 0, false, MONZA);
        assertEquals(0, s.tyreWear, "new tyres after " + CarSim.PIT_STOP_TICKS + " ticks");
        assertEquals(0, s.pitTicks);
    }

    @Test void movingRestartsTheStopAndOutsideTheBoxNothingHappens() {
        CarState s = inBox(MONZA);
        s.tyreWear = 40_000;
        for (int i = 0; i < 60; i++) CarSim.step(s, 0, false, MONZA);
        assertEquals(60, s.pitTicks);
        CarSim.step(s, Buttons.THROTTLE, false, MONZA);
        assertEquals(0, s.pitTicks, "driving off early loses the stop");
        assertTrue(s.tyreWear >= 40_000);

        CarState out = new CarState();
        out.reset(MONZA, 0);
        out.tyreWear = 40_000;
        for (int i = 0; i < 120; i++) CarSim.step(out, 0, false, MONZA);
        assertEquals(40_000, out.tyreWear, "standing on the grid is not a pit stop");
    }

    @Test void pitLaneHasASpeedLimit() {
        Track t = MONZA;
        int mid = t.pitXs.length / 2;
        CarState s = new CarState();
        s.reset(t, 0);
        s.x = t.pitXs[mid] << 16;
        s.y = t.pitYs[mid] << 16;
        assertTrue(t.inPitLane(t.pitXs[mid], t.pitYs[mid]));
        s.speed = CarSim.MAX_SPEED;
        for (int i = 0; i < 10; i++) CarSim.step(s, Buttons.THROTTLE, false, t);
        assertTrue(s.speed <= CarSim.PIT_MAX_SPEED + CarSim.ACCEL, "slowed to the limit: " + s.speed);
    }

    @Test void stateWithTyresReplaysExactlyAndHashes() {
        int[] in = CarSimTest.inputs(5, 300);
        CarState a = new CarState(), b = new CarState();
        a.reset(MONZA, 0);
        b.reset(MONZA, 0);
        for (int i = 0; i < 200; i++) CarSim.step(a, in[i], false, MONZA);
        b.copyFrom(a);
        assertEquals(a.hash(), b.hash());
        for (int i = 200; i < 300; i++) {
            CarSim.step(a, in[i], false, MONZA);
            CarSim.step(b, in[i], false, MONZA);
        }
        assertTrue(a.sameAs(b));
        CarState c = new CarState();
        c.copyFrom(a);
        c.tyreWear++;
        assertNotEquals(a.hash(), c.hash());
    }

    @Test void ownCarTyreFieldsRoundTrip() {
        CarState own = new CarState();
        own.reset(MONZA, 0);
        own.tyreWear = 65_000;
        own.pitTicks = 89;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(256);
        b.putInt(42);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 0, RaceCodec.FORMAT_QUANT, own, 0, new RemoteCar[RaceCodec.MAX_PLAYERS], null);
        b.flip();
        RaceSnapshot s = RaceCodec.read(b, t -> null);
        assertEquals(65_000, s.own().tyreWear);
        assertEquals(89, s.own().pitTicks);
        assertTrue(s.own().sameAs(own));
    }

    @Test void trackEventCarriesTheTyresFlag() {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(8);
        RaceCodec.writeTrack(b, 1, 5, RaceCodec.TRACK_TYRES);
        b.flip();
        assertEquals(RaceCodec.EV_TRACK, b.get());
        Track t = RaceCodec.trackOf(RaceCodec.readTrack(b));
        assertTrue(t.tyres);
        assertEquals(5, t.laps);
        assertArrayEquals(MONZA.pitXs, t.pitXs, "client builds the same pit lane");
        java.nio.ByteBuffer old = java.nio.ByteBuffer.wrap(new byte[] {(byte) RaceCodec.EV_TRACK, 1, 3});
        old.get();
        assertFalse(RaceCodec.trackOf(RaceCodec.readTrack(old)).tyres, "no flags byte = no tyres");
    }
}
