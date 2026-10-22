package evogen.netclient;

import evogen.common.game.GameConstants;

public final class ServerClock {
    private static final double TICK_NS = GameConstants.TICK_NS;
    private static final double RESYNC_TICKS = 10;
    private static final double SMOOTHING = 0.05;

    private boolean init;
    private double offset;

    public void onSnapshot(int serverTick, long nowNs) {
        double sample = serverTick - nowNs / TICK_NS;
        if (!init) {
            offset = sample;
            init = true;
        } else if (Math.abs(sample - offset) > RESYNC_TICKS) {
            offset = sample;
        } else {
            offset += (sample - offset) * SMOOTHING;
        }
    }

    public boolean isSynced() { return init; }

    public double estimateTick(long nowNs) {
        return nowNs / TICK_NS + offset;
    }

    public void reset() { init = false; }
}
