package party.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.MathUtils;
import party.client.fx.TextureFactory;
import party.client.services.Palette;

/** A glowing neon car seen from above (docs/games/30 §8). Batch only, no allocation. */
public final class CarRenderer {
    public static final float LENGTH = 28, WIDTH = 15;

    private final TextureFactory tex;
    private final TextureRegion badge0, badge1, badge2, badge3, glow;
    private final Color tmp = new Color();

    public CarRenderer(TextureFactory tex) {
        this.tex = tex;
        badge0 = new TextureRegion(tex.badges[0]);
        badge1 = new TextureRegion(tex.badges[1]);
        badge2 = new TextureRegion(tex.badges[2]);
        badge3 = new TextureRegion(tex.badges[3]);
        glow = new TextureRegion(tex.glow);
    }

    /** headingRad: 0 = east, counter-clockwise. glowScale: 1 normal, bigger for my own car. */
    public void draw(Batch b, float x, float y, float headingRad, int colorIdx, float alpha, float glowScale, boolean braking) {
        Color c = Palette.player(colorIdx);
        float deg = headingRad * MathUtils.radiansToDegrees;
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        b.setColor(tmp.set(c).mul(1, 1, 1, 0.55f * alpha));
        float gw = 70 * glowScale, gh = 50 * glowScale;
        b.draw(glow, x - gw / 2, y - gh / 2, gw / 2, gh / 2, gw, gh, 1, 1, deg);
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        b.setColor(tmp.set(c).mul(1, 1, 1, alpha));
        b.draw(tex.white, x - LENGTH / 2, y - WIDTH / 2, LENGTH / 2, WIDTH / 2, LENGTH, WIDTH, 1, 1, deg);
        // rounded corners: four small circles at the body corners
        float cos = MathUtils.cosDeg(deg), sin = MathUtils.sinDeg(deg);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                float lx = sx * (LENGTH / 2 - 2), ly = sy * (WIDTH / 2 - 2);
                b.draw(tex.circle, x + lx * cos - ly * sin - 3, y + lx * sin + ly * cos - 3, 6, 6);
            }
        }
        // windshield in the front third
        b.setColor(tmp.set(c).lerp(Color.BLACK, 0.55f).mul(1, 1, 1, alpha));
        float wx = LENGTH * 0.18f;
        b.draw(tex.white, x + wx * cos - 3.5f, y + wx * sin - 5.5f, 3.5f, 5.5f, 7, 11, 1, 1, deg);
        // headlights and brake lights
        b.setColor(tmp.set(1, 1, 1, alpha));
        for (int s = -1; s <= 1; s += 2) {
            float hx = LENGTH / 2 - 1, hy = s * (WIDTH / 2 - 3);
            b.draw(tex.circle, x + hx * cos - hy * sin - 2, y + hx * sin + hy * cos - 2, 4, 4);
        }
        if (braking) {
            b.setColor(tmp.set(Palette.DANGER).mul(1, 1, 1, alpha));
            for (int s = -1; s <= 1; s += 2) {
                float hx = -LENGTH / 2 + 1, hy = s * (WIDTH / 2 - 3);
                b.draw(tex.circle, x + hx * cos - hy * sin - 2.5f, y + hx * sin + hy * cos - 2.5f, 5, 5);
            }
        }
        // seat badge on the roof, dark so it reads on the colour
        b.setColor(tmp.set(Palette.BG_DEEP).mul(1, 1, 1, 0.8f * alpha));
        TextureRegion badge = switch (Math.floorMod(colorIdx, 4)) {
            case 0 -> badge0;
            case 1 -> badge1;
            case 2 -> badge2;
            default -> badge3;
        };
        float bx = -LENGTH * 0.18f;
        b.draw(badge, x + bx * cos - 3, y + bx * sin - 3, 3, 3, 6, 6, 1, 1, deg - 90);
        b.setColor(Color.WHITE);
    }

    /** Dashed outline: the car is being guessed (extrapolated) or frozen. F4 only. */
    public void drawDashed(Batch b, float x, float y, float headingRad, Color color) {
        float deg = headingRad * MathUtils.radiansToDegrees;
        float cos = MathUtils.cosDeg(deg), sin = MathUtils.sinDeg(deg);
        b.setColor(color);
        float hl = LENGTH / 2 + 4, hw = WIDTH / 2 + 4;
        for (int i = 0; i < 8; i++) {
            float t = i / 8f;
            // walk the rectangle perimeter, drawing every other piece
            float[] p = perimeter(t, hl, hw);
            b.draw(tex.white, x + p[0] * cos - p[1] * sin - 2, y + p[0] * sin + p[1] * cos - 2, 4, 4);
        }
        b.setColor(Color.WHITE);
    }

    private final float[] per = new float[2];

    private float[] perimeter(float t, float hl, float hw) {
        float total = 4 * (hl + hw), d = t * total;
        if (d < 2 * hl) { per[0] = -hl + d; per[1] = hw; }
        else if ((d -= 2 * hl) < 2 * hw) { per[0] = hl; per[1] = hw - d; }
        else if ((d -= 2 * hw) < 2 * hl) { per[0] = hl - d; per[1] = -hw; }
        else { d -= 2 * hl; per[0] = -hl; per[1] = -hw + d; }
        return per;
    }
}
