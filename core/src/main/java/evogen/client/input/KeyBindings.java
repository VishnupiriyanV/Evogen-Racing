package evogen.client.input;

import com.badlogic.gdx.Input.Keys;
import evogen.client.services.Settings;

/**
 * The driving keys a player can rebind from the in-race menu (CONTROLS). Each control has one main key, saved in the
 * preferences; the arrows, Space and Shift keep working beside it, and the pad is not affected.
 */
public final class KeyBindings {
    private KeyBindings() {}

    public static final int THROTTLE = 0, BRAKE = 1, LEFT = 2, RIGHT = 3, ACTION = 4, PIT = 5, VOTE = 6, LOOK_BACK = 7,
            COUNT = 8;
    public static final String[] LABELS = {"Throttle", "Brake", "Steer left", "Steer right", "Overtake / DRS",
            "Box / pick tyres", "Vote", "Look behind"};
    private static final String[] IDS = {"throttle", "brake", "left", "right", "action", "pit", "vote", "lookBack"};
    private static final int[] DEFAULTS = {Keys.W, Keys.S, Keys.A, Keys.D, Keys.E, Keys.P, Keys.V, Keys.B};
    /** Keys the game already uses for something else: never a driving key. */
    private static final int[] RESERVED = {Keys.ESCAPE, Keys.C, Keys.F1, Keys.F2, Keys.F3, Keys.F4, Keys.F5, Keys.F6,
            Keys.F7, Keys.F8, Keys.F9, Keys.F10, Keys.F11, Keys.ENTER,
            Keys.LEFT_BRACKET, Keys.RIGHT_BRACKET};

    private static final int[] current = DEFAULTS.clone();

    /** At start-up: the saved keys onto the keyboard layout. */
    public static void load(Settings s) {
        for (int i = 0; i < COUNT; i++) apply(i, s.key(IDS[i], DEFAULTS[i]));
    }

    public static int key(int control) { return current[control]; }

    public static String keyName(int control) {
        String n = Keys.toString(current[control]);
        return n != null ? n.toUpperCase() : "?";
    }

    public static boolean reserved(int key) {
        for (int r : RESERVED) if (r == key) return true;
        return false;
    }

    /**
     * Binds {@code key} to {@code control}; a control that had this key takes the old key of {@code control} (a
     * swap, so no two controls share a key). False for a reserved key.
     */
    public static boolean bind(Settings s, int control, int key) {
        if (reserved(key)) return false;
        int old = current[control];
        for (int i = 0; i < COUNT; i++) {
            if (i != control && current[i] == key) {
                apply(i, old);
                s.setKey(IDS[i], old);
            }
        }
        apply(control, key);
        s.setKey(IDS[control], key);
        return true;
    }

    public static void reset(Settings s) {
        for (int i = 0; i < COUNT; i++) {
            apply(i, DEFAULTS[i]);
            s.setKey(IDS[i], DEFAULTS[i]);
        }
    }

    private static void apply(int control, int key) {
        current[control] = key;
        KeyboardDriver.bindPrimary(control, key);
    }
}
