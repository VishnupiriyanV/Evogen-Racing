package party.common.game.hunt;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import party.common.game.race.RaceCodec;
import static org.junit.jupiter.api.Assertions.*;

class HuntCodecTest {
    @Test void snapshotRoundTrip() {
        HuntState own = new HuntState().set(123, 456, 40000);
        own.x += 12345;
        own.ghost = true;
        HuntState a = new HuntState().set(959, 1, 65535), b = new HuntState().set(480, 250, 8192);
        a.x += 1 << 13; // 1/8 px survives quantisation
        ByteBuffer buf = ByteBuffer.allocate(200);
        buf.putInt(777); // serverTick, written by Session
        HuntCodec.writeHeader(buf, HuntCodec.PHASE_RUNNING, 2699, 65000, HuntCodec.ROLE_HIDER, 3, 299, 30, 0b1011, own, 2);
        HuntCodec.writeEntity(buf, 3, a, HuntCodec.F_HUNTER);
        HuntCodec.writeEntity(buf, 1, b, HuntCodec.F_GHOST | HuntCodec.F_SCANNED);
        assertEquals(4 + HuntCodec.FIXED_BYTES + 2 * HuntCodec.ENTITY_BYTES, buf.position());
        buf.flip();
        HuntSnapshot s = HuntCodec.read(buf);
        assertFalse(buf.hasRemaining());
        assertEquals(777, s.serverTick);
        assertEquals(-1, s.baselineTick);
        assertEquals(HuntCodec.PHASE_RUNNING, s.phase);
        assertEquals(2699, s.ticksLeft);
        assertEquals(65000, s.lastProcessed);
        assertEquals(HuntCodec.ROLE_HIDER, s.role);
        assertEquals(3, s.hunterId);
        assertEquals(299, s.scanCooldown);
        assertEquals(30, s.scanTicks);
        assertEquals(0b1011, s.aliveMask);
        assertEquals(2, s.hidersLeft(), "players 0 and 1 alive, 3 is the hunter");
        assertEquals(own.x, s.own.x);
        assertEquals(own.y, s.own.y);
        assertEquals(40000, s.own.heading);
        assertTrue(s.own.ghost);
        assertEquals(2, s.count);
        assertEquals(3, s.ids[0]);
        assertEquals(a.x >> HuntCodec.POS_SHIFT, s.qx[0]);
        assertEquals(959 * 8 + 1, s.qx[0]);
        assertEquals(8, s.qy[0]);
        assertEquals(255, s.qh[0]);
        assertEquals(HuntCodec.F_HUNTER, s.flags[0]);
        assertEquals(1, s.ids[1]);
        assertEquals(480 * 8, s.qx[1]);
        assertEquals(32, s.qh[1]);
        assertEquals(HuntCodec.F_GHOST | HuntCodec.F_SCANNED, s.flags[1]);
        assertEquals(1, s.indexOf(1));
        assertEquals(-1, s.indexOf(0));
    }

    @Test void emptyEntityList() {
        ByteBuffer buf = ByteBuffer.allocate(64);
        buf.putInt(5);
        HuntCodec.writeHeader(buf, HuntCodec.PHASE_COUNTDOWN, 90, 0xFFFF, HuntCodec.ROLE_HUNTER, 0, 0, 0, 0xF, new HuntState(), 0);
        buf.flip();
        HuntSnapshot s = HuntCodec.read(buf);
        assertEquals(0, s.count);
        assertEquals(0xFFFF, s.lastProcessed);
        assertFalse(buf.hasRemaining());
    }

    @Test void badIdsAreSkippedNotIndexed() {
        ByteBuffer buf = ByteBuffer.allocate(64);
        buf.putInt(5);
        HuntCodec.writeHeader(buf, 1, 0, 0, 0, 0, 0, 0, 0, new HuntState(), 1);
        HuntCodec.writeEntity(buf, 200, new HuntState(), 0);
        buf.flip();
        assertEquals(0, HuntCodec.read(buf).count);
    }

    @Test void taggedRoundTrip() {
        ByteBuffer buf = ByteBuffer.allocate(8);
        HuntCodec.writeTagged(buf, 2, 3);
        buf.flip();
        assertEquals(HuntCodec.EV_TAGGED, buf.get() & 0xFF);
        assertArrayEquals(new int[] {2, 3}, HuntCodec.readTagged(buf));
    }

    @Test void inputUsesTheSharedFormat() {
        ByteBuffer buf = ByteBuffer.allocate(16);
        RaceCodec.writeInput(buf, new int[] {65535, 65534}, new int[] {0x11, 0x04}, 2);
        buf.flip();
        int[] seq = new int[3], b = new int[3];
        assertEquals(2, RaceCodec.readInput(buf, seq, b));
        assertEquals(65535, seq[0]);
        assertEquals(0x11, b[0]);
    }
}
