package evogen.client.lwjgl3;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import java.io.File;
import java.util.Arrays;
import evogen.client.EvogenGame;

public final class Lwjgl3Launcher {
    private static final String TITLE = "Evogen Racing";
    private static final int WINDOW_WIDTH = 1280;
    private static final int WINDOW_HEIGHT = 720;
    private static final int DEPTH_BITS = 24, MSAA_SAMPLES = 4;
    private static final String[] ICONS = {
            "brand/png/icon-192.png", "brand/png/favicon-32.png", "brand/png/favicon-16.png"};

    private Lwjgl3Launcher() {}

    public static void main(String[] args) {
        new Lwjgl3Application(new EvogenGame(args), configuration(args));
    }

    private static Lwjgl3ApplicationConfiguration configuration(String[] args) {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        String title = TITLE;
        for (String a : args) if (a.startsWith("--title=")) title = a.substring(8);
        config.setTitle(title);
        config.setWindowedMode(WINDOW_WIDTH, WINDOW_HEIGHT);
        config.setResizable(true);
        boolean vsync = true;
        int fps = -1, msaa = MSAA_SAMPLES;
        for (String a : args) {
            if (a.equals("--vsync=off")) vsync = false;
            if (a.startsWith("--fps=")) fps = intOr(a.substring(6), -1);
            if (a.startsWith("--msaa=")) msaa = Math.max(0, intOr(a.substring(7), MSAA_SAMPLES));
        }
        config.useVsync(vsync);
        config.setBackBufferConfig(8, 8, 8, 8, DEPTH_BITS, 0, msaa);
        String[] icons = Arrays.stream(ICONS)
                .filter(p -> new File(p).isFile() || Lwjgl3Launcher.class.getResource("/" + p) != null)
                .toArray(String[]::new);
        if (icons.length > 0) config.setWindowIcon(Files.FileType.Internal, icons);
        config.setForegroundFPS(fps >= 0 ? fps : Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1);
        return config;
    }

    private static int intOr(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
