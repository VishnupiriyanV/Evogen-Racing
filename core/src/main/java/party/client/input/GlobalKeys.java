package party.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.math.Vector2;
import party.client.MiniPartyGame;
import party.client.overlay.HelpOverlay;

/** F-keys that work on every screen; first in every input multiplexer (docs/05 §11). */
public final class GlobalKeys extends InputAdapter {
    private static final int WINDOW_W = 1280, WINDOW_H = 720;

    private final MiniPartyGame game;
    private final Vector2 touch = new Vector2();

    public GlobalKeys(MiniPartyGame game) {
        this.game = game;
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode == Input.Keys.ESCAPE && game.debug.help) {
            game.debug.help = false;   // Esc closes the help first, it does not also pause the game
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
            case Input.Keys.F11 -> toggleFullscreen();
            default -> { return false; }
        }
        return true;
    }

    /** The "?" button opens the help; any click while it is open closes it (and goes no further). */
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

    private static void toggleFullscreen() {
        if (Gdx.graphics.isFullscreen()) Gdx.graphics.setWindowedMode(WINDOW_W, WINDOW_H);
        else Gdx.graphics.setFullscreenMode(Gdx.graphics.getDisplayMode());
    }
}
