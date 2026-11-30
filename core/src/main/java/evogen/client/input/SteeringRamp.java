package evogen.client.input;

import evogen.common.game.race.Buttons;

/**
 * Keyboard steering that builds up: a steering key gives {@link #START} of full lock on its first tick and
 * {@link #STEP} more on each tick it stays down, so a tap is a small correction and a held key is full lock
 * after {@link #ticksToFull()} ticks (100 ms). Letting go or reversing drops back to the new key at once:
 * a late release must never hold the car in the corner. Analog input (a pad) passes through untouched.
 * Runs once per 30 Hz prediction tick; the result is what is predicted and sent, so it needs no server
 * support beyond analog input.
 */
public final class SteeringRamp {
    public static final int START = 64, STEP = 32;
    private int level;

    public int apply(int in) {
        if (Buttons.isAnalog(in)) {
            level = Buttons.steer(in);
            return in;
        }
        int want = Buttons.steer(in);
        if (want == 0) {
            level = 0;
            return in;
        }
        if (Integer.signum(level) != Integer.signum(want)) level = Integer.signum(want) * START;
        else level = Integer.signum(want) * Math.min(Buttons.STEER_FULL, Math.abs(level) + STEP);
        return Buttons.analog(Buttons.throttle(in), Buttons.brake(in), level, (in & Buttons.ACTION) != 0);
    }

    public void reset() { level = 0; }

    public static int ticksToFull() {
        return 1 + (Buttons.STEER_FULL - START + STEP - 1) / STEP;
    }
}
