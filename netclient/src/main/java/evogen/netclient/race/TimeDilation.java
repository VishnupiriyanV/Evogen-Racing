package evogen.netclient.race;

/**
 * Client time dilation (E-NET-5): the server reports how many of my inputs wait in its buffer after each tick;
 * the prediction clock runs up to 3 % fast when the buffer runs low (inputs arrive just in time, or late and the
 * server starves) and up to 3 % slow when it grows (each extra input waiting is a tick of input latency).
 * Doubles are fine here: netclient is not simulation code.
 */
public final class TimeDilation {
    /** 3, not the card's 2: at wifi a target of 2 cut starvation only 39 %, 3 cuts it 94 % for +0.8 tick (see STATUS). */
    public static final double TARGET_BUFFER = 3;
    public static final double MAX_STRETCH = 0.03;
    /** Tick-length change per input of buffer error, before the clamp. */
    public static final double GAIN = 0.02;
    /** Weight of a new report in the smoothed buffer (reports arrive with every snapshot). */
    public static final double SMOOTHING = 0.1;

    private double buffer = TARGET_BUFFER;
    private boolean seen;
    private boolean enabled = true;

    /** Every snapshot's inputBuffer (RaceCodec.NO_INPUT_BUFFER is ignored). */
    public void onReport(int inputBuffer) {
        if (inputBuffer < 0) return;
        buffer = seen ? buffer + (inputBuffer - buffer) * SMOOTHING : inputBuffer;
        seen = true;
    }

    public void setEnabled(boolean on) { enabled = on; }
    public boolean enabled() { return enabled; }

    /** Smoothed server-side buffer of my inputs. */
    public double buffer() { return buffer; }

    /** Multiplier on the tick length: below 1 runs the prediction clock fast, above 1 slow. */
    public double factor() {
        if (!enabled || !seen) return 1;
        double f = 1 + (buffer - TARGET_BUFFER) * GAIN;
        return Math.max(1 - MAX_STRETCH, Math.min(1 + MAX_STRETCH, f));
    }
}
