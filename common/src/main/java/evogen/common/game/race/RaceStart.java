package evogen.common.game.race;

import evogen.common.game.GameConstants;

/**
 * The race start rule (E-GAME-12), shared by the server and the replay so both rank the same: the throttle in the
 * last {@link #JUMP_WINDOW_TICKS} before lights out is a jump start, which costs {@link #JUMP_PENALTY_TICKS} on the
 * finish. {@code ticksLeft} counts the countdown ticks still to run after this one (0 on the last frozen tick).
 */
public final class RaceStart {
    private RaceStart() {}

    public static final int JUMP_WINDOW_TICKS = 2 * GameConstants.TICK_HZ, JUMP_PENALTY_TICKS = 5 * GameConstants.TICK_HZ;

    public static boolean jumps(int buttons, int ticksLeft) {
        return ticksLeft < JUMP_WINDOW_TICKS && Buttons.throttle(buttons) > 0;
    }
}
