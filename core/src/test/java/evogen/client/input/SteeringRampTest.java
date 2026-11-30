package evogen.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import evogen.common.game.race.Buttons;
import org.junit.jupiter.api.Test;

class SteeringRampTest {
    @Test void heldKeyBuildsUpToFullLock() {
        SteeringRamp r = new SteeringRamp();
        int[] seen = new int[SteeringRamp.ticksToFull() + 1];
        for (int i = 0; i < seen.length; i++) seen[i] = Buttons.steer(r.apply(Buttons.THROTTLE | Buttons.LEFT));
        assertEquals(SteeringRamp.START, seen[0]);
        assertEquals(Buttons.STEER_FULL, seen[SteeringRamp.ticksToFull() - 1]);
        assertEquals(Buttons.STEER_FULL, seen[seen.length - 1]);
        assertEquals(Buttons.PEDAL_FULL, Buttons.throttle(r.apply(Buttons.THROTTLE | Buttons.LEFT)), "pedals untouched");
    }

    @Test void releaseAndReversalAreImmediate() {
        SteeringRamp r = new SteeringRamp();
        for (int i = 0; i < 5; i++) r.apply(Buttons.LEFT);
        assertEquals(Buttons.THROTTLE, r.apply(Buttons.THROTTLE), "no steering key: plain buttons");
        for (int i = 0; i < 5; i++) r.apply(Buttons.LEFT);
        assertEquals(-SteeringRamp.START, Buttons.steer(r.apply(Buttons.RIGHT)));
    }

    @Test void padInputPassesThrough() {
        SteeringRamp r = new SteeringRamp();
        int pad = Buttons.analog(4, 0, -33, false);
        assertEquals(pad, r.apply(pad));
    }
}
