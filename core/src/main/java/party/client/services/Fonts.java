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

    // When a project font is missing, a system font rendered by FreeType still looks sharp;
    // the 15 px built-in bitmap font scaled up to 96 px is the last resort.
    private static final String[] SYSTEM_HEAVY = {
            "/usr/share/fonts/noto/NotoSans-Black.ttf", "/usr/share/fonts/noto/NotoSans-Bold.ttf",
            "/usr/share/fonts/liberation/LiberationSans-Bold.ttf", "/usr/share/fonts/TTF/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", "C:/Windows/Fonts/ariblk.ttf",
            "C:/Windows/Fonts/arialbd.ttf", "/System/Library/Fonts/Supplemental/Arial Black.ttf"};
    private static final String[] SYSTEM_BODY = {
            "/usr/share/fonts/noto/NotoSans-Bold.ttf", "/usr/share/fonts/liberation/LiberationSans-Bold.ttf",
            "/usr/share/fonts/TTF/DejaVuSans-Bold.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "C:/Windows/Fonts/arialbd.ttf", "/System/Library/Fonts/Supplemental/Arial Bold.ttf"};
    private static final String[] SYSTEM_MONO = {
            "/usr/share/fonts/noto/NotoSansMono-Regular.ttf", "/usr/share/fonts/liberation/LiberationMono-Regular.ttf",
            "/usr/share/fonts/TTF/DejaVuSansMono.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
            "C:/Windows/Fonts/consola.ttf", "C:/Windows/Fonts/cour.ttf", "/System/Library/Fonts/Menlo.ttc"};

    public void load() {
        Map<String, FreeTypeFontGenerator> generators = new HashMap<>();
        for (FontStyle style : FontStyle.values()) {
            FileHandle file = fontFile(style);
            BitmapFont font;
            if (file != null) {
                FreeTypeFontGenerator gen = generators.computeIfAbsent(file.path(), f -> new FreeTypeFontGenerator(file));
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
        for (String f : missing) {
            FileHandle sys = systemFont(f);
            Log.info("[Assets] missing: %s (using %s)", f, sys != null ? sys.path() : "built-in font");
        }
        generators.values().forEach(FreeTypeFontGenerator::dispose);
    }

    private static FileHandle fontFile(FontStyle style) {
        FileHandle own = Gdx.files.internal(style.file);
        return own.exists() ? own : systemFont(style.file);
    }

    private static FileHandle systemFont(String projectFile) {
        String[] candidates = projectFile.equals(AssetPaths.FONT_MONO) ? SYSTEM_MONO
                : projectFile.equals(AssetPaths.FONT_BODY) ? SYSTEM_BODY : SYSTEM_HEAVY;
        for (String path : candidates) {
            if (path.endsWith(".ttc")) continue; // FreeType collections need a face index; skip them
            FileHandle f = Gdx.files.absolute(path);
            if (f.exists()) return f;
        }
        return null;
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
