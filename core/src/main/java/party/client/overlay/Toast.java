package party.client.overlay;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.NinePatch;
import com.badlogic.gdx.math.Interpolation;
import java.util.ArrayList;
import java.util.List;
import party.client.fx.TextureFactory;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;

/** Short messages at the top centre: slide down, stay 2.5 s, fade (max 3 stacked). */
public final class Toast {
    private static final int MAX = 3;
    private static final float SLIDE = 0.2f, STAY = 2.5f, FADE = 0.3f;
    private static final float H = 40, GAP = 8, TOP = 530;

    private record Item(String text, Color color, float[] age) {}

    private final List<Item> items = new ArrayList<>();
    private final Fonts fonts;
    private final TextureFactory tex;
    private final NinePatch patch;
    private final Color tmp = new Color();

    public Toast(Fonts fonts, TextureFactory tex) {
        this.fonts = fonts;
        this.tex = tex;
        this.patch = tex.roundedPatch(12);
    }

    public void show(String text) {
        show(text, Palette.VIOLET);
    }

    public void show(String text, Color accent) {
        if (items.size() >= MAX) items.remove(0);
        items.add(new Item(text, accent, new float[1]));
    }

    public void update(float delta) {
        for (Item it : items) it.age[0] += delta;
        items.removeIf(it -> it.age[0] > SLIDE + STAY + FADE);
    }

    public void draw(Batch batch) {
        float y = TOP;
        for (Item it : items) {
            float age = it.age[0];
            float slide = Interpolation.pow2Out.apply(Math.min(1f, age / SLIDE));
            float alpha = age < SLIDE + STAY ? 1f : 1f - (age - SLIDE - STAY) / FADE;
            float w = fonts.width(FontStyle.BODY_16, it.text) + 44;
            float x = 480 - w / 2;
            float top = y + (1 - slide) * (H + GAP);
            batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.95f * alpha));
            patch.draw(batch, x, top - H, w, H);
            batch.setColor(tmp.set(it.color).mul(1, 1, 1, alpha));
            batch.draw(tex.white, x + 6, top - H + 8, 4, H - 16);
            fonts.drawCentered(batch, FontStyle.BODY_16, it.text, x + w / 2 + 6, top - H / 2, tmp.set(Palette.TEXT).mul(1, 1, 1, alpha));
            y -= H + GAP;
        }
        batch.setColor(Color.WHITE);
    }
}
