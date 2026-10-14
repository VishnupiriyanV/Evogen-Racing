package party.common.game.hill;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HillCodecTest {
    private static DiscState disc(int x, int y, int vx, int vy, int score) {
        DiscState d = new DiscState();
        d.x = x;
        d.y = y;
        d.vx = vx;
        d.vy = vy;
        d.score = score;
        return d;
    }

    @Test void snapshotRoundTrip() {
        DiscState own = disc((480 << 16) + 12345, (260 << 16) - 999, -(3 << 16) + 7, (9 << 16) + 1, 812);
        own.dashCooldown = 44;
        own.dashTicksLeft = 3;
        own.respawnTicks = 0;
        own.spawnAngle = 201;
        DiscState[] discs = new DiscState[4];
        discs[1] = own;
        discs[0] = disc(250 << 16, 495 << 16, -(16 << 16), 5 << 16, -6);
        discs[3] = disc(711 << 16, 30 << 16, 1 << 16, -(1 << 16), 1800);
        discs[3].respawnTicks = 12;
        discs[0].dashTicksLeft = 2;
        ByteBuffer b = ByteBuffer.allocate(256);
        b.putInt(4242);
        HillCodec.writeSnapshot(b, HillCodec.PHASE_RUNNING, 1234, 0xFFFE, ArenaSim.zoneRadius(900), own, 1, discs);
        int size = b.position();
        // serverTick 4 + baseline 4 + header 7 + own 23 + count 1 + 2 remotes * 12
        assertEquals(4 + 4 + 7 + 23 + 1 + 2 * 12, size);
        b.flip();
        HillCodec.Snapshot s = HillCodec.read(b);
        assertEquals(size, b.position());
        assertEquals(4242, s.serverTick());
        assertEquals(HillCodec.PHASE_RUNNING, s.phase());
        assertEquals(1234, s.ticksLeft());
        assertEquals(0xFFFE, s.lastProcessed());
        assertEquals(ArenaSim.zoneRadius(900) >> 13, s.zoneRadius() >> 13);
        assertTrue(own.sameMotion(s.own()));
        assertEquals(812, s.own().score);
        assertEquals(201, s.own().spawnAngle);
        assertEquals(44, s.own().dashCooldown);
        assertNull(s.remotes()[1]);
        assertNull(s.remotes()[2]);
        HillCodec.RemoteDisc r0 = s.remotes()[0], r3 = s.remotes()[3];
        assertEquals(250 * 8, r0.qx());
        assertEquals(495 * 8, r0.qy());
        assertEquals(-16 * 256, r0.qvx());
        assertEquals(5 * 256, r0.qvy());
        assertEquals(-6, r0.score());
        assertTrue(r0.dashing());
        assertFalse(r0.respawning());
        assertEquals(711 * 8, r3.qx());
        assertEquals(30 * 8, r3.qy());
        assertEquals(1800, r3.score());
        assertTrue(r3.respawning());
    }

    @Test void shoveRoundTrip() {
        ByteBuffer b = ByteBuffer.allocate(32);
        HillCodec.writeShove(b, 3, 0, 15, 500 << 16, -(4 << 16));
        assertEquals(8, b.position());
        b.flip();
        assertEquals(HillCodec.EV_SHOVE, b.get() & 0xFF);
        HillCodec.Shove s = HillCodec.readShove(b);
        assertEquals(new HillCodec.Shove(3, 0, 15, 500 << 16, -(4 << 16)), s);
        assertFalse(b.hasRemaining());
    }
}
