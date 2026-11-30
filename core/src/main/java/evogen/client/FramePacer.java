package evogen.client;

/**
 * Even frame pacing on a GPU that cannot keep up with the display. With vsync on, a frame is shown on a
 * vblank; when rendering takes longer than one refresh but not a fixed number of them, frames are shown for
 * 2, 3 or 4 vblanks in turn and motion judders even though every frame is interpolated correctly (measured:
 * Intel UHD on a 144 Hz panel ran at ~62 fps with frame times 4-30 ms, sd 7 ms; capped at 48 fps the same
 * machine gave sd 0.6 ms). After {@link #SETTLE_SECONDS} on a new screen the pacer measures
 * {@link #MEASURE_SECONDS} of frames at the display rate and, if they are slower than the refresh, caps the
 * frame rate at refresh / k, the fastest whole divisor that leaves {@link #MARGIN} headroom. A divisor below
 * {@link #MIN_FPS} is not worth it (30 fps steady looks worse than 45 uneven), so then nothing is capped.
 * Pure logic; the caller applies {@link #cap()}.
 */
public final class FramePacer {
    public static final float SETTLE_SECONDS = 1f, MEASURE_SECONDS = 2f, MARGIN = 1.15f;
    public static final int MIN_FPS = 40;
    /** Frames this close to one refresh already hold the display rate. */
    private static final float HOLDS_REFRESH = 1.05f;

    private final int refresh;
    private float clock, sum;
    private int frames;
    private int cap;
    private boolean decided;

    /** @param refresh display refresh in Hz (0 or less: unknown, never caps) */
    public FramePacer(int refresh) {
        this.refresh = refresh;
        this.cap = uncapped(refresh);
    }

    /** The limiter just above the refresh rate, so vsync alone sets the pace. */
    public static int uncapped(int refresh) {
        return refresh > 0 ? refresh + 1 : 0;
    }

    /** Starts a new measurement at the display rate (a new screen: the scene may cost more or less). */
    public void restart() {
        clock = sum = 0;
        frames = 0;
        decided = false;
        cap = uncapped(refresh);
    }

    /** Back to the display rate with no measurement (a screen that is cheap to draw). */
    public void stop() {
        restart();
        decided = true;
    }

    /** Feeds one frame's delta; returns true when {@link #cap()} changed. */
    public boolean frame(float delta) {
        if (decided || refresh <= 0) return false;
        clock += delta;
        if (clock < SETTLE_SECONDS) return false;
        sum += delta;
        frames++;
        if (clock < SETTLE_SECONDS + MEASURE_SECONDS) return false;
        decided = true;
        int next = choose(refresh, sum / frames);
        if (next == cap) return false;
        cap = next;
        return true;
    }

    /** The frame-rate cap for a mean frame time {@code meanSeconds} measured at the display rate. */
    public static int choose(int refresh, float meanSeconds) {
        float vblank = 1f / refresh;
        if (meanSeconds <= vblank * HOLDS_REFRESH) return uncapped(refresh);
        int k = (int) Math.ceil(meanSeconds * MARGIN / vblank - 1e-4);
        int fps = Math.round((float) refresh / Math.max(1, k));
        return fps >= MIN_FPS ? fps : uncapped(refresh);
    }

    public int cap() { return cap; }

    public boolean decided() { return decided; }
}
