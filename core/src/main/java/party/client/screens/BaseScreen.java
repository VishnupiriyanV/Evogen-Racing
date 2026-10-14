package party.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.utils.Align;
import party.client.MiniPartyGame;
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

    protected Color tmp() { return tmp; }

    @Override
    public void dispose() {
        stage.dispose();
    }
}
