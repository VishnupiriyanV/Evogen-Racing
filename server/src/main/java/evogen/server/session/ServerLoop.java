package evogen.server.session;

import java.io.IOException;
import evogen.common.game.GameConstants;
import evogen.common.util.Log;
import evogen.server.net.UdpServer;

public final class ServerLoop implements Runnable {
    private static final long SPIN_NS = 2_000_000L;
    private static final long NS_PER_MS = 1_000_000L;
    private static final int MAX_BACKLOG_TICKS = 5;

    private final UdpServer udp;
    private final Session session;
    private volatile boolean running = true;
    /** Ticks run, and ticks that started more than one tick period late (E-TOOL-3 soak check). */
    public volatile long ticksRun, overruns;
    private evogen.server.web.Dashboard dashboard;

    /** Set before the loop starts; sampled on this thread (E-TOOL-4). */
    public void setDashboard(evogen.server.web.Dashboard d) { dashboard = d; }
    /** Optional read-only observer run on this thread after each session tick (spectator feed). */
    private volatile java.util.function.IntConsumer afterTick;

    public ServerLoop(UdpServer udp, Session session) {
        this.udp = udp;
        this.session = session;
    }

    public void setAfterTick(java.util.function.IntConsumer observer) {
        afterTick = observer;
    }

    public void stop() {
        running = false;
        udp.wakeup();
    }

    @Override
    public void run() {
        long next = System.nanoTime();
        int tick = 0;
        try {
            while (running) {
                long now = System.nanoTime();
                long wait = next - now;
                if (wait > SPIN_NS) udp.select(Math.max(1, (wait - SPIN_NS) / NS_PER_MS));
                else while (System.nanoTime() < next && !udp.hasPending()) Thread.onSpinWait();
                now = System.nanoTime();
                udp.receiveAll(now);
                session.drainLobbyEvents(now);
                if (now >= next) {
                    ticksRun++;
                    if (now - next > GameConstants.TICK_NS) overruns++;
                    udp.setNow(now);
                    session.tick(tick, now);
                    java.util.function.IntConsumer observer = afterTick;
                    if (observer != null) observer.accept(tick);
                    if (dashboard != null && tick % evogen.server.web.Dashboard.SAMPLE_EVERY_TICKS == 0) dashboard.sample(session, udp, now);
                    tick++;
                    next += GameConstants.TICK_NS;
                    if (now - next > MAX_BACKLOG_TICKS * GameConstants.TICK_NS) next = now + GameConstants.TICK_NS;
                }
                udp.pollAllOutgoing(now);
                udp.checkTimeouts(now);
            }
        } catch (IOException e) {
            Log.error("server loop stopped: %s", e);
        } catch (RuntimeException e) {
            // an unknown failure: say so loudly and stop, never limp on as a zombie server
            Log.error("server loop crashed: %s", e);
            e.printStackTrace();
            throw e;
        }
    }
}
