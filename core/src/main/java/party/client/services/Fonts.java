package party.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Disposable;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import party.common.util.Log;

/**
 * FreeType fonts generated at twice their virtual size and drawn at half scale, so text stays
 * crisp up to 1080p. A missing TTF falls back to libGDX's built-in font.
 */
public final class Fonts implements Disposable {
    private static final String EXTRA_CHARS = "·…×–—";
    private static final float BUILTIN_SIZE = 15f;

    private final Map<FontStyle, BitmapFont> fonts = new EnumMap<>(FontStyle.class);
    private final GlyphLayout layout = new GlyphLayout();

    public void load() {
        Map<String, FreeTypeFontGenerator> generators = new HashMap<>();
        for (FontStyle style : FontStyle.values()) {
            FileHandle file = Gdx.files.internal(style.file);
            BitmapFont font;
            if (file.exists()) {
                FreeTypeFontGenerator gen = generators.computeIfAbsent(style.file, f -> new FreeTypeFontGenerator(file));
                font = gen.generateFont(parameters(style));
                font.getData().setScale(0.5f);
            } else {
                font = new BitmapFont();
                font.getData().setScale(style.virtualSize / BUILTIN_SIZE);
                borrowGlyphs(font.getData());
                font.getRegion().getTexture().setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            }
            font.setUseIntegerPositions(false);
            fonts.put(style, font);
        }
        java.util.Set<String> missing = new java.util.TreeSet<>();
        for (FontStyle style : FontStyle.values()) {
            if (!Gdx.files.internal(style.file).exists()) missing.add(style.file);
        }
        for (String f : missing) Log.info("[Assets] missing: %s (using built-in font)", f);
        generators.values().forEach(FreeTypeFontGenerator::dispose);
    }

    /** The built-in font has no typographic punctuation; reuse plain glyphs so nothing shows a box. */
    private static void borrowGlyphs(BitmapFont.BitmapFontData data) {
        char[][] pairs = {{'\u2014', '-'}, {'\u2013', '-'}, {'\u00b7', '.'}, {'\u2026', '.'}, {'\u00d7', 'x'}, {'\u00b1', '+'}};
        for (char[] p : pairs) {
            BitmapFont.Glyph g = data.getGlyph(p[1]);
            if (g != null && data.getGlyph(p[0]) == null) data.setGlyph(p[0], g);
        }
    }

    private static FreeTypeFontGenerator.FreeTypeFontParameter parameters(FontStyle style) {
        FreeTypeFontGenerator.FreeTypeFontParameter p = new FreeTypeFontGenerator.FreeTypeFontParameter();
        p.size = style.virtualSize * 2;
        p.minFilter = Texture.TextureFilter.Linear;
        p.magFilter = Texture.TextureFilter.Linear;
        p.characters = FreeTypeFontGenerator.DEFAULT_CHARS + EXTRA_CHARS;
        if (style.title) {
            p.borderWidth = 2;
            p.borderColor = new Color(0x0E0B16CC);
            p.shadowOffsetY = 3;
            p.shadowColor = new Color(0, 0, 0, 0.4f);
        }
        return p;
    }

    public BitmapFont get(FontStyle style) {
        return fonts.get(style);
    }

    /** Draws text with the given alignment (Align.left/center/right) at baseline-top y. */
    public void draw(Batch batch, FontStyle style, CharSequence text, float x, float y, Color color, int align) {
        BitmapFont font = fonts.get(style);
        font.setColor(color);
        layout.setText(font, text);
        float dx = Align.isCenterHorizontal(align) ? -layout.width / 2 : Align.isRight(align) ? -layout.width : 0;
        font.draw(batch, layout, x + dx, y);
    }

    /** Draws text vertically centred on y. */
    public void drawCentered(Batch batch, FontStyle style, CharSequence text, float x, float y, Color color) {
        BitmapFont font = fonts.get(style);
        font.setColor(color);
        layout.setText(font, text);
        font.draw(batch, layout, x - layout.width / 2, y + layout.height / 2);
    }

    public float width(FontStyle style, CharSequence text) {
        layout.setText(fonts.get(style), text);
        return layout.width;
    }

    public float height(FontStyle style, CharSequence text) {
        layout.setText(fonts.get(style), text);
        return layout.height;
    }

    @Override
    public void dispose() {
        fonts.values().forEach(BitmapFont::dispose);
    }
}
