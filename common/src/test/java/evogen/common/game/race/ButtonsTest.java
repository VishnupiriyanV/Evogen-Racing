package evogen.common.game.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ButtonsTest {
    @Test void digitalButtonsReadAsFullLevels() {
        int in = Buttons.THROTTLE | Buttons.LEFT;
        assertEquals(Buttons.PEDAL_FULL, Buttons.throttle(in));
        assertEquals(0, Buttons.brake(in));
        assertEquals(Buttons.STEER_FULL, Buttons.steer(in));
        assertEquals(-Buttons.STEER_FULL, Buttons.steer(Buttons.RIGHT));
        assertEquals(0, Buttons.steer(Buttons.LEFT | Buttons.RIGHT), "both arrows cancel");
    }

    @Test void analogLevelsRoundTripAndSetMatchingBits() {
        int in = Buttons.analog(7, 3, -90, true);
        assertTrue(Buttons.isAnalog(in));
        assertEquals(7, Buttons.throttle(in));
        assertEquals(3, Buttons.brake(in));
        assertEquals(-90, Buttons.steer(in));
        assertEquals(Buttons.THROTTLE | Buttons.BRAKE | Buttons.RIGHT | Buttons.ACTION, in & Buttons.DIGITAL_BITS);
        assertTrue(in > 0, "fits in the low 24 bits");
    }

    @Test void analogClampsOutOfRangeLevels() {
        int in = Buttons.analog(99, -4, -300, false);
        assertEquals(Buttons.PEDAL_FULL, Buttons.throttle(in));
        assertEquals(0, Buttons.brake(in));
        assertEquals(-Buttons.STEER_FULL, Buttons.steer(in));
    }

    @Test void sanitizeDropsStrayBitsAndFixesInconsistentDigitalBits() {
        assertEquals(Buttons.THROTTLE, Buttons.sanitize(Buttons.THROTTLE | 1 << 5 | 1 << 24));
        assertEquals(Buttons.THROTTLE | Buttons.PIT, Buttons.sanitize(Buttons.THROTTLE | Buttons.PIT), "bit 7 is the box button");
        // analog word claiming BRAKE with brake level 0 and steer -128
        int forged = Buttons.ANALOG | Buttons.BRAKE | 5 << 8 | 0x80 << 16;
        int clean = Buttons.sanitize(forged);
        assertEquals(0, Buttons.brake(clean));
        assertEquals(0, clean & Buttons.BRAKE);
        assertEquals(-Buttons.STEER_FULL, Buttons.steer(clean));
        assertEquals(5, Buttons.throttle(clean));
    }

    @Test void mergeKeepsDigitalOrAndTakesTheDeeperAnalogPress() {
        assertEquals(Buttons.THROTTLE | Buttons.LEFT, Buttons.merge(Buttons.THROTTLE, Buttons.LEFT));
        int pad = Buttons.analog(6, 0, 40, false);
        int m = Buttons.merge(pad, Buttons.BRAKE);
        assertEquals(6, Buttons.throttle(m));
        assertEquals(Buttons.PEDAL_FULL, Buttons.brake(m));
        assertEquals(40, Buttons.steer(m));
        assertEquals(0, Buttons.steer(Buttons.merge(Buttons.analog(0, 0, 50, false), Buttons.analog(0, 0, -50, false))));
        assertEquals(pad, Buttons.merge(pad, 0));
    }
}
