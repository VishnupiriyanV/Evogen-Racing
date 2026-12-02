package evogen.common.game.race;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RaceCodecTest {
    private static CarState car(int slot, int steps, int buttons) {
        CarState s = new CarState();
        s.reset(Tracks.NEON_LOOP, slot);
        for (int i = 0; i < steps; i++) CarSim.step(s, buttons, false, Tracks.NEON_LOOP);
        return s;
    }

    private static RemoteCar[] remotes(CarState... cars) {
        RemoteCar[] r = new RemoteCar[RaceCodec.MAX_PLAYERS];
        for (int i = 0; i < cars.length; i++) if (cars[i] != null) r[i] = new RemoteCar().set(cars[i]);
        return r;
    }

    private static ByteBuffer withTick(int tick, ByteBuffer body) {
        ByteBuffer b = ByteBuffer.allocate(4 + body.remaining());
        b.putInt(tick).put(body).flip();
        return b;
    }

    @Test void fullSnapshotRoundTripsAndOwnCarIsBitExact() {
        CarState own = car(0, 40, Buttons.THROTTLE | Buttons.LEFT);
        RemoteCar[] rs = remotes(own, car(1, 30, Buttons.THROTTLE), car(2, 10, Buttons.THROTTLE | Buttons.RIGHT));
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, RaceSnapshot.PHASE_RUNNING, 0, 65535, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(77, b), t -> null);
        assertEquals(77, s.serverTick());
        assertEquals(-1, s.baselineTick());
        assertEquals(65535, s.lastProcessed());
        assertTrue(s.own().sameAs(own));
        assertNull(s.remotes()[0], "own car is not repeated as a remote");
        assertTrue(s.remotes()[1].sameAs(rs[1]));
        assertTrue(s.remotes()[2].sameAs(rs[2]));
        assertNull(s.remotes()[3]);
    }

    @Test void inputBufferRoundTripsAndCostsOneByte() {
        CarState own = car(0, 20, Buttons.THROTTLE);
        RemoteCar[] rs = remotes(own, car(1, 20, Buttons.THROTTLE));
        ByteBuffer without = ByteBuffer.allocate(512), with = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(without, -1, 1, 0, 5, RaceCodec.FORMAT_QUANT, own, 0, rs, null, false, -1);
        RaceCodec.writeSnapshot(with, -1, 1, 0, 5, RaceCodec.FORMAT_QUANT, own, 0, rs, null, false, -1, 3);
        assertEquals(without.position() + 1, with.position(), "inputBuffer u8");
        for (int report : new int[] {0, 2, 3, 255}) {
            ByteBuffer b = ByteBuffer.allocate(512);
            RaceCodec.writeSnapshot(b, -1, 1, 0, 5, RaceCodec.FORMAT_QUANT, own, 0, rs, null, true, -1, report);
            b.flip();
            RaceSnapshot s = RaceCodec.read(withTick(4, b), x -> null);
            assertEquals(report, s.inputBuffer());
            assertTrue(s.drsEligible(), "the other own flags survive");
            assertTrue(s.remotes()[1].sameAs(rs[1]), "the remote cars still line up");
        }
        without.flip();
        assertEquals(RaceCodec.NO_INPUT_BUFFER, RaceCodec.read(withTick(4, without), x -> null).inputBuffer());
    }

    @Test void fullQuantisedSnapshotIs45BytesWithThreeRemotesOnTheWire() {
        CarState own = car(0, 5, Buttons.THROTTLE);
        RemoteCar[] rs = remotes(own, car(1, 5, 1), car(2, 5, 1), car(3, 5, 1));
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        // header 12 + gameId 1 + serverTick 4 + this body = 45 + 3 remote cars * 11
        assertEquals(45 + 3 * 11, 12 + 1 + 4 + b.position());
    }

    @Test void sixteenCarQuantisedSnapshotFitsOnePacket() {
        CarState[] cars = new CarState[RaceCodec.MAX_PLAYERS];
        for (int i = 0; i < cars.length; i++) cars[i] = car(i, 5, Buttons.THROTTLE);
        RemoteCar[] rs = remotes(cars);
        ByteBuffer b = ByteBuffer.allocate(2048);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, cars[0], 0, rs, null);
        int onWire = 12 + 1 + 4 + b.position();
        assertEquals(45 + 15 * 11, onWire);
        assertTrue(onWire <= evogen.common.net.Connection.MAX_PACKET, onWire + " bytes");
        b.clear();
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_NAIVE, cars[0], 0, rs, null);
        assertTrue(12 + 1 + 4 + b.position() <= evogen.common.net.Connection.MAX_PACKET, "naive format also fits");
        RaceSnapshot s = RaceCodec.read(withTick(9, ByteBuffer.wrap(java.util.Arrays.copyOf(b.array(), b.position()))), t -> null);
        for (int i = 1; i < cars.length; i++) assertNotNull(s.remotes()[i], "remote " + i);
    }

    @Test void deltaWithOnlyXChangedCostsIdMaskAndTwoBytes() {
        CarState own = car(0, 5, 1);
        CarState other = car(1, 20, Buttons.THROTTLE);
        RemoteCar[] base = remotes(own, other);
        RemoteCar[] cur = remotes(own, other);
        cur[1].qx += 7;
        ByteBuffer full = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(full, -1, 1, 0, 0, RaceCodec.FORMAT_QUANT, own, 0, cur, null);
        ByteBuffer delta = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(delta, 10, 1, 0, 0, RaceCodec.FORMAT_QUANT, own, 0, cur, base);
        int fixed = 4 + 1 + 2 + 2 + 1 + 17 + 1;
        assertEquals(fixed + 1 + 1 + 2, delta.position(), "id + mask + qx");
        assertEquals(fixed + 1 + 10, full.position());
        delta.flip();
        RaceSnapshot s = RaceCodec.read(withTick(12, delta), t -> t == 10 ? base : null);
        assertTrue(s.remotes()[1].sameAs(cur[1]));
        assertEquals(10, s.baselineTick());
    }

    @Test void slidingOwnCarCarriesItsSidewaysVelocityInTheExtension() {
        CarState own = car(0, 5, Buttons.THROTTLE);
        RemoteCar[] rs = remotes(own, car(1, 5, 1));
        ByteBuffer plain = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(plain, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        own.lat = -123_456;
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        assertEquals(plain.position() + 1 + RaceCodec.OWN_EXT_LEN, b.position(), "len byte + lat i32 at the end");
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(4, b), t -> null);
        assertEquals(-123_456, s.own().lat);
        assertTrue(s.own().sameAs(own));
        assertTrue(s.remotes()[1].sameAs(rs[1]));
        plain.flip();
        assertEquals(0, RaceCodec.read(withTick(4, plain), t -> null).own().lat, "no extension = not sliding");
    }

    @Test void damagedOwnCarCarriesItsDamageInTheExtension() {
        CarState own = car(0, 5, Buttons.THROTTLE);
        RemoteCar[] rs = remotes(own, car(1, 5, 1));
        ByteBuffer plain = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(plain, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        own.damage = 37;
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        assertEquals(plain.position() + 1 + RaceCodec.OWN_EXT_LEN_DAMAGE, b.position(), "len byte + lat i32 + damage u8");
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(4, b), t -> null);
        assertEquals(37, s.own().damage);
        assertTrue(s.own().sameAs(own));
        plain.flip();
        assertEquals(0, RaceCodec.read(withTick(4, plain), t -> null).own().damage, "no extension = undamaged");
    }

    @Test void damagedRemoteCarsAreFlaggedFromHalfDamage() {
        CarState c = car(1, 5, 1);
        c.damage = RemoteCar.DAMAGED_SHOWN - 1;
        assertFalse(new RemoteCar().set(c).damaged());
        c.damage = RemoteCar.DAMAGED_SHOWN;
        assertTrue(new RemoteCar().set(c).damaged());
    }

    @Test void trackEventCarriesTheDamageRule() {
        Track t = Tracks.MONZA.withDamage(true);
        assertEquals(RaceCodec.TRACK_DAMAGE, RaceCodec.trackFlags(t));
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeTrack(b, Tracks.idOf("monza"), t.laps, RaceCodec.trackFlags(t));
        b.flip();
        assertEquals(RaceCodec.EV_TRACK, b.get());
        assertTrue(RaceCodec.trackOf(RaceCodec.readTrack(b)).damage);
        assertEquals(ReplayFile.FLAG_DAMAGE, ReplayFile.rulesOf(t));
        assertEquals(0, RaceCodec.trackFlags(Tracks.MONZA), "no rule, no flags byte");
    }

    @Test void startEventRoundTrips() {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeStart(b, 5, RaceCodec.START_JUMPED, 150);
        b.flip();
        assertEquals(RaceCodec.EV_START, b.get());
        assertArrayEquals(new int[] {5, RaceCodec.START_JUMPED, 150}, RaceCodec.readStart(b));
    }

    @Test void ownExtensionCarriesTheTyreState() {
        CarState own = car(0, 5, Buttons.THROTTLE);
        own.compound = Tyres.HARD;
        own.wear = 123_456_789;
        own.pitStop = 40;
        own.pitFlags = CarState.PIT_REQUESTED;
        own.frontWing = 33;
        own.battery = 77_000;
        own.damage = 12;
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, RaceSnapshot.PHASE_RUNNING, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, remotes(own), null);
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(4, b), x -> null);
        assertEquals(Tyres.HARD, s.own().compound);
        assertEquals(123_456_789, s.own().wear);
        assertEquals(40, s.own().pitStop);
        assertEquals(CarState.PIT_REQUESTED, s.own().pitFlags);
        assertEquals(33, s.own().frontWing);
        assertEquals(77_000, s.own().battery);
        assertEquals(12, s.own().damage);
    }

    @Test void trackEventCarriesAWeatherChange() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeTrack(b, Tracks.idOf("spa"), 5, 0, 123_456, Track.WET);
        b.flip();
        assertEquals(RaceCodec.EV_TRACK, b.get());
        int[] info = RaceCodec.readTrack(b);
        assertEquals(123_456, info[3]);
        assertEquals(Track.WET, info[4]);
        assertFalse(RaceCodec.trackOf(info).wet(), "it starts dry");
        // the old layout reads as no change
        b.clear();
        RaceCodec.writeTrack(b, Tracks.idOf("spa"), 5);
        b.flip();
        b.get();
        assertEquals(-1, RaceCodec.readTrack(b)[3]);
    }

    @Test void longerExtensionFromANewerServerIsSkipped() {
        CarState own = car(0, 5, Buttons.THROTTLE);
        own.lat = 77;
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, remotes(own), null);
        int lenAt = b.position() - 1 - RaceCodec.OWN_EXT_LEN;
        b.put(lenAt, (byte) (RaceCodec.OWN_EXT_LEN + 3)).put((byte) 1).put((byte) 2).put((byte) 3);
        assertEquals(1 + RaceCodec.OWN_EXT_LEN + 3, b.position() - lenAt);
        b.flip();
        ByteBuffer in = withTick(4, b);
        RaceSnapshot s = RaceCodec.read(in, t -> null);
        assertEquals(77, s.own().lat);
        assertFalse(in.hasRemaining(), "unknown trailing fields are consumed");
    }

    @Test void deltaWithoutStoredBaselineIsUndecodable() {
        CarState own = car(0, 5, 1);
        RemoteCar[] rs = remotes(own, car(1, 5, 1));
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, 3, 1, 0, 0, RaceCodec.FORMAT_QUANT, own, 0, rs, rs);
        b.flip();
        assertNull(RaceCodec.read(withTick(5, b), t -> null));
    }

    @Test void naiveFormatDecodesWithinQuantisation() {
        CarState own = car(0, 5, 1);
        CarState other = car(2, 60, Buttons.THROTTLE | Buttons.LEFT);
        RemoteCar[] rs = remotes(own, null, other);
        rs[1] = null;
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 0, RaceCodec.FORMAT_NAIVE, own, 0, rs, null);
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(1, b), t -> null);
        RemoteCar r = s.remotes()[2];
        assertEquals(rs[2].qx, r.qx, 1);
        assertEquals(rs[2].qy, r.qy, 1);
        assertEquals(rs[2].qs, r.qs, 1);
        assertTrue(Math.abs(SnapshotHeading.diff(rs[2].qh, r.qh)) <= 1);
        assertEquals(rs[2].lap, r.lap);
    }

    @Test void floatBitsMatchTheJvm() {
        int[] fixed = {1, -1, 32, 30720, -30720, 12345, 65536, 1 << 20};
        for (int f : fixed) {
            int bits = RaceCodec.f32FromFixed(f, 5);
            assertEquals(f / 32f, Float.intBitsToFloat(bits), 1e-4, "value " + f);
            assertEquals(f, RaceCodec.fixedFromF32(bits, 5));
        }
    }

    @Test void lapEventRoundTripsUnsigned() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeLap(b, 3, 200, 40000, 0xFFFF);
        assertEquals(7, b.position());
        b.flip();
        assertEquals(RaceCodec.EV_LAP, b.get());
        assertArrayEquals(new int[] {3, 200, 40000, 0xFFFF}, RaceCodec.readLap(b));
    }

    @Test void analogInputKeepsTheBoxButton() {
        int pad = Buttons.analog(12, 0, -40, true) | Buttons.PIT;
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeInput(b, new int[] {7}, new int[] {pad}, 1);
        b.flip();
        int[] s = new int[1], bt = new int[1];
        assertEquals(1, RaceCodec.readInput(b, s, bt));
        assertEquals(pad, bt[0], "PIT survives the analog path");
    }

    @Test void flagEventRoundTrips() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeFlag(b, RaceCodec.FLAG_VSC, 1_000_000, 1_000_600, 11_400, 9_800);
        b.flip();
        assertEquals(RaceCodec.EV_FLAG, b.get());
        assertArrayEquals(new int[] {RaceCodec.FLAG_VSC, 1_000_000, 1_000_600, 11_400, 9_800}, RaceCodec.readFlag(b));
    }

    @Test void remotePositionsPastAnI16ReadUnsigned() {
        CarState far = car(1, 0, 0);
        far.x = 11_000 << 16;   // 44000 quarter pixels: above 32767
        far.y = 9_000 << 16;
        CarState own = car(0, 0, 0);
        RemoteCar[] rs = remotes(own, far);
        ByteBuffer b = ByteBuffer.allocate(512);
        RaceCodec.writeSnapshot(b, -1, RaceSnapshot.PHASE_RUNNING, 0, 3, RaceCodec.FORMAT_QUANT, own, 0, rs, null);
        b.flip();
        RaceSnapshot s = RaceCodec.read(withTick(4, b), x -> null);
        assertTrue(s.remotes()[1].sameAs(rs[1]));
        assertEquals(44_000, s.remotes()[1].qx);
    }

    @Test void inputRoundTripsNewestFirst() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeInput(b, new int[] {65535, 65534, 65533}, new int[] {1, 5, 31}, 3);
        b.flip();
        int[] s = new int[3], bt = new int[3];
        assertEquals(3, RaceCodec.readInput(b, s, bt));
        assertArrayEquals(new int[] {65535, 65534, 65533}, s);
        assertArrayEquals(new int[] {1, 5, 31}, bt);
        assertEquals(0, RaceCodec.readInput(ByteBuffer.wrap(new byte[] {9}), s, bt));
    }

    @Test void keyboardInputsKeepTheirThreeByteLayout() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeInput(b, new int[] {0x1234}, new int[] {Buttons.THROTTLE | Buttons.LEFT}, 1);
        assertArrayEquals(new byte[] {1, 0x12, 0x34, 5}, java.util.Arrays.copyOf(b.array(), b.position()));
    }

    @Test void analogInputsCarryTheirLevels() {
        int a = Buttons.analog(9, 0, -100, true), k = Buttons.BRAKE, c = Buttons.analog(0, 15, 127, false);
        ByteBuffer b = ByteBuffer.allocate(32);
        RaceCodec.writeInput(b, new int[] {7, 6, 5}, new int[] {a, k, c}, 3);
        assertEquals(1 + 5 + 3 + 5, b.position(), "an analog entry adds levels u8 + steer s8");
        byte[] wire = java.util.Arrays.copyOf(b.array(), b.position());
        assertArrayEquals(new byte[] {(byte) 0x90, (byte) -100}, java.util.Arrays.copyOfRange(wire, 4, 6), "levels then steer");
        b.flip();
        int[] s = new int[3], bt = new int[3];
        assertEquals(3, RaceCodec.readInput(b, s, bt));
        assertArrayEquals(new int[] {7, 6, 5}, s);
        assertArrayEquals(new int[] {a, k, c}, bt);
    }

    @Test void eightAnalogInputsFitTheLargestBody() {
        ByteBuffer b = ByteBuffer.allocate(RaceCodec.MAX_INPUT_BODY);
        b.put((byte) 2);
        int[] seqs = new int[RaceCodec.MAX_INPUTS], in = new int[RaceCodec.MAX_INPUTS];
        for (int i = 0; i < in.length; i++) in[i] = Buttons.analog(i, 15 - i, -127 + 30 * i, i % 2 == 0);
        RaceCodec.writeInput(b, seqs, in, in.length);
        assertEquals(RaceCodec.MAX_INPUT_BODY, b.position());
    }

    @Test void truncatedAnalogInputIsRejected() {
        ByteBuffer b = ByteBuffer.allocate(16);
        RaceCodec.writeInput(b, new int[] {1}, new int[] {Buttons.analog(3, 0, 0, false)}, 1);
        byte[] cut = java.util.Arrays.copyOf(b.array(), b.position() - 1);
        assertEquals(0, RaceCodec.readInput(ByteBuffer.wrap(cut), new int[1], new int[1]));
    }

    private static final class SnapshotHeading {
        static int diff(int a, int b) { return ((a - b + 128) & 255) - 128; }
    }

    @Test void eliminatedEventRoundTrip() {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(8);
        RaceCodec.writeEliminated(b, 15, 200, 16);
        b.flip();
        assertEquals(RaceCodec.EV_ELIMINATED, b.get());
        assertArrayEquals(new int[] {15, 200, 16}, RaceCodec.readEliminated(b));
        assertFalse(b.hasRemaining());
        b.clear();
        RaceCodec.writeEliminated(b, 1, 2, 3);
        assertArrayEquals(new byte[] {5, 1, 2, 3}, java.util.Arrays.copyOf(b.array(), b.position()), "golden bytes");
    }
}
