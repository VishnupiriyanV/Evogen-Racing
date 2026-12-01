package evogen.common.game.race;

/**
 * Weather that changes during a race (--weather=changing): after {@code changeStep} steps of the part (counted from
 * its first tick, the countdown included) the track turns {@code weatherAfter}. It is worked out from the session
 * seed, the circuit and the laps, so the server and a replay of the race get the same one; the server also tells the
 * clients the absolute tick (EVENT 1 TRACK). The change comes between 35 % and 65 % of the race's expected length.
 * Integer only.
 */
public record Forecast(int changeStep, int weatherAfter) {
    public static final Forecast NONE = new Forecast(-1, Track.DRY);
    /** Expected lap pace for the estimate: 3/4 of top speed, in px per tick. */
    private static final int PACE_PX = (CarSim.MAX_SPEED * 3 / 4) >> 16;
    private static final int FROM_PERCENT = 35, SPAN_PERCENT = 30;

    public boolean changes() { return changeStep >= 0; }

    /** The forecast for a race on {@code t} (its start weather) with {@code laps} laps after {@code countdownTicks}. */
    public static Forecast of(long seed, int trackId, int laps, int countdownTicks, Track t) {
        long lapPx = 0;
        int n = t.xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long dx = t.xs[j] - t.xs[i], dy = t.ys[j] - t.ys[i];
            lapPx += CarCollisions.isqrt(dx * dx + dy * dy);
        }
        long raceTicks = lapPx * Math.max(1, laps) / Math.max(1, PACE_PX);
        long mix = seed * 6364136223846793005L + trackId * 1442695040888963407L + laps;
        mix ^= mix >>> 29;
        int percent = FROM_PERCENT + (int) Math.floorMod(mix, (long) SPAN_PERCENT + 1);
        return new Forecast((int) (countdownTicks + raceTicks * percent / 100), t.wet() ? Track.DRY : Track.WET);
    }

    /** The track to step with at {@code step}: {@code start} before the change, with the new weather after it. */
    public Track at(Track start, Track after, int step) {
        return changes() && step >= changeStep ? after : start;
    }
}
