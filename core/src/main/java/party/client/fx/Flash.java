package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;

/** Full-screen white flash with decaying alpha. */
public final class Flash {
    private float alpha, start, duration;
    private final Color tmp = new Color();

    public void trigger(float alpha, float durationSec) {
        this.alpha = alpha;
        this.start = alpha;
        this.duration = durationSec;
    }

    public void update(float delta) {
        if (alpha > 0) alpha = Math.max(0, alpha - start * delta / duration);
    }

    public void draw(Batch batch, TextureFactory tex) {
        if (alpha <= 0) return;
        batch.setColor(tmp.set(1, 1, 1, alpha));
        batch.draw(tex.white, 0, 0, 960, 540);
        batch.setColor(Color.WHITE);
    }
}
