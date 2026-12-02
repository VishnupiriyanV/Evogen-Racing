package evogen.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import evogen.common.game.race.Buttons;

/**
 * Keyboard driving layouts. {@link #ALL} is the single-player default (both layouts at once);
 * split-screen gives each local driver half the keyboard.
 */
public enum KeyboardDriver implements DriverInput {
    ALL(new int[] {Keys.W, Keys.UP}, new int[] {Keys.S, Keys.SPACE, Keys.DOWN}, new int[] {Keys.A, Keys.LEFT},
            new int[] {Keys.D, Keys.RIGHT}, new int[] {Keys.E, Keys.SHIFT_LEFT, Keys.SHIFT_RIGHT},
            new int[] {Keys.V}, new int[] {Keys.B, Keys.SLASH}),
    WASD(new int[] {Keys.W}, new int[] {Keys.S, Keys.SPACE}, new int[] {Keys.A}, new int[] {Keys.D},
            new int[] {Keys.E, Keys.SHIFT_LEFT}, new int[] {Keys.V}, new int[] {Keys.B}),
    ARROWS(new int[] {Keys.UP}, new int[] {Keys.DOWN}, new int[] {Keys.LEFT}, new int[] {Keys.RIGHT},
            new int[] {Keys.SHIFT_RIGHT, Keys.CONTROL_RIGHT}, new int[] {Keys.ENTER, Keys.NUMPAD_ENTER},
            new int[] {Keys.SLASH});

    private final int[] throttle, brake, left, right, action, vote, lookBack;

    KeyboardDriver(int[] throttle, int[] brake, int[] left, int[] right, int[] action, int[] vote, int[] lookBack) {
        this.throttle = throttle;
        this.brake = brake;
        this.left = left;
        this.right = right;
        this.action = action;
        this.vote = vote;
        this.lookBack = lookBack;
    }

    @Override
    public int buttons() {
        int b = 0;
        if (any(throttle)) b |= Buttons.THROTTLE;
        if (any(brake)) b |= Buttons.BRAKE;
        if (any(left)) b |= Buttons.LEFT;
        if (any(right)) b |= Buttons.RIGHT;
        if (any(action)) b |= Buttons.ACTION;
        if (any(pitKeys())) b |= Buttons.PIT;
        return b;
    }

    /** Box this lap (the tyre rule): P, Q on the left half of the keyboard, Backspace on the right. */
    private int[] pitKeys() {
        return switch (this) {
            case ALL -> PitKeys.ALL;
            case WASD -> PitKeys.WASD;
            case ARROWS -> PitKeys.ARROWS;
        };
    }

    /** Constant arrays (no allocation per frame). */
    private static final class PitKeys {
        static final int[] ALL = {Keys.P}, WASD = {Keys.Q}, ARROWS = {Keys.BACKSPACE};
    }

    /**
     * Rebinds a control's main key on the single-player layout ({@link KeyBindings}): the first key of each list;
     * the arrows, Space and Shift stay as fixed alternatives.
     */
    static void bindPrimary(int control, int key) {
        int[] keys = switch (control) {
            case KeyBindings.THROTTLE -> ALL.throttle;
            case KeyBindings.BRAKE -> ALL.brake;
            case KeyBindings.LEFT -> ALL.left;
            case KeyBindings.RIGHT -> ALL.right;
            case KeyBindings.ACTION -> ALL.action;
            case KeyBindings.PIT -> PitKeys.ALL;
            case KeyBindings.VOTE -> ALL.vote;
            case KeyBindings.LOOK_BACK -> ALL.lookBack;
            default -> throw new IllegalArgumentException("control " + control);
        };
        keys[0] = key;
    }

    @Override
    public boolean voteHeld() { return any(vote); }

    @Override
    public boolean lookBackHeld() { return any(lookBack); }

    private static boolean any(int[] keys) {
        for (int k : keys) if (Gdx.input.isKeyPressed(k)) return true;
        return false;
    }
}
