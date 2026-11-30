package evogen.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FramePacerTest {
    @Test void fastEnoughForTheDisplayIsNotCapped() {
        assertEquals(FramePacer.uncapped(144), FramePacer.choose(144, 1f / 144));
        assertEquals(FramePacer.uncapped(60), FramePacer.choose(60, 0.0165f));
    }

    @Test void slowFramesLockToAWholeDivisorOfTheRefresh() {
        assertEquals(48, FramePacer.choose(144, 0.0165f), "measured: Intel UHD, 144 Hz");
        assertEquals(72, FramePacer.choose(144, 0.0110f));
        assertEquals(60, FramePacer.choose(120, 0.0120f));
    }

    @Test void neverCapsBelowTheFloor() {
        assertEquals(FramePacer.uncapped(60), FramePacer.choose(60, 0.022f), "30 fps would be worse");
    }

    @Test void decidesOnceAfterSettlingAndMeasuring() {
        FramePacer p = new FramePacer(144);
        float dt = 0.0165f;
        int frames = 0;
        boolean changed = false;
        while (!p.decided() && frames < 10_000) {
            changed |= p.frame(dt);
            frames++;
        }
        assertTrue(changed);
        assertEquals(48, p.cap());
        assertTrue(frames * dt >= FramePacer.SETTLE_SECONDS + FramePacer.MEASURE_SECONDS - dt);
        p.restart();
        assertEquals(FramePacer.uncapped(144), p.cap());
        p.stop();
        assertTrue(p.decided());
    }
}
