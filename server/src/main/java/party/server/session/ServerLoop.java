package party.server.session;

import java.io.IOException;
import party.common.game.GameConstants;
import party.common.util.Log;
import party.server.net.UdpServer;

/** The 30 Hz server loop (docs/02 §4.1). Owns the UDP socket and the Session. */
public final class ServerLoop implements Runnable {
    private static final long SPIN_NS = 2_000_000L;
    private static final long NS_PER_MS = 1_000_000L;
    private static final int MAX_BACKLOG_TICKS = 5;

    private final UdpServer udp;
    private final Session session;
    private volatile boolean running = true;

    public ServerLoop(UdpServer udp, Session session) {
        this.udp = udp;
        this.session = session;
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
                // select wakes early on a packet; the last 2 ms are spun because OS timers are coarse
                if (wait > SPIN_NS) udp.select(Math.max(1, (wait - SPIN_NS) / NS_PER_MS));
                else while (System.nanoTime() < next && !udp.hasPending()) Thread.onSpinWait();
                now = System.nanoTime();
                udp.receiveAll(now);
                session.drainLobbyEvents(now);
                if (now >= next) {
                    udp.setNow(now);
                    session.tick(tick++, now);
                    next += GameConstants.TICK_NS;
                    // never chase a huge backlog (debugger pause, laptop sleep)
                    if (now - next > MAX_BACKLOG_TICKS * GameConstants.TICK_NS) next = now + GameConstants.TICK_NS;
                }
                udp.pollAllOutgoing(now);
                udp.checkTimeouts(now);
            }
        } catch (IOException e) {
            Log.error("server loop stopped: %s", e);
        }
    }
}
