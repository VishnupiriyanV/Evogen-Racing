package party.client.screens;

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
import party.client.MiniPartyGame;
import party.client.input.GlobalKeys;
import party.client.services.FontStyle;
import party.client.services.Palette;

/** The title menu: the logo, four pets dancing, and Play / How to play / Settings / Quit. */
public final class MenuScreen extends BaseScreen {
    private static final float LOGO_BOTTOM = 318, LOGO_WIDTH = 440;
    private static final float BUTTON_W = 300, PLAY_H = 60, BUTTON_H = 48, BUTTON_GAP = 10, BUTTONS_TOP = 284;
    private static final float[] PET_X = {95, 195, 765, 865};
    private static final float PET_Y = 70, PET_SCALE = 0.62f;
    private static final float VOLUME_STEP = 0.1f;
    private static final float SETTINGS_W = 420, SETTINGS_H = 300, SCRIM_ALPHA = 0.7f;

    private final PetStage pets;
    private final Table menu = new Table(), settings = new Table();
    private final Label fullscreenValue;

    public MenuScreen(MiniPartyGame game) {
        super(game);
        pets = new PetStage(game);
        var skin = game.ui.skin;

        menu.setBounds(480 - BUTTON_W / 2, 0, BUTTON_W, BUTTONS_TOP);
        menu.top();
        menu.defaults().width(BUTTON_W).height(BUTTON_H).spaceBottom(BUTTON_GAP);
        menu.add(game.ui.button("PLAY", "default", this::play)).height(PLAY_H).row();
        menu.add(game.ui.button("HOW TO PLAY", "secondary", () -> game.debug.help = true)).row();
        menu.add(game.ui.button("SETTINGS", "secondary", () -> showSettings(true))).row();
        menu.add(game.ui.button("QUIT", "secondary", () -> Gdx.app.exit())).row();
        stage.addActor(menu);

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
            GlobalKeys.toggleFullscreen();
            refreshFullscreen();
        })).size(52, 34).row();
        settings.add(game.ui.button("BACK", "default", () -> showSettings(false))).colspan(4).width(180).height(48).padTop(8);
        settings.setVisible(false);
        stage.addActor(settings);
    }

    /** "Name   [-]  80 %  [+]", saved as soon as it changes. */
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
        // round to whole steps so ten presses always land back on 0 % or 100 %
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
        refreshFullscreen();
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
        drawBrandLogo(b, 480, LOGO_BOTTOM, LOGO_WIDTH);
        if (settings.isVisible()) {
            // the panel is slightly see-through: dim the logo behind it so the text stays readable
            b.setColor(tmp().set(0, 0, 0, SCRIM_ALPHA));
            b.draw(game.tex.white, 0, 0, 960, 540);
            b.setColor(Color.WHITE);
        }
        game.fonts.draw(b, FontStyle.BODY_16, "2-4 players · five games · one LAN (or Tailscale)", 480, 26,
                Palette.TEXT_MUTED, Align.center);
    }

    @Override
    protected void render3D(float delta) {
        pets.begin();
        for (int i = 0; i < PET_X.length; i++) {
            // each pet hops on its own beat and turns a little towards the middle
            float hop = Math.abs(MathUtils.sin(time * 3.2f + i * 1.3f)) * 0.35f;
            float turn = (PET_X[i] < 480 ? 25 : -25) + PetStage.sway(time, i);
            pets.pet(i, i * 2, i, PET_X[i], PET_Y, PET_SCALE, hop, turn);
        }
        pets.render();
    }
}
