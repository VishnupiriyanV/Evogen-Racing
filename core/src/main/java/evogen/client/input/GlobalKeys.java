package evogen.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.math.Vector2;
import evogen.client.EvogenGame;
import evogen.client.overlay.HelpOverlay;
import evogen.client.screens.GameScreen;
import evogen.client.services.Palette;
import evogen.client.services.Settings;

public final class GlobalKeys extends InputAdapter {
    private static final int WINDOW_W = 1280, WINDOW_H = 720;

    private final EvogenGame game;
    private final Vector2 touch = new Vector2();

    public GlobalKeys(EvogenGame game) {
        this.game = game;
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode == Input.Keys.ESCAPE && game.debug.help) {
            game.debug.help = false;
            return true;
        }
        // F10, not P: P is the box button, and holding it to pit used to switch prediction off as well
        if (keycode == Input.Keys.F10 && game.targetScreen() instanceof GameScreen) {
            togglePrediction();
            return true;
        }
        switch (keycode) {
            case Input.Keys.F1 -> game.debug.help = !game.debug.help;
            case Input.Keys.F2 -> game.requestScreenshot();
            case Input.Keys.F3 -> game.debug.netGraph = !game.debug.netGraph;
            case Input.Keys.F4 -> game.debug.debug = !game.debug.debug;
            case Input.Keys.F5 -> game.nextPreset();
            case Input.Keys.F6 -> game.toggleTransport();
            case Input.Keys.F7 -> game.toggleCsv();
            case Input.Keys.F8 -> game.addBot();
            case Input.Keys.F9 -> game.toggleLocalPlayer();
            case Input.Keys.F11 -> toggleFullscreen(game.settings);
            default -> { return false; }
        }
        return true;
    }

    @Override
    public boolean touchDown(int screenX, int screenY, int pointer, int button) {
        if (game.debug.help) {
            game.debug.help = false;
            return true;
        }
        touch.set(screenX, screenY);
        game.viewport.unproject(touch);
        if (!HelpOverlay.hitsButton(touch.x, touch.y)) return false;
        game.debug.help = true;
        return true;
    }

    /** Only on track: menus have text fields where P is a letter. */
    private void togglePrediction() {
        game.debug.predictionOff = !game.debug.predictionOff;
        game.toasts.show(game.debug.predictionOff ? "Prediction OFF (showing server car)" : "Prediction ON", Palette.DIAGNOSTIC);
    }

    /** Toggles and remembers the new state (the target, not a read-back) for the next start. */
    public static void toggleFullscreen(Settings settings) {
        boolean on = !Gdx.graphics.isFullscreen();
        applyFullscreen(on);
        settings.setFullscreen(on);
    }

    /** Also used at start-up to restore the saved state. */
    public static void applyFullscreen(boolean on) {
        if (on) Gdx.graphics.setFullscreenMode(Gdx.graphics.getDisplayMode());
        else Gdx.graphics.setWindowedMode(WINDOW_W, WINDOW_H);
    }
}
