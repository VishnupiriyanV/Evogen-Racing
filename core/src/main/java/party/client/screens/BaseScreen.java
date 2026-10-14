package party.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.utils.Align;
import party.client.MiniPartyGame;
import party.client.services.AssetPaths;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.netclient.NetEvent;

/**
 * Common screen plumbing: a Stage on the shared viewport and batch, the party background, and
 * input routed GlobalKeys first, then the stage, then the screen's own keys.
 */
public abstract class BaseScreen extends ScreenAdapter {
    protected final MiniPartyGame game;
    protected final Stage stage;
    protected float time;
    private final Color tmp = new Color();

    protected BaseScreen(MiniPartyGame game) {
        this.game = game;
        this.stage = new Stage(game.viewport, game.batch);
    }

    @Override
    public void show() {
        Gdx.input.setInputProcessor(new InputMultiplexer(game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) { return onKey(keycode); }
            @Override public boolean keyUp(int keycode) { return onKeyUp(keycode); }
        }));
    }

    @Override
    public void render(float delta) {
        time += delta;
        update(delta);
        game.background.update(delta);
        Batch b = game.batch;
        b.begin();
        if (drawsBackground()) game.background.draw(b);
        drawContent(b, delta);
        b.end();
        // 3D layer (players as Cube Pets) between the 2D content and the overlays
        render3D(delta);
        b.setProjectionMatrix(game.viewport.getCamera().combined);
        b.begin();
        drawOverlay(b, delta);
        b.end();
        stage.act(delta);
        stage.draw();
        drawAfterStage(delta);
    }

    protected boolean drawsBackground() { return true; }
    protected void update(float delta) {}
    /** Inside batch.begin/end, before the stage. */
    protected void drawContent(Batch b, float delta) {}
    /** 3D pass; batch not begun. */
    protected void render3D(float delta) {}
    /** On top of the 3D pass, inside batch.begin/end. */
    protected void drawOverlay(Batch b, float delta) {}
    /** After the stage, batch not begun. */
    protected void drawAfterStage(float delta) {}
    protected boolean onKey(int keycode) { return keycode == Input.Keys.ESCAPE && onBack(); }
    protected boolean onKeyUp(int keycode) { return false; }
    protected boolean onBack() { return false; }

    /** Called after the model applied a network event. */
    public void onNetEvent(NetEvent e) {}

    private static final String LOGO = "MINI PARTY";
    private FontStyle logoStyle;
    private final float[] logoOffsets = new float[LOGO.length() + 1];

    /** "MINI PARTY" with each letter in a cycling player colour, bobbing (docs/05 §8.1). */
    protected void drawLogo(Batch b, FontStyle style, float cx, float y) {
        if (style != logoStyle) {
            // prefix widths keep the font's own spacing between letters
            logoStyle = style;
            for (int i = 0; i <= LOGO.length(); i++) logoOffsets[i] = game.fonts.width(style, LOGO.substring(0, i));
        }
        float x = cx - logoOffsets[LOGO.length()] / 2;
        for (int i = 0; i < LOGO.length(); i++) {
            if (LOGO.charAt(i) == ' ') continue;
            int colour = (i + (int) (time * 1.5f)) % 4;
            float bob = MathUtils.sin(time * 4 + i * 0.5f) * 6;
            game.fonts.draw(b, style, LOGO.substring(i, i + 1), x + logoOffsets[i], y + bob, Palette.player(colour), Align.left);
        }
    }

    // the stacked logo PNG is 1200 x 513: the mark sits in the top rows, the wordmark in the bottom ones
    private static final int LOGO_PNG_W = 1200, MARK_TOP = 20, MARK_BOTTOM = 280, WORD_TOP = 315, WORD_BOTTOM = 490;
    private static final int MARK_LEFT = 470, MARK_RIGHT = 730;
    private static final float MARK_SPIN_IN = 0.7f, MARK_WOBBLE_DEG = 6;
    private TextureRegion logoMark, logoWord;

    /**
     * The brand logo (assets/brand): the four-petal mark spins in and then sways, the wordmark sits
     * under it. width is the wordmark's width; bottom is the wordmark's baseline. Falls back to the
     * drawn "MINI PARTY" when the PNG is missing.
     */
    protected void drawBrandLogo(Batch b, float cx, float bottom, float width) {
        if (!game.assets.has(AssetPaths.LOGO_STACKED)) {
            drawLogo(b, FontStyle.TITLE_64, cx, bottom + width * 0.12f);
            return;
        }
        if (logoMark == null) {
            Texture t = game.assets.texture(AssetPaths.LOGO_STACKED);
            logoMark = new TextureRegion(t, MARK_LEFT, MARK_TOP, MARK_RIGHT - MARK_LEFT, MARK_BOTTOM - MARK_TOP);
            logoWord = new TextureRegion(t, 0, WORD_TOP, LOGO_PNG_W, WORD_BOTTOM - WORD_TOP);
        }
        float k = width / LOGO_PNG_W;
        float wordH = (WORD_BOTTOM - WORD_TOP) * k;
        b.draw(logoWord, cx - width / 2, bottom, width, wordH);
        float in = Interpolation.swingOut.apply(MathUtils.clamp(time / MARK_SPIN_IN, 0, 1));
        float markW = (MARK_RIGHT - MARK_LEFT) * k, markH = (MARK_BOTTOM - MARK_TOP) * k;
        float rot = (1 - MathUtils.clamp(time / MARK_SPIN_IN, 0, 1)) * 270 + MathUtils.sin(time * 1.6f) * MARK_WOBBLE_DEG;
        float bob = MathUtils.sin(time * 2.2f) * markH * 0.03f;
        float my = bottom + wordH + (WORD_TOP - MARK_BOTTOM) * k + bob;
        b.draw(logoMark, cx - markW / 2, my, markW / 2, markH / 2, markW, markH, in, in, rot);
    }

    protected Color tmp() { return tmp; }

    @Override
    public void dispose() {
        stage.dispose();
    }
}
