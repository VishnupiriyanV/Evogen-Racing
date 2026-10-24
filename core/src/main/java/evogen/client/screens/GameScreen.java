package evogen.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Slider;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import java.nio.ByteBuffer;
import evogen.client.EvogenGame;
import evogen.client.games.GameRenderContext;
import evogen.client.games.race.RaceView;
import evogen.client.input.DriverInput;
import evogen.client.input.KeyboardDriver;
import evogen.common.game.GameConstants;

public final class GameScreen extends BaseScreen {
    private static final float TICK = 1f / GameConstants.TICK_HZ;
    private static final float MUSIC_ON_TRACK = 0.35f;

    private final RaceView view;
    private final GameRenderContext ctx;
    private final Table pause;
    private float acc;

    public GameScreen(EvogenGame game) {
        super(game);
        ctx = game.renderContext;
        view = new RaceView(ctx);
        view.begin(game.model, game.model.myId, game.model.grid, game.model.phaseDurationTicks);
        view.setInput(DriverInput.merge(KeyboardDriver.ALL, game.gamepad.any));
        pause = buildPause();
        stage.addActor(pause);
        game.particles.clear();
    }

    public RaceView view() { return view; }

    private Table buildPause() {
        var skin = game.ui.skin;
        Table t = new Table();
        t.setFillParent(true);
        t.setBackground(skin.newDrawable("white", 0, 0, 0, 0.6f));
        Table panel = new Table();
        panel.setBackground(game.ui.panel());
        panel.pad(24).defaults().space(14);
        panel.add(new Label("PAUSED", skin, "title")).row();
        panel.add(game.ui.button("Resume", "default", () -> t.setVisible(false))).width(240).row();
        Slider volume = new Slider(0, 1, 0.05f, false, skin);
        volume.setValue(game.settings.masterVolume());
        volume.addListener(e -> {
            game.settings.setMasterVolume(volume.getValue());
            game.audio.refreshVolume();
            return false;
        });
        Table vol = new Table();
        vol.add(new Label("Volume", skin, "muted")).padRight(12);
        vol.add(volume).width(160);
        panel.add(vol).row();
        panel.add(game.ui.button("Leave game", "secondary", game::leave)).width(240);
        t.add(panel);
        t.setVisible(false);
        return t;
    }

    @Override
    public void show() {
        game.audio.duckMusic(MUSIC_ON_TRACK);
        Gdx.input.setInputProcessor(new InputMultiplexer(game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) {
                if (keycode == Input.Keys.ESCAPE) {
                    pause.setVisible(!pause.isVisible());
                    return true;
                }
                return !pause.isVisible() && view.keyDown(keycode);
            }

        }));
    }

    public void onGameMessage(int type, ByteBuffer body) {
        if (!body.hasRemaining() || (body.get() & 0xFF) != view.partCode()) return;
        view.onMessage(type, body);
    }

    public Object[] csvExtras() { return view.csvExtras(); }

    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) { return view.netGraphLines(line2, line3); }

    @Override
    protected boolean drawsBackground() { return false; }

    @Override
    public void render(float delta) {
        time += delta;
        acc += delta;
        while (acc >= TICK) {
            view.fixedTick();
            acc -= TICK;
        }
        float alpha = acc / TICK;
        view.update(delta);
        game.particles.update(delta);
        game.shake.update(delta);
        game.flash.update(delta);
        game.background.update(delta);

        Camera cam = game.viewport.getCamera();
        Batch b = game.batch;
        view.render3D(ctx, alpha);
        game.shake.apply(cam);
        b.setProjectionMatrix(cam.combined);
        b.begin();
        b.setProjectionMatrix(cam.combined);
        game.particles.draw(b);
        b.end();
        resetCamera(cam);

        b.setProjectionMatrix(cam.combined);
        b.begin();
        view.drawHud(ctx);
        game.flash.draw(b, game.tex);
        b.end();
        stage.act(delta);
        stage.draw();
        if (game.debug.debug) {
            b.begin();
            view.drawDebug(ctx);
            b.end();
        }
    }

    private static void resetCamera(Camera cam) {
        cam.position.set(EvogenGame.W / 2, EvogenGame.H / 2, 0);
        if (cam instanceof com.badlogic.gdx.graphics.OrthographicCamera o) o.zoom = 1f;
        cam.update();
    }

    @Override
    public void dispose() {
        game.audio.duckMusic(1f);
        view.dispose();
        super.dispose();
    }
}
