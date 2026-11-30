package evogen.client.input;

import evogen.common.game.race.Buttons;

/** Where one driver's buttons come from each 30 Hz tick: a keyboard layout, a gamepad, or both merged. */
@FunctionalInterface
public interface DriverInput {
    /** Current {@link Buttons} input (digital bits, or an analog word); polled on the render thread. */
    int buttons();

    /** Level state of the "vote to end qualifying" key or pad button; the view finds the press edge itself. */
    default boolean voteHeld() { return false; }

    /** Level state of the pad's camera button (keyboards use C, handled as a key press). */
    default boolean cameraHeld() { return false; }

    /** Level state of the "look behind" key or pad button. */
    default boolean lookBackHeld() { return false; }

    /** Pad vibration (no-op for keyboards and pads without rumble). Render thread. */
    default void rumble(int millis, float strength) { }

    static DriverInput merge(DriverInput a, DriverInput b) {
        return new DriverInput() {
            @Override public int buttons() { return Buttons.merge(a.buttons(), b.buttons()); }
            @Override public boolean voteHeld() { return a.voteHeld() || b.voteHeld(); }
            @Override public boolean lookBackHeld() { return a.lookBackHeld() || b.lookBackHeld(); }
            @Override public boolean cameraHeld() { return a.cameraHeld() || b.cameraHeld(); }
            @Override public void rumble(int millis, float strength) {
                a.rumble(millis, strength);
                b.rumble(millis, strength);
            }
        };
    }
}
