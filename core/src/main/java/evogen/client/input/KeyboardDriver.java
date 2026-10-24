package evogen.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import evogen.common.game.race.Buttons;

/**
 * Keyboard driving layouts. {@link #ALL} is the single-player default (both layouts at once);
 * split-screen gives each local driver half the keyboard.
 */
public enum KeyboardDriver implements DriverInput {
    ALL(new int[] {Keys.W, Keys.UP}, new int[] {Keys.SPACE, Keys.S, Keys.DOWN}, new int[] {Keys.A, Keys.LEFT},
            new int[] {Keys.D, Keys.RIGHT}, new int[] {Keys.E, Keys.SHIFT_LEFT, Keys.SHIFT_RIGHT}),
    WASD(new int[] {Keys.W}, new int[] {Keys.S, Keys.SPACE}, new int[] {Keys.A}, new int[] {Keys.D},
            new int[] {Keys.E, Keys.SHIFT_LEFT}),
    ARROWS(new int[] {Keys.UP}, new int[] {Keys.DOWN}, new int[] {Keys.LEFT}, new int[] {Keys.RIGHT},
            new int[] {Keys.SHIFT_RIGHT, Keys.CONTROL_RIGHT});

    private final int[] throttle, brake, left, right, action;

    KeyboardDriver(int[] throttle, int[] brake, int[] left, int[] right, int[] action) {
        this.throttle = throttle;
        this.brake = brake;
        this.left = left;
        this.right = right;
        this.action = action;
    }

    @Override
    public int buttons() {
        int b = 0;
        if (any(throttle)) b |= Buttons.THROTTLE;
        if (any(brake)) b |= Buttons.BRAKE;
        if (any(left)) b |= Buttons.LEFT;
        if (any(right)) b |= Buttons.RIGHT;
        if (any(action)) b |= Buttons.ACTION;
        return b;
    }

    private static boolean any(int[] keys) {
        for (int k : keys) if (Gdx.input.isKeyPressed(k)) return true;
        return false;
    }
}
