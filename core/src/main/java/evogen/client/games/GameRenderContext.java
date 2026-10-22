package evogen.client.games;

import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import java.util.function.Supplier;
import evogen.client.fx.AvatarRenderer;
import evogen.client.fx.Banner;
import evogen.client.three.Avatars3D;
import evogen.client.three.Models;
import evogen.client.three.Scene3D;
import evogen.client.fx.Flash;
import evogen.client.fx.Particles;
import evogen.client.fx.ScreenShake;
import evogen.client.fx.TextureFactory;
import evogen.client.overlay.DebugFlags;
import evogen.client.overlay.Toast;
import evogen.client.services.Assets;
import evogen.client.services.Audio;
import evogen.client.services.Fonts;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.metrics.NetSnapshot;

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

    public ClientSession session() { return session.get(); }

    public NetSnapshot net() { return session.get() == null ? NetSnapshot.EMPTY : session.get().metrics(); }
}
