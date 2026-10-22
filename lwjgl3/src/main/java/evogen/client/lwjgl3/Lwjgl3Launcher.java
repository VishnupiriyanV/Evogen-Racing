package party.client.lwjgl3;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import java.io.File;
import java.util.Arrays;
import party.client.MiniPartyGame;

public final class Lwjgl3Launcher {
    private static final String TITLE = "Mini Party";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 720;
    private static final int DEPTH_BITS = 24, MSAA_SAMPLES = 4;
    private static final String[] ICONS = {
            "brand/png/icon-192.png", "brand/png/favicon-32.png", "brand/png/favicon-16.png"};

    private Lwjgl3Launcher() {}

    public static void main(String[] args) {
        new Lwjgl3Application(new MiniPartyGame(args), configuration(args));
    }

    private static Lwjgl3ApplicationConfiguration configuration(String[] args) {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        String title = TITLE;
        for (String a : args) if (a.startsWith("--title=")) title = a.substring(8);
        config.setTitle(title);
        config.setWindowedMode(WINDOW_WIDTH, WINDOW_HEIGHT);
        config.setResizable(true);
        config.useVsync(true);
        config.setBackBufferConfig(8, 8, 8, 8, DEPTH_BITS, 0, MSAA_SAMPLES);
        String[] icons = Arrays.stream(ICONS)
                .filter(p -> new File(p).isFile() || Lwjgl3Launcher.class.getResource("/" + p) != null)
                .toArray(String[]::new);
        if (icons.length > 0) config.setWindowIcon(Files.FileType.Internal, icons);
        config.setForegroundFPS(Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1);
        return config;
    }
}
