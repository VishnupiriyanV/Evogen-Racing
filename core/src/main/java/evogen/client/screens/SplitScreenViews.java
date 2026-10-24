package evogen.client.screens;

import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.viewport.FitViewport;
import com.badlogic.gdx.utils.viewport.Viewport;
import java.util.function.Supplier;
import evogen.client.EvogenGame;
import evogen.client.fx.Banner;
import evogen.client.fx.Flash;
import evogen.client.fx.Particles;
import evogen.client.fx.ScreenShake;
import evogen.client.games.GameRenderContext;
import evogen.client.three.Scene3D;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;

/**
 * Two side-by-side race views (E-PLAT-3). Each half is a full 960×540 virtual screen with its own
 * viewport, 3D scene, particles, shake, flash and banner, so {@code RaceView} and its HUD run unchanged;
 * the halves are letterboxed 16:9 inside the left and right halves of the game's own letterbox.
 */
final class SplitScreenViews implements Disposable {
    static final float W = EvogenGame.W, H = EvogenGame.H;

    static final class Half {
        final FitViewport viewport = new FitViewport(W, H, new OrthographicCamera());
        final Scene3D scene = new Scene3D(viewport);
        final Particles particles;
        final ScreenShake shake = new ScreenShake();
        final Flash flash = new Flash();
        final Banner banner;
        final GameRenderContext ctx;

        Half(EvogenGame game, ClientModel model, Supplier<ClientSession> session) {
            particles = new Particles(game.tex, game.assets);
            banner = new Banner(game.fonts, game.tex);
            ctx = new GameRenderContext(game.batch, game.shapes, (OrthographicCamera) viewport.getCamera(), game.assets,
                    game.fonts, game.audio, particles, shake, flash, game.tex, game.avatars, game.toasts, model,
                    game.debug, banner, scene, game.models3D, session);
        }

        void update(float delta) {
            particles.update(delta);
            shake.update(delta);
            flash.update(delta);
            banner.update(delta);
        }
    }

    final Half left, right;

    SplitScreenViews(EvogenGame game, ClientModel secondModel, Supplier<ClientSession> secondSession) {
        left = new Half(game, game.model, game::session);
        right = new Half(game, secondModel, secondSession);
    }

    /** Split the game's letterboxed area into two halves and fit a 16:9 view into each. */
    void layout(Viewport whole) {
        int halfW = whole.getScreenWidth() / 2;
        int viewH = Math.round(halfW * H / W);
        int y = whole.getScreenY() + (whole.getScreenHeight() - viewH) / 2;
        left.viewport.setScreenBounds(whole.getScreenX(), y, halfW, viewH);
        right.viewport.setScreenBounds(whole.getScreenX() + halfW, y, halfW, viewH);
    }

    void update(float delta) {
        left.update(delta);
        right.update(delta);
    }

    @Override
    public void dispose() {
        left.scene.dispose();
        right.scene.dispose();
    }
}
