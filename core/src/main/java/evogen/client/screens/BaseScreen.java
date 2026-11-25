package evogen.client.screens;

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
import evogen.client.EvogenGame;
import evogen.client.services.AssetPaths;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.netclient.NetEvent;

public abstract class BaseScreen extends ScreenAdapter {
    protected final EvogenGame game;
    protected final Stage stage;
    protected float time;
    private final Color tmp = new Color();

    protected BaseScreen(EvogenGame game) {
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
    protected void drawContent(Batch b, float delta) {}
    protected void render3D(float delta) {}
    protected void drawOverlay(Batch b, float delta) {}
    protected void drawAfterStage(float delta) {}
    protected boolean onKey(int keycode) { return keycode == Input.Keys.ESCAPE && onBack(); }
    protected boolean onKeyUp(int keycode) { return false; }
    protected boolean onBack() { return false; }

    public void onNetEvent(NetEvent e) {}

    private static final String LOGO = "EVOGEN RACING";
    private FontStyle logoStyle;
    private final float[] logoOffsets = new float[LOGO.length() + 1];

    /** Text wordmark (fallback when the logo PNG is missing): white with the last word in the brand cyan, still. */
    protected void drawLogo(Batch b, FontStyle style, float cx, float y) {
        if (style != logoStyle) {
            logoStyle = style;
            for (int i = 0; i <= LOGO.length(); i++) logoOffsets[i] = game.fonts.width(style, LOGO.substring(0, i));
        }
        int split = LOGO.indexOf(' ');
        float x = cx - logoOffsets[LOGO.length()] / 2;
        game.fonts.draw(b, style, LOGO.substring(0, split), x, y, Palette.TEXT, Align.left);
        game.fonts.draw(b, style, LOGO.substring(split), x + logoOffsets[split], y, Palette.CTA, Align.left);
    }

    private static final int LOGO_PNG_W = 1200, MARK_TOP = 20, MARK_BOTTOM = 280, WORD_TOP = 315, WORD_BOTTOM = 490;
    private static final int MARK_LEFT = 470, MARK_RIGHT = 730;
    private static final float MARK_SLIDE_IN = 0.5f, MARK_SLIDE_PX = 40;
    private TextureRegion logoMark, logoWord;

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
        // a short, firm slide-in: the mark settles once and then holds still
        float in = Interpolation.pow3Out.apply(MathUtils.clamp(time / MARK_SLIDE_IN, 0, 1));
        float markW = (MARK_RIGHT - MARK_LEFT) * k, markH = (MARK_BOTTOM - MARK_TOP) * k;
        float my = bottom + wordH + (WORD_TOP - MARK_BOTTOM) * k;
        b.setColor(1, 1, 1, in);
        b.draw(logoMark, cx - markW / 2 - (1 - in) * MARK_SLIDE_PX, my, markW, markH);
        b.setColor(Color.WHITE);
    }

    protected Color tmp() { return tmp; }

    /** For gamepad menu navigation. */
    public Stage stage() { return stage; }

    @Override
    public void dispose() {
        stage.dispose();
    }
}
