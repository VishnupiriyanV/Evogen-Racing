package evogen.common.net;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConditionerTest {
    private static final long MS = 1_000_000L;

    private static List<long[]> run(Conditioner c, int n) {
        List<long[]> got = new ArrayList<>();
        byte[] buf = new byte[4];
        long now = 0;
        for (int i = 0; i < n; i++, now += MS) {
            buf[0] = (byte) (i >>> 24); buf[1] = (byte) (i >>> 16); buf[2] = (byte) (i >>> 8); buf[3] = (byte) i;
            c.submit(buf, 4, now);
            final long t = now;
            c.pump(now, (d, len) -> got.add(new long[] {index(d), t}));
        }
        final long end = now + 10_000 * MS;
        c.pump(end, (d, len) -> got.add(new long[] {index(d), end}));
        return got;
    }

    private static int index(byte[] d) {
        return ((d[0] & 0xFF) << 24) | ((d[1] & 0xFF) << 16) | ((d[2] & 0xFF) << 8) | (d[3] & 0xFF);
    }

    @Test void perfectDeliversOnNextPumpUnchanged() {
        Conditioner c = new Conditioner(1);
        List<long[]> got = run(c, 1000);
        assertEquals(1000, got.size());
        for (int i = 0; i < 1000; i++) {
            assertEquals(i, got.get(i)[0]);
            assertEquals(i * MS, got.get(i)[1]);
        }
    }

    @Test void lanLossIsAboutOnePercent() {
        Conditioner c = new Conditioner(42);
        c.setProfile(ConditionerProfile.LAN);
        int n = 100_000;
        List<long[]> got = run(c, n);
        double lossPct = 100.0 * (n - got.size()) / n;
        assertEquals(1.0, lossPct, 0.2);
    }

    @Test void lanDelayStaysWithinBoundsAndFifo() {
        Conditioner c = new Conditioner(7);
        c.setProfile(ConditionerProfile.LAN);
        List<long[]> got = new ArrayList<>();
        byte[] buf = new byte[4];
        long now = 0;
        long[] sentAt = new long[20_000];
        for (int i = 0; i < sentAt.length; i++, now += MS) {
            buf[3] = (byte) i; buf[2] = (byte) (i >>> 8); buf[1] = (byte) (i >>> 16);
            sentAt[i] = now;
            c.submit(buf, 4, now);
            final long t = now;
            c.pump(now, (d, len) -> got.add(new long[] {index(d), t}));
        }
        int prev = -1;
        for (long[] g : got) {
            assertTrue(g[0] > prev, "FIFO violated");
            prev = (int) g[0];
            long delay = g[1] - sentAt[(int) g[0]];
            assertTrue(delay >= 20 * MS, "too early: " + delay);
            assertTrue(delay <= 31 * MS, "too late: " + delay);
        }
    }

    @Test void badReordersSome() {
        Conditioner c = new Conditioner(3);
        c.setProfile(ConditionerProfile.BAD);
        List<long[]> got = run(c, 10_000);
        int inversions = 0;
        for (int i = 1; i < got.size(); i++) if (got.get(i)[0] < got.get(i - 1)[0]) inversions++;
        assertTrue(inversions > 100, "expected reordering, got " + inversions);
    }

    @Test void wifiDuplicatesAboutHalfAPercent() {
        Conditioner c = new Conditioner(11);
        c.setProfile(ConditionerProfile.WIFI);
        int n = 100_000;
        run(c, n);
        double dupPct = 100.0 * c.duplicated / n;
        assertEquals(0.5, dupPct, 0.15);
    }

    @Test void tcpEmulationHoldsLaterPacketsBehindADrop() {
        Conditioner c = new Conditioner(5);
        c.setProfile(new ConditionerProfile("test", "test", 0, 0, 50, 0, false));
        c.setTcpEmulation(true);
        c.setRttHintNs(20 * MS);
        int n = 20_000;
        List<long[]> got = run(c, n);
        assertEquals(n, got.size(), "TCP never loses");
        assertTrue(c.held > 0);
        int prev = -1;
        long maxDelay = 0;
        for (long[] g : got) {
            assertTrue(g[0] > prev, "TCP keeps order");
            prev = (int) g[0];
            maxDelay = Math.max(maxDelay, g[1] - g[0] * MS);
        }
        assertTrue(maxDelay >= 199 * MS, "a drop must stall the stream for ~200 ms, saw " + maxDelay / MS);
    }

    @Test void nextCyclesPresets() {
        assertEquals(ConditionerProfile.LAN, ConditionerProfile.PERFECT.next());
        assertEquals(ConditionerProfile.PERFECT, ConditionerProfile.BAD.next());
        assertEquals(ConditionerProfile.WIFI, ConditionerProfile.byName("WiFi"));
    }

    @Test void anOversizedPacketIsDroppedAndCountedNotThrown() {
        Conditioner c = new Conditioner(1);
        byte[] big = new byte[4095];
        assertDoesNotThrow(() -> c.submit(big, big.length, 0));
        assertEquals(1, c.oversize);
        c.setTcpEmulation(true);
        assertDoesNotThrow(() -> c.submit(big, big.length, MS));
        assertEquals(2, c.oversize);
        int[] delivered = {0};
        c.pump(10_000 * MS, (d, len) -> delivered[0]++);
        assertEquals(0, delivered[0], "nothing from an oversized submit is ever delivered");
    }
}
