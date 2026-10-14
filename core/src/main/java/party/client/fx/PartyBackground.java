package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import party.client.services.Palette;

/** The shared menu backdrop: drifting colour glows, a dot grid and a vignette (docs/05 §7). */
public final class PartyBackground {
    private static final float W = 960, H = 540;
    private static final int GLOWS = 6;
    private static final int GRID = 32;

    private final TextureFactory tex;
    private final float[] radius = new float[GLOWS], alpha = new float[GLOWS];
    private final float[] periodX = new float[GLOWS], periodY = new float[GLOWS], phase = new float[GLOWS];
    private final Color tmp = new Color();
    private float time;

    public PartyBackground(TextureFactory tex) {
        this.tex = tex;
        for (int i = 0; i < GLOWS; i++) {
            radius[i] = MathUtils.random(180f, 320f);
            alpha[i] = MathUtils.random(0.10f, 0.16f);
            periodX[i] = MathUtils.random(18f, 40f);
            periodY[i] = MathUtils.random(18f, 40f);
            phase[i] = MathUtils.random(MathUtils.PI2);
        }
    }

    public void update(float delta) {
        time += delta;
    }

    public void draw(Batch batch) {
        batch.setColor(Palette.BG);
        batch.draw(tex.white, 0, 0, W, H);
        for (int i = 0; i < GLOWS; i++) {
            float x = W / 2 + MathUtils.sin(time * MathUtils.PI2 / periodX[i] + phase[i]) * W * 0.42f;
            float y = H / 2 + MathUtils.cos(time * MathUtils.PI2 / periodY[i] + phase[i] * 1.7f) * H * 0.42f;
            tmp.set(Palette.player(i)).a = alpha[i];
            batch.setColor(tmp);
            batch.draw(tex.glow, x - radius[i], y - radius[i], radius[i] * 2, radius[i] * 2);
        }
        tmp.set(Palette.STROKE).a = 0.35f;
        batch.setColor(tmp);
        for (int x = GRID / 2; x < W; x += GRID) {
            for (int y = GRID / 2; y < H; y += GRID) batch.draw(tex.white, x - 1, y - 1, 2, 2);
        }
        batch.setColor(Color.WHITE);
        batch.draw(tex.vignette, 0, 0, W, H);
    }
}
