package evogen.client.games.race;

import evogen.common.game.race.CarSim;
import evogen.common.game.race.Track;

/**
 * Wrong-way detector. The centreline is stored in race order (RaceTiming's arc length and the checkpoint
 * order both run along it), so the nearest segment's direction is the way the track goes. A car counts as
 * "against" when it is moving, on the road, and its direction of travel is well over 90 degrees off that;
 * the banner needs this to hold for {@link #HOLD_SECONDS} so a spin never triggers it.
 */
final class WrongWay {
    static final float HOLD_SECONDS = 1.0f;
    /** cos of the angle off the track direction beyond which a car is going the wrong way (120 degrees). */
    static final float AGAINST_COS = -0.5f;
    /** Slower than this (Q16.16 px per tick) the car is parked or crawling, not driving the wrong way. */
    static final int MIN_SPEED = CarSim.MAX_SPEED / 10;
    private static final float TURN = (float) (2 * Math.PI) / 65536f;

    private float held;

    /** True when the car moves against the track direction at its position. Pure: no state. */
    static boolean isAgainst(Track track, int px, int py, int heading, int speed) {
        if (Math.abs(speed) < MIN_SPEED || !track.isOnRoad(px, py)) return false;
        int seg = track.nearestSegment(px, py), next = (seg + 1) % track.xs.length;
        float tx = track.xs[next] - track.xs[seg], ty = track.ys[next] - track.ys[seg];
        float len = (float) Math.hypot(tx, ty);
        if (len == 0) return false;
        float rad = (heading & 0xFFFF) * TURN, dir = speed < 0 ? -1f : 1f;
        float cos = dir * ((float) Math.cos(rad) * tx + (float) Math.sin(rad) * ty) / len;
        return cos < AGAINST_COS;
    }

    /** Advance the hold timer; true once the car has been going the wrong way for the whole hold time. */
    boolean update(float delta, boolean against) {
        held = against ? held + delta : 0f;
        return held >= HOLD_SECONDS;
    }

    void reset() { held = 0f; }
}
