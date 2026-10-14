package party.client.lwjgl3;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import java.io.File;
import java.util.Arrays;
import party.client.MiniPartyGame;

/** Desktop launcher. */
public final class Lwjgl3Launcher {
    private static final String TITLE = "Mini Party";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 720;
    private static final int DEPTH_BITS = 24, MSAA_SAMPLES = 4;
    /** The brand app icon at the sizes window managers ask for (assets/brand/png). */
    private static final String[] ICONS = {
            "brand/png/icon-192.png", "brand/png/favicon-32.png", "brand/png/favicon-16.png"};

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
        // assets are optional: only hand over icons that are really there (run dir or inside the jar)
        String[] icons = Arrays.stream(ICONS)
                .filter(p -> new File(p).isFile() || Lwjgl3Launcher.class.getResource("/" + p) != null)
                .toArray(String[]::new);
        if (icons.length > 0) config.setWindowIcon(Files.FileType.Internal, icons);
        // refresh + 1 so vsync does the pacing, not the fps cap
        config.setForegroundFPS(Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1);
        return config;
    }
}
