package evogen.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import evogen.client.services.Palette;

/**
 * The menus' backdrop: a graphite gradient, a faint cyan horizon glow and a few thin diagonal "speed lines"
 * drifting slowly, under the vignette. Deliberately quiet: it should read as a broadcast set, not a party.
 */
public final class MenuBackground {
    private static final float W = 960, H = 540;
    private static final int BANDS = 27;
    private static final int LINES = 9;
    private static final float LINE_TILT_DEG = -26f, LINE_LENGTH = 900f, LINE_SPACING = 150f, LINE_SPEED = 14f;
    private static final float LINE_ALPHA = 0.045f, HORIZON_ALPHA = 0.08f, HORIZON_Y = 150f;
    private static final float[] LINE_WIDTH = {1, 3, 1, 6, 1, 2, 10, 1, 3};

    private final TextureFactory tex;
    private final Color tmp = new Color();
    private float time;

    public MenuBackground(TextureFactory tex) {
        this.tex = tex;
    }

    public void update(float delta) {
        time += delta;
    }

    public void draw(Batch batch) {
        float band = H / BANDS;
        for (int i = 0; i < BANDS; i++) {
            batch.setColor(tmp.set(Palette.BG_DEEP).lerp(Palette.BG, i / (float) (BANDS - 1)));
            batch.draw(tex.white, 0, i * band, W, band + 1);
        }
        batch.setColor(tmp.set(Palette.CTA).mul(1, 1, 1, HORIZON_ALPHA));
        batch.draw(tex.glow, -W * 0.25f, HORIZON_Y - 160, W * 1.5f, 320);

        batch.setColor(tmp.set(Palette.TEXT).mul(1, 1, 1, LINE_ALPHA));
        for (int i = 0; i < LINES; i++) {
            // each line wraps on its own over the whole set, so lines of different widths never jump
            float x = (i * LINE_SPACING + time * LINE_SPEED) % (LINES * LINE_SPACING) - 450;
            batch.draw(tex.white, x, -60, 0, 0, LINE_WIDTH[i], LINE_LENGTH, 1, 1, LINE_TILT_DEG);
        }
        batch.setColor(Color.WHITE);
        batch.draw(tex.vignette, 0, 0, W, H);
    }
}
