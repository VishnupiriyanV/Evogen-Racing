package party.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Slider;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import java.nio.ByteBuffer;
import party.client.MiniPartyGame;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.Palette;
import party.common.game.GameConstants;
import party.common.game.MinigameId;

/** Hosts the running minigame view: fixed 30 Hz tick, draw layers, pause overlay (docs/05 §8.6). */
public final class GameScreen extends BaseScreen {
    private static final float TICK = 1f / GameConstants.TICK_HZ;

    private final ClientMinigame view;
    private final GameRenderContext ctx;
    private final Table pause;
    private final Vector2 touch = new Vector2();
    private float acc;
    private final float countdown;
    private boolean started;

    public GameScreen(MiniPartyGame game) {
        super(game);
        ctx = game.renderContext;
        MinigameId id = game.model.currentGame != null ? game.model.currentGame : MinigameId.ROULETTE;
        view = game.minigames.create(id, ctx);
        view.begin(game.model, game.model.myId, game.model.seatPlayerIds, game.model.phaseDurationTicks);
        Actor ui = view.buildUi(game.ui.skin);
        if (ui != null) stage.addActor(ui);
        pause = buildPause();
        stage.addActor(pause);
        game.particles.clear();
        countdown = game.model.phaseDurationTicks / (float) GameConstants.TICK_HZ;
        if (countdown > 0.5f && !view.showsOwnCountdown()) game.banner.show("READY?", Palette.TEXT, Math.max(0.2f, countdown - 0.75f));
        else started = true;
    }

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
        Gdx.input.setInputProcessor(new InputMultiplexer(game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) {
                if (keycode == Input.Keys.ESCAPE) {
                    pause.setVisible(!pause.isVisible());
                    return true;
                }
                return !pause.isVisible() && view.keyDown(keycode);
            }

            @Override public boolean keyUp(int keycode) {
                return view.keyUp(keycode);
            }

            @Override public boolean mouseMoved(int screenX, int screenY) {
                game.viewport.unproject(touch.set(screenX, screenY));
                view.mouseMoved(touch.x, touch.y);
                return false;
            }

            @Override public boolean touchDown(int screenX, int screenY, int pointer, int button) {
                if (pause.isVisible()) return false;
                game.viewport.unproject(touch.set(screenX, screenY));
                return view.click(touch.x, touch.y);
            }
        }));
    }

    /** A game-channel message (TURN/EVENT/SNAPSHOT...); ignored unless it is for this game. */
    public void onGameMessage(int type, ByteBuffer body) {
        if (!body.hasRemaining() || (body.get() & 0xFF) != view.id().code) return;
        view.onMessage(type, body);
    }

    public Object[] csvExtras() { return view.csvExtras(); }

    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) { return view.netGraphLines(line2, line3); }

    @Override
    protected boolean drawsBackground() { return !view.drawsOwnBackground(); }

    @Override
    public void render(float delta) {
        time += delta;
        if (!started && time >= countdown) {
            started = true;
            game.banner.show("START!", Palette.GOLD, 0.5f);
            game.audio.play(party.client.services.Sfx.GO);
        }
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
        if (!drawsBackground()) {
            // the 3D world first; 2D layers (particles, labels, HUD) are composed on top
            view.render3D(ctx, alpha);
        }
        game.shake.apply(cam);
        b.setProjectionMatrix(cam.combined);
        b.begin();
        if (drawsBackground()) game.background.draw(b);
        // a view may move the camera (follow cam, zoom); particles live in the same world space
        view.drawWorld(ctx, alpha);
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
        cam.position.set(MiniPartyGame.W / 2, MiniPartyGame.H / 2, 0);
        if (cam instanceof com.badlogic.gdx.graphics.OrthographicCamera o) o.zoom = 1f;
        cam.update();
    }

    @Override
    public void dispose() {
        view.dispose();
        super.dispose();
    }
}
