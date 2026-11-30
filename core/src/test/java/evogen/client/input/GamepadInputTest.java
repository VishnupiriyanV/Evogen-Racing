package evogen.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import evogen.common.game.race.Buttons;
import org.junit.jupiter.api.Test;

class GamepadInputTest {
    @Test
    void stickInsideDeadzoneDoesNotSteer() {
        assertEquals(0, GamepadInput.toButtons(0.2f, 0, 0, false, false, false, false, false));
        assertEquals(Buttons.LEFT, GamepadInput.toButtons(-0.5f, 0, 0, false, false, false, false, false));
        assertEquals(Buttons.RIGHT, GamepadInput.toButtons(0.5f, 0, 0, false, false, false, false, false));
    }

    @Test
    void triggersAndButtonsMapToDigitalBits() {
        assertEquals(Buttons.THROTTLE | Buttons.BRAKE,
                GamepadInput.toButtons(0, 0.8f, 0.5f, false, false, false, false, false));
        assertEquals(Buttons.THROTTLE | Buttons.ACTION | Buttons.LEFT,
                GamepadInput.toButtons(0, 0, 0, true, false, true, false, true));
        assertEquals(0, GamepadInput.toButtons(0, 0.1f, 0.2f, false, false, false, false, false));
    }

    @Test
    void triggerTravelSetsThePedalLevel() {
        int half = GamepadInput.toInput(0, 0.5f, 0, false, false, false, false, false);
        assertEquals(7, Buttons.throttle(half), "(0.5 - deadzone) of the travel past it");
        assertEquals(0, Buttons.brake(half));
        int full = GamepadInput.toInput(0, 0.97f, 0.97f, false, false, false, false, false);
        assertEquals(Buttons.PEDAL_FULL, Buttons.throttle(full));
        assertEquals(Buttons.PEDAL_FULL, Buttons.brake(full));
        assertEquals(0, GamepadInput.toInput(0, -1f, -1f, false, false, false, false, false), "-1 rest reads idle");
    }

    @Test
    void stickSteersProportionallyLeftPositive() {
        assertEquals(Buttons.STEER_FULL, Buttons.steer(GamepadInput.toInput(-1f, 0, 0, false, false, false, false, false)));
        assertEquals(-Buttons.STEER_FULL, Buttons.steer(GamepadInput.toInput(1f, 0, 0, false, false, false, false, false)));
        int small = Buttons.steer(GamepadInput.toInput(-0.4f, 0, 0, false, false, false, false, false));
        assertEquals(true, small > 0 && small < Buttons.STEER_FULL / 2, "curved: " + small);
        assertEquals(0, GamepadInput.toInput(0.08f, 0, 0, false, false, false, false, false), "inside the deadzone");
        assertEquals(Buttons.STEER_FULL, Buttons.steer(GamepadInput.toInput(0, 0, 0, true, false, false, false, false)));
    }

    @Test
    void buttonsGiveFullLevels() {
        int in = GamepadInput.toInput(0, 0, 0, false, false, true, false, true);
        assertEquals(Buttons.PEDAL_FULL, Buttons.throttle(in));
        assertEquals(Buttons.ACTION, in & Buttons.ACTION);
    }
}
