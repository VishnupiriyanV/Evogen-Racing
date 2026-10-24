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
}
