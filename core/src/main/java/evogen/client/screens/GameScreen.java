package evogen.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Slider;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import evogen.client.EvogenGame;
import evogen.client.LocalSeat;
import evogen.client.games.GameRenderContext;
import evogen.client.games.race.RaceView;
import evogen.client.input.DriverInput;
import evogen.client.input.KeyboardDriver;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.common.game.GameConstants;
import evogen.netclient.ClientModel;
import evogen.netclient.NetEvent;

public final class GameScreen extends BaseScreen {
    private static final float TICK = 1f / GameConstants.TICK_HZ;
    private static final float MUSIC_ON_TRACK = 0.35f;
    private static final String LEAVE_TEXT = "Leave game", LEAVE_SURE_TEXT = "Really leave?";

    private final RaceView view;
    private final GameRenderContext ctx;
    private final Table pause;
    private float acc;
    /** Split-screen (E-PLAT-3): set when a second local driver joined with F9; view2 is theirs. */
    private final SplitScreenViews split;
    private RaceView view2;
    private TextButton leaveButton;
    private boolean leaveArmed;

    public GameScreen(EvogenGame game) {
        super(game);
        LocalSeat seat = game.localSeat();
        split = seat != null ? new SplitScreenViews(game, seat.model, seat::session) : null;
        ctx = split != null ? split.left.ctx : game.renderContext;
        view = new RaceView(ctx);
        view.begin(game.model, game.model.myId, game.model.grid, game.model.phaseDurationTicks);
        view.setInput(split != null ? DriverInput.merge(KeyboardDriver.WASD, game.gamepad.pad(0))
                : DriverInput.merge(KeyboardDriver.ALL, game.gamepad.any));
        view.setVoteLabel(voteLabel("V", 0));
        pause = buildPause();
        stage.addActor(pause);
        game.particles.clear();
    }

    public RaceView view() { return view; }

    /** The vote key as the prompt shows it, with the pad's Back button when that driver has a pad. */
    private String voteLabel(String key, int pad) {
        return game.gamepad.connectedCount() > pad ? key + " / BACK" : key;
    }

    /**
     * The server keeps the race running while this is open, so it is a menu, not a pause. Leaving needs a second
     * click ("Really leave?"), and the confirmation is forgotten whenever the panel closes.
     */
    private Table buildPause() {
        var skin = game.ui.skin;
        Table t = new Table();
        t.setFillParent(true);
        t.setBackground(skin.newDrawable("white", 0, 0, 0, 0.6f));
        Table panel = new Table();
        panel.setBackground(game.ui.panel());
        panel.pad(24).defaults().space(14);
        panel.add(new Label("MENU", skin, "title")).row();
        panel.add(new Label("The race keeps running", skin, "muted")).row();
        panel.add(game.ui.button("Resume", "default", () -> setPauseVisible(false))).width(240).row();
        panel.add(volumeRow("Volume", game.settings::masterVolume, game.settings::setMasterVolume)).row();
        panel.add(volumeRow("Music", game.settings::musicVolume, game.settings::setMusicVolume)).row();
        panel.add(volumeRow("Effects", game.settings::sfxVolume, game.settings::setSfxVolume)).row();
        leaveButton = game.ui.button(LEAVE_TEXT, "secondary", this::onLeaveClicked);
        panel.add(leaveButton).width(240);
        t.add(panel);
        t.setVisible(false);
        return t;
    }

    private Table volumeRow(String name, Supplier<Float> get, Consumer<Float> set) {
        var skin = game.ui.skin;
        Slider slider = new Slider(0, 1, 0.05f, false, skin);
        slider.setValue(get.get());
        slider.addListener(new ChangeListener() {
            @Override public void changed(ChangeEvent event, Actor actor) {
                set.accept(slider.getValue());
                game.audio.refreshVolume();
            }
        });
        Table row = new Table();
        row.add(new Label(name, skin, "muted")).width(70).left().padRight(12);
        row.add(slider).width(160);
        return row;
    }

    private void onLeaveClicked() {
        if (leaveArmed) {
            game.leave();
            return;
        }
        leaveArmed = true;
        leaveButton.setText(LEAVE_SURE_TEXT);
    }

