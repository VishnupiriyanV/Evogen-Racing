package party.client.games;

import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import java.util.function.Supplier;
import party.client.fx.AvatarRenderer;
import party.client.fx.Banner;
import party.client.three.Avatars3D;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.client.fx.Flash;
import party.client.fx.Particles;
import party.client.fx.ScreenShake;
import party.client.fx.TextureFactory;
import party.client.overlay.DebugFlags;
import party.client.overlay.Toast;
import party.client.services.Assets;
import party.client.services.Audio;
import party.client.services.Fonts;
import party.netclient.ClientModel;
import party.netclient.ClientSession;
import party.netclient.metrics.NetSnapshot;

/** Everything a minigame view may use to draw and send (docs/04 §3). */
public final class GameRenderContext {
    public final SpriteBatch batch;
    public final ShapeRenderer shapes;
    public final OrthographicCamera camera;
    public final Assets assets;
    public final Fonts fonts;
    public final Audio audio;
    public final Particles particles;
    public final ScreenShake shake;
    public final Flash flash;
    public final TextureFactory tex;
    public final AvatarRenderer avatars;
    public final Toast toasts;
    public final ClientModel model;
    public final DebugFlags debug;
    public final Banner banner;
    /** 3D layer and model factory, for games drawn in 3D. */
    public final Scene3D scene;
    public final Models models;
    public final Avatars3D avatars3d;
    private final Supplier<ClientSession> session;

    public GameRenderContext(SpriteBatch batch, ShapeRenderer shapes, OrthographicCamera camera, Assets assets,
                             Fonts fonts, Audio audio, Particles particles, ScreenShake shake, Flash flash,
                             TextureFactory tex, AvatarRenderer avatars, Toast toasts, ClientModel model,
                             DebugFlags debug, Banner banner, Scene3D scene, Models models, Supplier<ClientSession> session) {
        this.batch = batch;
        this.shapes = shapes;
        this.camera = camera;
        this.assets = assets;
        this.fonts = fonts;
        this.audio = audio;
        this.particles = particles;
        this.shake = shake;
        this.flash = flash;
        this.tex = tex;
        this.avatars = avatars;
        this.toasts = toasts;
        this.model = model;
        this.debug = debug;
        this.banner = banner;
        this.scene = scene;
        this.models = models;
        this.avatars3d = new Avatars3D(models);
        this.session = session;
    }

    /** The current session (it changes after a reconnect). */
    public ClientSession session() { return session.get(); }

    public NetSnapshot net() { return session.get() == null ? NetSnapshot.EMPTY : session.get().metrics(); }
}
