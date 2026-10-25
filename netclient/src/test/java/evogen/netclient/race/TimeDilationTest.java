package evogen.netclient.race;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TimeDilationTest {
    @Test void runsFastWhenTheBufferIsEmptyAndSlowWhenItGrows() {
        TimeDilation d = new TimeDilation();
        assertEquals(1.0, d.factor(), "no report yet");
        for (int i = 0; i < 60; i++) d.onReport(0);
        assertEquals(1 - TimeDilation.MAX_STRETCH, d.factor(), 1e-9, "starving: ticks 3 % shorter");
        for (int i = 0; i < 60; i++) d.onReport(9);
        assertEquals(1 + TimeDilation.MAX_STRETCH, d.factor(), 1e-9, "too much queued: 3 % longer");
        for (int i = 0; i < 120; i++) d.onReport((int) TimeDilation.TARGET_BUFFER);
        assertEquals(1.0, d.factor(), 0.001, "on target");
    }

    @Test void ignoresMissingReportsAndCanBeSwitchedOff() {
        TimeDilation d = new TimeDilation();
        d.onReport(-1);
        assertEquals(1.0, d.factor());
        d.onReport(0);
        d.setEnabled(false);
        assertEquals(1.0, d.factor());
    }
}
