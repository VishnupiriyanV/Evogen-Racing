package party.client.lwjgl3;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import party.client.MiniPartyGame;

/** Desktop launcher. */
public final class Lwjgl3Launcher {
    private static final String TITLE = "Mini Party";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 720;

    private Lwjgl3Launcher() {}

    public static void main(String[] args) {
        new Lwjgl3Application(new MiniPartyGame(args), configuration());
    }

    private static Lwjgl3ApplicationConfiguration configuration() {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        config.setTitle(TITLE);
        config.setWindowedMode(WINDOW_WIDTH, WINDOW_HEIGHT);
        config.setResizable(true);
        config.useVsync(true);
        // refresh + 1 so vsync does the pacing, not the fps cap
        config.setForegroundFPS(Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1);
        return config;
    }
}
