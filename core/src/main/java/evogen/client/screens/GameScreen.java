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
import evogen.client.input.GlobalKeys;
import evogen.client.input.KeyBindings;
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
    /** Split-screen: set when a second local driver joined with F9; view2 is theirs. */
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
     * The server keeps the race running while this is open, so it is a menu, not a pause. Three pages: the menu,
     * SETTINGS (sound, fullscreen) and CONTROLS (rebind the driving keys). Leaving needs a second click ("Really
     * leave?"), and the confirmation is forgotten whenever the panel closes.
     */
    private Table buildPause() {
        var skin = game.ui.skin;
        Table t = new Table();
        t.setFillParent(true);
        t.setBackground(skin.newDrawable("white", 0, 0, 0, 0.6f));
        pagePanel = new Table();
        pagePanel.setBackground(game.ui.panel());
        pagePanel.pad(20);
        mainPage = mainPage();
        settingsPage = settingsPage();
        controlsPage = controlsPage();
        t.add(pagePanel);
        showPage(mainPage);
        t.setVisible(false);
        return t;
    }

    private Table pagePanel, mainPage, settingsPage, controlsPage, shownPage;
    private final TextButton[] keyButtons = new TextButton[KeyBindings.COUNT];
    /** The control waiting for a key press on the CONTROLS page, or -1. */
    private int capturing = -1;
    private TextButton fullscreenButton;
    private Label controlsHint;
    private static final String CONTROLS_HINT = "Click a control, then press its new key. Arrows, Space and Shift always work too.";

    private void showPage(Table page) {
        cancelCapture();
        pagePanel.clearChildren();
        pagePanel.add(page);
        shownPage = page;
        if (fullscreenButton != null) fullscreenButton.setText(fullscreenText());
    }

    private Table mainPage() {
        var skin = game.ui.skin;
        Table p = new Table();
        p.defaults().space(14);
        p.add(new Label("MENU", skin, "title")).row();
        p.add(new Label("The race keeps running", skin, "muted")).row();
        p.add(game.ui.button("Resume", "default", () -> setPauseVisible(false))).width(240).row();
        p.add(game.ui.button("Settings", "secondary", () -> showPage(settingsPage))).width(240).row();
        p.add(game.ui.button("Controls", "secondary", () -> showPage(controlsPage))).width(240).row();
        leaveButton = game.ui.button(LEAVE_TEXT, "secondary", this::onLeaveClicked);
        p.add(leaveButton).width(240);
        return p;
    }

    private Table settingsPage() {
        var skin = game.ui.skin;
        Table p = new Table();
        p.defaults().space(14);
        p.add(new Label("SETTINGS", skin, "title")).row();
        p.add(volumeRow("Volume", game.settings::masterVolume, game.settings::setMasterVolume)).row();
        p.add(volumeRow("Music", game.settings::musicVolume, game.settings::setMusicVolume)).row();
        p.add(volumeRow("Effects", game.settings::sfxVolume, game.settings::setSfxVolume)).row();
        fullscreenButton = game.ui.button(fullscreenText(), "secondary", () -> {
            GlobalKeys.toggleFullscreen(game.settings);
            fullscreenButton.setText(fullscreenText());
        });
        p.add(fullscreenButton).width(240).row();
        p.add(game.ui.button("Back", "default", () -> showPage(mainPage))).width(240);
        return p;
    }

    /** The window state is the target of the last toggle until the window catches up: read the setting. */
    private String fullscreenText() {
        return "Fullscreen: " + (game.settings.fullscreen() ? "ON" : "OFF") + "  [F11]";
    }

    private Table controlsPage() {
        var skin = game.ui.skin;
        Table p = new Table();
        p.defaults().space(6);
        p.add(new Label("CONTROLS", skin, "title")).colspan(2).padBottom(4).row();
        for (int i = 0; i < KeyBindings.COUNT; i++) {
            final int control = i;
            p.add(new Label(KeyBindings.LABELS[i], skin, "muted")).width(170).left();
            keyButtons[i] = game.ui.button(KeyBindings.keyName(i), "small", () -> startCapture(control));
            p.add(keyButtons[i]).width(130).row();
        }
        controlsHint = new Label(CONTROLS_HINT, skin, "muted");
        controlsHint.setWrap(true);
        controlsHint.setAlignment(Align.center);
        p.add(controlsHint).colspan(2).width(320).padTop(6).row();
        p.add(new Label("Pad: RT / LT pedals, stick steers, R1 DRS, D-pad down box", skin, "muted")).colspan(2).row();
        Table row = new Table();
        row.add(game.ui.button("Defaults", "secondary", () -> {
            KeyBindings.reset(game.settings);
            refreshKeys();
        })).width(150).padRight(10);
        row.add(game.ui.button("Back", "default", () -> showPage(mainPage))).width(150);
        p.add(row).colspan(2).padTop(6);
        return p;
    }

    private void startCapture(int control) {
        cancelCapture();
        capturing = control;
        keyButtons[control].setText("press a key");
        controlsHint.setText("Press the new key for " + KeyBindings.LABELS[control] + " (Esc cancels).");
    }

    private void cancelCapture() {
        capturing = -1;
        if (controlsHint != null) {
            controlsHint.setText(CONTROLS_HINT);
            refreshKeys();
        }
    }

    private void refreshKeys() {
        for (int i = 0; i < KeyBindings.COUNT; i++) if (keyButtons[i] != null) keyButtons[i].setText(KeyBindings.keyName(i));
    }

    /** While a control waits for its key, every key goes here first (before the global F-keys and the menu). */
    private boolean captureKey(int keycode) {
        if (capturing < 0 || !pause.isVisible()) return false;
        int control = capturing;
        if (keycode == Input.Keys.ESCAPE) {
            cancelCapture();
            return true;
        }
        if (!KeyBindings.bind(game.settings, control, keycode)) {
            controlsHint.setText(Input.Keys.toString(keycode) + " is taken by the game; pick another key (Esc cancels).");
            return true;
        }
        cancelCapture();
        game.audio.play(evogen.client.services.Sfx.SELECT);
        return true;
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
        showPage(mainPage);
        leaveArmed = false;
        leaveButton.setText(LEAVE_TEXT);
    }

    @Override
    public void show() {
        game.audio.duckMusic(MUSIC_ON_TRACK);
        InputAdapter capture = new InputAdapter() {
            @Override public boolean keyDown(int keycode) { return captureKey(keycode); }
        };
        Gdx.input.setInputProcessor(new InputMultiplexer(capture, game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) {
                if (keycode == Input.Keys.ESCAPE) {
                    // Esc on a sub-page goes back to the menu; on the menu it closes it
                    if (pause.isVisible() && shownPage != mainPage) showPage(mainPage);
                    else setPauseVisible(!pause.isVisible());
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
        // The prediction clock runs up to 3 % fast or slow to keep ~2 of my inputs waiting on the server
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
