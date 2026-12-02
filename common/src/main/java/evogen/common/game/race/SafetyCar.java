package evogen.common.game.race;

/**
 * The virtual safety car (E-GAME-14): while it is out every car is held to {@link #SPEED} (about 40 % of top speed).
 * The server applies {@link #limit} to each car's input before stepping it and records the limited input, so a replay
 * needs nothing else; the predictor applies it over the window the server announced (EVENT 8 FLAG).
 */
public final class SafetyCar {
    private SafetyCar() {}

    public static final int SPEED = CarSim.MAX_SPEED * 40 / 100;
    /** Over the limit by more than this, the car brakes; under it, it may use the throttle up to the limit. */
    private static final int MARGIN = CarSim.MAX_SPEED / 20;
    private static final int LIGHT_BRAKE = 6;

    public static int limit(int buttons, CarState s) {
        if (s.speed <= SPEED) return buttons & ~Buttons.ACTION;   // no DRS or ERS behind the safety car
        int steer = Buttons.steer(buttons);
        boolean action = false;   // no DRS or ERS behind the safety car
        int brake = s.speed > SPEED + MARGIN ? Math.max(LIGHT_BRAKE, Buttons.brake(buttons)) : Buttons.brake(buttons);
        return Buttons.analog(0, brake, steer, action) | (buttons & Buttons.PIT);
    }
}
