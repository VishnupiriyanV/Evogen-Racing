package party.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import party.client.MiniPartyGame;

/** F-keys that work on every screen; first in every input multiplexer (docs/05 §11). */
public final class GlobalKeys extends InputAdapter {
    private static final int WINDOW_W = 1280, WINDOW_H = 720;

    private final MiniPartyGame game;

    public GlobalKeys(MiniPartyGame game) {
        this.game = game;
    }

    @Override
    public boolean keyDown(int keycode) {
        switch (keycode) {
            case Input.Keys.F1 -> game.debug.help = !game.debug.help;
            case Input.Keys.F2 -> game.requestScreenshot();
            case Input.Keys.F3 -> game.debug.netGraph = !game.debug.netGraph;
            case Input.Keys.F4 -> game.debug.debug = !game.debug.debug;
            case Input.Keys.F5 -> game.nextPreset();
            case Input.Keys.F6 -> game.toasts.show("TCP mode arrives in T12");
            case Input.Keys.F7 -> game.toggleCsv();
            case Input.Keys.F8 -> game.addBot();
            case Input.Keys.F11 -> toggleFullscreen();
            default -> { return false; }
        }
        return true;
    }

    private static void toggleFullscreen() {
        if (Gdx.graphics.isFullscreen()) Gdx.graphics.setWindowedMode(WINDOW_W, WINDOW_H);
        else Gdx.graphics.setFullscreenMode(Gdx.graphics.getDisplayMode());
    }
}
