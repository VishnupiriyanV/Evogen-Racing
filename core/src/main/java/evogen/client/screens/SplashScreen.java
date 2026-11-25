package evogen.client.screens;

import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.utils.Align;
import evogen.client.EvogenGame;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;

public final class SplashScreen extends BaseScreen {
    private static final float MIN_SECONDS = 1.2f;
    private static final float TIP_SECONDS = 2.5f;
    private static final String[] TIPS = {
            "Press F3 at any time to see the network",
            "F5 cycles network presets: try 150 ms / 5 %",
            "F8 adds a bot to the lobby",
            "Qualifying sets the grid: your best lap is your start slot"};

    private static final String[] DIRECT_OPTIONS = {"autohost", "autoconnect", "join", "watch", "host"};

    private boolean loaded;
    private boolean leaving;

    public SplashScreen(EvogenGame game) {
        super(game);
        game.assets.queueAll();
    }

    @Override
    protected void update(float delta) {
        if (!loaded) loaded = game.assets.update();
        if (loaded && time >= MIN_SECONDS && !leaving) {
            leaving = true;
            boolean direct = false;
            for (String option : DIRECT_OPTIONS) direct |= game.launchOption(option) != null;
            game.setScreenWithFade(direct ? new ConnectScreen(game) : new MenuScreen(game));
        }
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        drawBrandLogo(b, 480, 250, 520);
        float progress = Math.min(game.assets.progress(), time / MIN_SECONDS);
        b.setColor(Palette.STROKE);
        game.tex.roundedPatch(2).draw(b, 280, 180, 400, 12);
        if (progress > 0.03f) {
            b.setColor(Palette.CTA);
            game.tex.roundedPatch(2).draw(b, 280, 180, 400 * progress, 12);
        }
        b.setColor(com.badlogic.gdx.graphics.Color.WHITE);
        String tip = TIPS[(int) (time / TIP_SECONDS) % TIPS.length];
        game.fonts.draw(b, FontStyle.BODY_16, tip, 480, 150, Palette.TEXT_MUTED, Align.center);
    }
}
