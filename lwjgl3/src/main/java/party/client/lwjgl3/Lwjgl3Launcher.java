package party.client.lwjgl3;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import party.client.MiniPartyGame;

/** Desktop launcher. */
public final class Lwjgl3Launcher {
    private static final String TITLE = "Mini Party";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 720;
    private static final int DEPTH_BITS = 24, MSAA_SAMPLES = 4;

    private Lwjgl3Launcher() {}

    public static void main(String[] args) {
        new Lwjgl3Application(new MiniPartyGame(args), configuration(args));
    }

    private static Lwjgl3ApplicationConfiguration configuration(String[] args) {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        String title = TITLE;
        // --title=... tells several test clients apart (screenshots pick windows by title)
        for (String a : args) if (a.startsWith("--title=")) title = a.substring(8);
        config.setTitle(title);
        config.setWindowedMode(WINDOW_WIDTH, WINDOW_HEIGHT);
        config.setResizable(true);
        config.useVsync(true);
        // 24-bit depth: with the default 16 bits the pets' eyes z-fight with their faces (striped eyes)
        config.setBackBufferConfig(8, 8, 8, 8, DEPTH_BITS, 0, MSAA_SAMPLES);
        // refresh + 1 so vsync does the pacing, not the fps cap
        config.setForegroundFPS(Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1);
        return config;
    }
}