    private void setPauseVisible(boolean visible) {
        pause.setVisible(visible);
        leaveArmed = false;
        leaveButton.setText(LEAVE_TEXT);
    }

    @Override
    public void show() {
        game.audio.duckMusic(MUSIC_ON_TRACK);
        Gdx.input.setInputProcessor(new InputMultiplexer(game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) {
                if (keycode == Input.Keys.ESCAPE) {
                    setPauseVisible(!pause.isVisible());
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
        if (split != null) feedSecondView();
        if (!pause.isVisible()) {
            view.pollVote();
            if (view2 != null) view2.pollVote();
        }
        // E-NET-5: the prediction clock runs up to 3 % fast or slow to keep ~2 of my inputs waiting on the server
        float tick = TICK * view.tickLengthFactor();
        while (acc >= tick) {
            view.fixedTick();
            if (view2 != null) view2.fixedTick();
            acc -= tick;
        }
        float alpha = acc / tick;
        view.update(delta);
        if (view2 != null) view2.update(delta);
        game.particles.update(delta);
        game.shake.update(delta);
        game.flash.update(delta);
        game.background.update(delta);
        if (split != null) {
            split.update(delta);
            renderSplit(alpha);
            stage.act(delta);
            stage.draw();
            return;
        }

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

    /** The second driver's view starts once their own PART_START arrived; queued track messages follow. */
    private void feedSecondView() {
        LocalSeat seat = game.localSeat();
        if (seat == null) return;
        ClientModel m = seat.model;
        if (view2 == null && m.phase == ClientModel.Phase.ON_TRACK && m.part == game.model.part && onGrid(m)) {
            view2 = new RaceView(split.right.ctx);
            view2.begin(m, m.myId, m.grid, m.phaseDurationTicks);
            view2.setInput(DriverInput.merge(KeyboardDriver.ARROWS, game.gamepad.pad(1)));
            view2.setVoteLabel(voteLabel("ENTER", 1));
        }
        if (view2 == null) return;
        for (NetEvent.Message msg; (msg = seat.pollTrackMessage()) != null; ) {
            ByteBuffer body = ByteBuffer.wrap(msg.body());
            if (!body.hasRemaining() || (body.get() & 0xFF) != view2.partCode()) continue;
            view2.onMessage(msg.type(), body);
        }
    }

    private static boolean onGrid(ClientModel m) {
        for (int id : m.grid) if (id == m.myId) return true;
        return false;
    }

    private void renderSplit(float alpha) {
        split.layout(game.viewport);
        drawHalf(view, split.left, alpha);
        if (view2 != null) {
            drawHalf(view2, split.right, alpha);
        } else {
            split.right.viewport.apply(true);
            Batch b = game.batch;
            b.setProjectionMatrix(split.right.viewport.getCamera().combined);
            b.begin();
            game.fonts.draw(b, FontStyle.RACE_24, "WAITING FOR DRIVER 2…", SplitScreenViews.W / 2, SplitScreenViews.H / 2,
                    Palette.NEON_CYAN, Align.center);
            b.end();
        }
        game.viewport.apply();
        game.batch.setProjectionMatrix(game.viewport.getCamera().combined);
    }

    private void drawHalf(RaceView v, SplitScreenViews.Half h, float alpha) {
        h.viewport.apply(true);
        Camera cam = h.viewport.getCamera();
        Batch b = game.batch;
        v.render3D(h.ctx, alpha);
        h.shake.apply(cam);
        b.setProjectionMatrix(cam.combined);
        b.begin();
        h.particles.draw(b);
        b.end();
        resetCamera(cam);
        b.setProjectionMatrix(cam.combined);
        b.begin();
        v.drawHud(h.ctx);
        h.flash.draw(b, game.tex);
        h.banner.draw(b, SplitScreenViews.W / 2, SplitScreenViews.H / 2);
        if (game.debug.debug) v.drawDebug(h.ctx);
        b.end();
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
        if (view2 != null) view2.dispose();
        if (split != null) split.dispose();
        super.dispose();
    }
}
