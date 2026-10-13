package party.client;

import com.badlogic.gdx.Game;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.ScreenUtils;

/** Main libGDX game class. */
public final class MiniPartyGame extends Game {
    // just a plain background for now, real screens come later
    private static final Color BACKGROUND = Color.valueOf("0E0B16");

    @Override
    public void create() {
        setScreen(new FirstScreen());
    }

    @Override
    public void render() {
        ScreenUtils.clear(BACKGROUND);
        super.render();
    }
}
