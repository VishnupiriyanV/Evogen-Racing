package evogen.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.utils.Align;
import java.util.function.Consumer;
import java.util.function.Supplier;
import evogen.client.EvogenGame;
import evogen.client.input.GlobalKeys;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;

public final class MenuScreen extends BaseScreen {
    private static final float LOGO_BOTTOM = 318, LOGO_WIDTH = 440;
    private static final float BUTTON_W = 300, PLAY_H = 60, BUTTON_H = 48, BUTTON_GAP = 10, BUTTONS_TOP = 284;
    private static final float[] CAR_X = {95, 195, 765, 865};
    private static final float CAR_Y = 70, CAR_SCALE = 0.62f, TURNTABLE_DEG_S = 12f;
    private static final float VOLUME_STEP = 0.1f;
    private static final float SETTINGS_W = 420, SETTINGS_H = 300, SCRIM_ALPHA = 0.7f;
    private static final float QUIT_CONFIRM_SECONDS = 3f;
    private static final String QUIT_TEXT = "QUIT", QUIT_SURE_TEXT = "REALLY QUIT?";
    private static final float EDITOR_W = 150;
    private static final float REPLAYS_W = 120, REPLAYS_H = 34, REPLAYS_MARGIN = 16;

    private final CarStage stage3d;
    private final Table menu = new Table(), settings = new Table();
    private final Label fullscreenValue;
    private final TextButton replays, editor, quit;
    /** Seconds left in which a second QUIT click counts; 0 = not armed. */
    private float quitArmed;

    public MenuScreen(EvogenGame game) {
        super(game);
        stage3d = new CarStage(game);
        var skin = game.ui.skin;

        menu.setBounds(480 - BUTTON_W / 2, 0, BUTTON_W, BUTTONS_TOP);
        menu.top();
        menu.defaults().width(BUTTON_W).height(BUTTON_H).spaceBottom(BUTTON_GAP);
        menu.add(game.ui.button("PLAY", "default", this::play)).height(PLAY_H).row();
        menu.add(game.ui.button("HOW TO PLAY", "secondary", () -> game.debug.help = true)).row();
        menu.add(game.ui.button("SETTINGS", "secondary", () -> showSettings(true))).row();
        quit = game.ui.button(QUIT_TEXT, "secondary", this::onQuitClicked);
        menu.add(quit).row();
        stage.addActor(menu);
        replays = game.ui.button("REPLAYS", "small", () -> game.setScreenWithFade(new ReplayScreen(game)));
        replays.setBounds(960 - REPLAYS_W - REPLAYS_MARGIN, 540 - REPLAYS_MARGIN - REPLAYS_H, REPLAYS_W, REPLAYS_H);
        stage.addActor(replays);
        editor = game.ui.button("TRACK EDITOR", "small", () -> game.setScreenWithFade(new TrackEditorScreen(game)));
        editor.setBounds(960 - REPLAYS_W - REPLAYS_MARGIN - EDITOR_W - 8, 540 - REPLAYS_MARGIN - REPLAYS_H, EDITOR_W, REPLAYS_H);
        stage.addActor(editor);

        settings.setBackground(game.ui.panel());
        settings.setBounds(480 - SETTINGS_W / 2, 270 - SETTINGS_H / 2, SETTINGS_W, SETTINGS_H);
        settings.pad(20, 28, 20, 28);
        settings.defaults().space(10);
        settings.add(new Label("SETTINGS", skin)).colspan(4).padBottom(6).row();
        volumeRow("Master volume", game.settings::masterVolume, game.settings::setMasterVolume);
        volumeRow("Music", game.settings::musicVolume, game.settings::setMusicVolume);
        volumeRow("Sound effects", game.settings::sfxVolume, game.settings::setSfxVolume);
        settings.add(new Label("Fullscreen", skin, "muted")).left().expandX();
        fullscreenValue = new Label("", skin);
        fullscreenValue.setAlignment(Align.center);
        settings.add();
        settings.add(fullscreenValue).width(64);
        settings.add(game.ui.button("F11", "small", () -> {
            GlobalKeys.toggleFullscreen(game.settings);
            refreshFullscreen();
        })).size(52, 34).row();
        settings.add(game.ui.button("BACK", "default", () -> showSettings(false))).colspan(4).width(180).height(48).padTop(8);
        settings.setVisible(false);
        stage.addActor(settings);
    }

    private void volumeRow(String name, Supplier<Float> get, Consumer<Float> set) {
        var skin = game.ui.skin;
        Label value = new Label(percent(get.get()), skin);
        value.setAlignment(Align.center);
        Runnable apply = () -> {
            value.setText(percent(get.get()));
            game.audio.refreshVolume();
        };
        settings.add(new Label(name, skin, "muted")).left().expandX();
        settings.add(game.ui.button("-", "small", () -> {
            set.accept(step(get.get(), -VOLUME_STEP));
            apply.run();
        })).size(40, 34);
        settings.add(value).width(64);
        settings.add(game.ui.button("+", "small", () -> {
            set.accept(step(get.get(), VOLUME_STEP));
            apply.run();
        })).size(40, 34).row();
    }

    private static float step(float v, float by) {
        return MathUtils.clamp(Math.round((v + by) * 10) / 10f, 0f, 1f);
    }

    private static String percent(float v) {
        return Math.round(v * 100) + " %";
    }

    private void refreshFullscreen() {
        fullscreenValue.setText(Gdx.graphics.isFullscreen() ? "ON" : "OFF");
    }

    private void showSettings(boolean open) {
        settings.setVisible(open);
        menu.setVisible(!open);
        replays.setVisible(!open);
        editor.setVisible(!open);
        refreshFullscreen();
    }

    private void onQuitClicked() {
        if (quitArmed > 0) {
            Gdx.app.exit();
            return;
        }
        quitArmed = QUIT_CONFIRM_SECONDS;
        quit.setText(QUIT_SURE_TEXT);
    }

    private void play() {
        game.setScreenWithFade(new ConnectScreen(game));
    }

    @Override
    protected boolean onKey(int keycode) {
        if (keycode == Input.Keys.ESCAPE && settings.isVisible()) {
            showSettings(false);
            return true;
        }
        if (keycode == Input.Keys.ENTER && !settings.isVisible()) {
            play();
            return true;
        }
        return false;
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        if (quitArmed > 0) {
            quitArmed -= delta;
            if (quitArmed <= 0) quit.setText(QUIT_TEXT);
        }
        drawBrandLogo(b, 480, LOGO_BOTTOM, LOGO_WIDTH);
        if (settings.isVisible()) {
            b.setColor(tmp().set(0, 0, 0, SCRIM_ALPHA));
            b.draw(game.tex.white, 0, 0, 960, 540);
            b.setColor(Color.WHITE);
        }
        game.fonts.draw(b, FontStyle.BODY_16, "2-16 drivers · qualifying and races · one LAN (or Tailscale)", 480, 26,
                Palette.TEXT_MUTED, Align.center);
    }

    @Override
    protected void render3D(float delta) {
        stage3d.begin();
        for (int i = 0; i < CAR_X.length; i++) {
            float turn = time * TURNTABLE_DEG_S * (i % 2 == 0 ? 1 : -1) + i * 90;
            stage3d.car(i, i, CAR_X[i], CAR_Y, CAR_SCALE, turn);
        }
        stage3d.render();
    }
}
