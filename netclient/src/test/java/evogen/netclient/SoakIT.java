package evogen.netclient;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import evogen.common.net.Connection;
import evogen.common.util.Log;
import evogen.netclient.bot.BotClient;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;
import static org.junit.jupiter.api.Assertions.*;

/**
 * E-TOOL-3 soak: 16 bots, the server on the "bad" conditioner (250 ms / 10 % + reorder), back-to-back
 * championships, and every couple of minutes a random bot drops its connection and reconnects with
 * its token. Excluded from {@code build}; run {@code ./gradlew :netclient:soakTest -Dsoak.minutes=60}.
 * Checks: no error logged and no uncaught exception, heap after GC within ±10 % of the warm-up
 * value, reliable messages delivered = queued on every live connection (both directions),
 * zero undecodable snapshots, server tick overruns below 0.1 %.
 */
@Tag("soak")
class SoakIT {
    private static final int BOTS = 16;
    private static final long SECOND_NS = 1_000_000_000L;
    private static final long POLL_NS = 100_000_000L;
    private static final long RECONNECT_AFTER_NS = 3 * SECOND_NS;
    private static final double HEAP_TOLERANCE = 0.10, MAX_OVERRUN_FRACTION = 0.001;
    private static final int SETTLE_SECONDS = 60;
    private static final double MB = 1024.0 * 1024.0;

    @Test void sixteenBotsOnABadNetworkForAnHour() {
        double minutes = Double.parseDouble(System.getProperty("soak.minutes", "60"));
        long dropEveryNs = (long) (Double.parseDouble(System.getProperty("soak.dropSeconds", "120")) * SECOND_NS);
        long durationNs = (long) (minutes * 60 * SECOND_NS);
        long warmupNs = Math.min(durationNs / 5, 5 * 60 * SECOND_NS);

        AtomicLong uncaught = new AtomicLong();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            uncaught.incrementAndGet();
            System.err.println("UNCAUGHT in " + t.getName() + ": " + e);
        });
        long errorsAtStart = Log.errorCount();

        ServerConfig config = ServerConfig.parse(new String[] {"--udp-port=0", "--tcp-port=0", "--calendar=neon,monza",
                "--laps=2", "--quali-seconds=20", "--conditioner=bad", "--seed=11", "--log-dir=build/soak-logs"});
        ServerMain.ServerHandle server;
        try {
            server = ServerMain.startInBackground(config);
        } catch (java.io.IOException e) {
            fail("server did not start: " + e);
            return;
        }
        List<BotClient> bots = new ArrayList<>();
        for (int i = 0; i < BOTS; i++) bots.add(new BotClient("127.0.0.1", server.tcpPort(), "Soak " + (i + 1), 100 + i));
        SplittableRandom rnd = new SplittableRandom(5);
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        List<String> heapLog = new ArrayList<>();
        int drops = 0;
        double warmHeap = -1, refSum = 0;
        int refCount = 0;
        try {
            bots.forEach(BotClient::start);
            long start = System.nanoTime(), nextDrop = start + dropEveryNs, nextHeap = start + warmupNs;
            while (System.nanoTime() - start < durationNs) {
                long now = System.nanoTime();
                if (now >= nextDrop) {
                    nextDrop += dropEveryNs;
                    BotClient b = bots.get(rnd.nextInt(BOTS));
                    if (b.isJoined()) {
                        b.dropAndReconnect(RECONNECT_AFTER_NS);
                        drops++;
                    }
                }
                if (now >= nextHeap) {
                    nextHeap += Math.max(60 * SECOND_NS, warmupNs);
                    double heap = heapAfterGc(memory);
                    // the first sample (end of warm-up) still carries JIT/class-loading garbage; the
                    // reference is the mean of the samples after it (or that first one if it is alone)
                    if (warmHeap < 0) warmHeap = heap;
                    else {
                        refSum += heap;
                        refCount++;
                    }
                    heapLog.add(String.format("%.1f min %.1f MB", (now - start) / (60.0 * SECOND_NS), heap / MB));
                }
                LockSupport.parkNanos(POLL_NS);
            }
            double endHeap = heapAfterGc(memory);
            if (refCount > 0) warmHeap = refSum / refCount;
            heapLog.add(String.format("end %.1f MB", endHeap / MB));

            // let every dropped bot come back and the reliable channels drain, then compare both ends
            long settleBy = System.nanoTime() + SETTLE_SECONDS * SECOND_NS;
            String mismatch = reliableMismatch(server, bots);
            while (mismatch != null && System.nanoTime() < settleBy) {
                LockSupport.parkNanos(POLL_NS);
                mismatch = reliableMismatch(server, bots);
            }

            long ticks = server.loop().ticksRun, overruns = server.loop().overruns;
            long undecodable = 0, sessions = 0, queued = 0;
            for (BotClient b : bots) {
                undecodable += b.undecodable();
                sessions += b.sessionsCompleted();
                long[] c = b.session().reliableCounters();
                if (c != null) queued += c[1];
            }
            long errors = Log.errorCount() - errorsAtStart;
            double overrunPct = ticks == 0 ? 0 : 100.0 * overruns / ticks;
            System.out.printf("SOAK %.1f min, %d bots, bad preset: %d championships completed (sum over bots), %d drops%n",
                    minutes, BOTS, sessions, drops);
            System.out.printf("SOAK heap after GC: %s (reference %.1f MB)%n", heapLog, warmHeap / MB);
            System.out.printf("SOAK server ticks %d, overruns %d (%.3f %%); undecodable %d; errors %d, uncaught %d%n",
                    ticks, overruns, overrunPct, undecodable, errors, uncaught.get());
            System.out.printf("SOAK reliable: %s; %d reliable messages delivered to bots on their final connections%n",
                    mismatch == null ? "delivered = queued on every connection" : mismatch, queued);

            assertEquals(0, uncaught.get(), "uncaught exceptions");
            assertEquals(0, errors, "errors logged");
            assertEquals(0, undecodable, "undecodable snapshots");
            assertNull(mismatch, "reliable messages delivered = sent");
            assertTrue(overrunPct < MAX_OVERRUN_FRACTION * 100, "tick overruns " + overrunPct + " %");
            assertTrue(Math.abs(endHeap - warmHeap) <= HEAP_TOLERANCE * warmHeap,
                    String.format("heap after GC %.1f MB vs %.1f MB", endHeap / MB, warmHeap / MB));
            assertTrue(sessions > 0, "championships completed");
        } finally {
            bots.forEach(BotClient::stop);
            server.stop();
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
    }

    private static double heapAfterGc(MemoryMXBean memory) {
        for (int i = 0; i < 3; i++) {
            System.gc();
            LockSupport.parkNanos(200_000_000L);
        }
        return memory.getHeapMemoryUsage().getUsed();
    }

    /** Null when, for every bot, each end delivered exactly the reliable messages the other queued. */
    private static String reliableMismatch(ServerMain.ServerHandle server, List<BotClient> bots) {
        for (BotClient b : bots) {
            ClientSession s = b.session();
            long[] client = s.reliableCounters();
            Connection c = s.isJoined() ? server.udp().connection(s.playerId()) : null;
            if (client == null || c == null) return b.name() + " is not connected";
            if (c.reliableQueued != client[1] || client[0] != c.reliableDelivered) {
                return String.format("%s: server queued %d, bot delivered %d; bot queued %d, server delivered %d",
                        b.name(), c.reliableQueued, client[1], client[0], c.reliableDelivered);
            }
        }
        return null;
    }
}
