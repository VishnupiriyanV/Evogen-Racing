package party.client.fx;

import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.math.MathUtils;

/** Camera shake that decays quadratically; apply before drawing the world, restore after. */
public final class ScreenShake {
    private float amplitude, duration, remaining;
    private float ox, oy;

    public void shake(float amplitudePx, float durationSec) {
        if (amplitudePx >= amplitude * remaining / Math.max(duration, 1e-4f)) {
            amplitude = amplitudePx;
            duration = durationSec;
            remaining = durationSec;
        }
    }

    public void update(float delta) {
        remaining = Math.max(0, remaining - delta);
        if (remaining <= 0) {
            ox = oy = 0;
            return;
        }
        float k = remaining / duration;
        float a = MathUtils.random(MathUtils.PI2);
        ox = MathUtils.cos(a) * amplitude * k * k;
        oy = MathUtils.sin(a) * amplitude * k * k;
    }

    public void apply(Camera camera) {
        camera.position.add(ox, oy, 0);
        camera.update();
    }

    public void restore(Camera camera) {
        camera.position.sub(ox, oy, 0);
        camera.update();
    }
}
