package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;

/**
 * Big party-show text that slams onto the screen ("READY?", "START!", "FINISH!"): scales down
 * from 3x with a bounce, wobbles a little, then zooms away.
 */
public final class Banner {
    private static final float IN = 0.45f, OUT = 0.3f;

    private final Fonts fonts;
    private final TextureFactory tex;
    private final Color tmp = new Color();
    private String text;
    private Color color = Palette.GOLD;
    private float age, hold;

    public Banner(Fonts fonts, TextureFactory tex) {
        this.fonts = fonts;
        this.tex = tex;
    }

    public void show(String text, Color color, float holdSeconds) {
        this.text = text;
        this.color = color;
        this.hold = holdSeconds;
        age = 0;
    }

    public boolean isShowing() { return text != null; }

    public void update(float delta) {
        if (text == null) return;
        age += delta;
        if (age > IN + hold + OUT) text = null;
    }

    public void draw(Batch batch, float cx, float cy) {
        if (text == null) return;
        float scale, alpha = 1f;
        if (age < IN) {
            scale = 3f - 2f * Interpolation.bounceOut.apply(age / IN);
            alpha = Math.min(1f, age / 0.12f);
        } else if (age < IN + hold) {
            scale = 1f + 0.04f * MathUtils.sin((age - IN) * 12f) * (1 - (age - IN) / Math.max(hold, 0.01f));
        } else {
            float t = (age - IN - hold) / OUT;
            scale = 1f + t * 1.5f;
            alpha = 1 - t;
        }
        // a dark slab behind the words so they read on any background
        float slab = Math.min(1f, age / 0.2f) * alpha;
        batch.setColor(tmp.set(Palette.BG_DEEP).mul(1, 1, 1, 0.55f * slab));
        batch.draw(tex.white, 0, cy - 70, 960, 140);
        batch.setColor(tmp.set(color).mul(1, 1, 1, 0.9f * slab));
        batch.draw(tex.white, 0, cy + 66, 960, 4);
        batch.draw(tex.white, 0, cy - 70, 960, 4);
        batch.setColor(Color.WHITE);

        BitmapFont font = fonts.get(FontStyle.TITLE_96);
        float old = font.getData().scaleX;
        font.getData().setScale(old * scale);
        fonts.drawCentered(batch, FontStyle.TITLE_96, text, cx, cy, tmp.set(color).mul(1, 1, 1, alpha));
        font.getData().setScale(old);
    }
}
