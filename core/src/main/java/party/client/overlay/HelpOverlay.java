package party.client.overlay;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.utils.Align;
import party.client.fx.TextureFactory;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;

/** F1: the key list. */
public final class HelpOverlay {
    private static final String[][] KEYS = {
            {"F1", "this help"}, {"F2", "screenshot"}, {"F3", "network graph"}, {"F4", "debug view"},
            {"F5", "next network preset"}, {"F6", "UDP / TCP transport"}, {"F7", "CSV capture on/off"},
            {"F8", "add a bot (lobby)"}, {"F11", "fullscreen"}, {"[ ]", "interpolation delay (race)"},
            {"Esc", "pause / back"}};
    private static final float W = 420, ROW = 28;

    private final Color tmp = new Color();

    public void draw(Batch batch, Fonts fonts, TextureFactory tex) {
        float h = 90 + KEYS.length * ROW;
        float x = 480 - W / 2, y = 270 - h / 2;
        batch.setColor(tmp.set(0, 0, 0, 0.5f));
        batch.draw(tex.white, 0, 0, 960, 540);
        batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.97f));
        tex.roundedPatch(18).draw(batch, x, y, W, h);
        batch.setColor(Color.WHITE);
        fonts.draw(batch, FontStyle.TITLE_32, "KEYS", 480, y + h - 22, Palette.TEXT, Align.center);
        float ry = y + h - 80;
        for (String[] k : KEYS) {
            fonts.draw(batch, FontStyle.BODY_16, k[0], x + 40, ry, Palette.CTA, Align.left);
            fonts.draw(batch, FontStyle.BODY_16, k[1], x + 120, ry, Palette.TEXT, Align.left);
            ry -= ROW;
        }
    }
}
