package party.client.overlay;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.utils.Align;
import party.client.fx.TextureFactory;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;

/**
 * The "?" button in the bottom-left corner of every screen, and the how-to-play panel it opens (also
 * F1): the rules of whatever is on screen, its controls, and the global keys.
 */
public final class HelpOverlay {
    /** The button, in virtual 960x540 coordinates. */
    public static final float BUTTON_X = 12, BUTTON_Y = 12, BUTTON_SIZE = 34;

    private static final String[][] KEYS = {
            {"F1", "help"}, {"F2", "screenshot"}, {"F3", "network graph"}, {"F4", "debug view"},
            {"F5", "network preset"}, {"F6", "UDP / TCP"}, {"F7", "CSV capture"}, {"F11", "fullscreen"}};
    private static final float X = 80, Y = 36, W = 800, H = 468;
    private static final float LEFT = X + 32, RIGHT = X + 520;
    private static final float ROW = 22, SMALL_ROW = 18;
    private static final float NAME_GAP = 16, CONTROL_DESC_DX = 112, KEY_DESC_DX = 44;

    private final Color tmp = new Color();

    /** True if the virtual point (x, y) is on the button. */
    public static boolean hitsButton(float x, float y) {
        return x >= BUTTON_X && x <= BUTTON_X + BUTTON_SIZE && y >= BUTTON_Y && y <= BUTTON_Y + BUTTON_SIZE;
    }

    public void drawButton(Batch batch, Fonts fonts, TextureFactory tex, boolean hover, boolean open) {
        float r = BUTTON_SIZE / 2, cx = BUTTON_X + r, cy = BUTTON_Y + r;
        batch.setColor(hover || open ? Palette.CTA : tmp.set(Palette.PANEL_LIGHT).mul(1, 1, 1, 0.9f));
        batch.draw(tex.circle, cx - r, cy - r, BUTTON_SIZE, BUTTON_SIZE);
        batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.95f));
        batch.draw(tex.circle, cx - r + 3, cy - r + 3, BUTTON_SIZE - 6, BUTTON_SIZE - 6);
        batch.setColor(Color.WHITE);
        fonts.drawCentered(batch, FontStyle.TITLE_32, "?", cx, cy + 1, hover || open ? Palette.CTA : Palette.TEXT);
    }

    public void draw(Batch batch, Fonts fonts, TextureFactory tex, HowToPlay page, Color accent) {
        batch.setColor(tmp.set(0, 0, 0, 0.6f));
        batch.draw(tex.white, 0, 0, 960, 540);
        batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.98f));
        tex.roundedPatch(18).draw(batch, X, Y, W, H);
        batch.setColor(accent);
        tex.roundedPatch(3).draw(batch, X + 14, Y + H - 82, 6, 60);
        batch.setColor(Color.WHITE);

        float top = Y + H;
        fonts.draw(batch, FontStyle.TITLE_32, page.title(), LEFT, top - 22, Palette.TEXT, Align.left);
        fonts.draw(batch, FontStyle.BODY_16, page.teaser(), LEFT, top - 62, Palette.TEXT_MUTED, Align.left);

        float y = heading(batch, fonts, "HOW IT WORKS", LEFT, top - 96, accent);
        for (String line : page.rules()) {
            fonts.draw(batch, FontStyle.BODY_16, line, LEFT, y, Palette.TEXT, Align.left);
            y -= ROW;
        }
        y = heading(batch, fonts, page.extrasTitle(), LEFT, y - 10, accent);
        float nameW = 0;
        for (String[] e : page.extras()) nameW = Math.max(nameW, fonts.width(FontStyle.BODY_16, e[0]));
        for (String[] e : page.extras()) {
            fonts.draw(batch, FontStyle.BODY_16, e[0], LEFT, y, Palette.GOLD, Align.left);
            fonts.draw(batch, FontStyle.BODY_16, e[1], LEFT + nameW + NAME_GAP, y, Palette.TEXT, Align.left);
            y -= ROW;
        }

        y = heading(batch, fonts, "CONTROLS", RIGHT, top - 96, accent);
        for (String[] c : page.controls()) {
            fonts.draw(batch, FontStyle.BODY_16, c[0], RIGHT, y, Palette.CTA, Align.left);
            fonts.draw(batch, FontStyle.BODY_16, c[1], RIGHT + CONTROL_DESC_DX, y, Palette.TEXT, Align.left);
            y -= ROW;
        }
        y = heading(batch, fonts, "KEYS", RIGHT, y - 10, accent);
        for (String[] k : KEYS) {
            fonts.draw(batch, FontStyle.MONO_14, k[0], RIGHT, y, Palette.CTA, Align.left);
            fonts.draw(batch, FontStyle.MONO_14, k[1], RIGHT + KEY_DESC_DX, y, Palette.TEXT_MUTED, Align.left);
            y -= SMALL_ROW;
        }

        fonts.draw(batch, FontStyle.BODY_16, "Click anywhere, F1 or Esc to close", 480, Y + 30, Palette.TEXT_MUTED, Align.center);
    }

    private float heading(Batch batch, Fonts fonts, String text, float x, float y, Color accent) {
        fonts.draw(batch, FontStyle.BODY_16, text, x, y, accent, Align.left);
        return y - 26;
    }
}
