package evogen.client.input;

/** Where one driver's buttons come from each 30 Hz tick: a keyboard layout, a gamepad, or both merged. */
@FunctionalInterface
public interface DriverInput {
    /** Current {@link evogen.common.game.race.Buttons} bits; polled on the render thread. */
    int buttons();

    static DriverInput merge(DriverInput a, DriverInput b) {
        return () -> a.buttons() | b.buttons();
    }
}
