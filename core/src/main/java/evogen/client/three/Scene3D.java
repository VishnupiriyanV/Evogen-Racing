package evogen.client.three;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.PerspectiveCamera;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.graphics.g3d.RenderableProvider;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.decals.CameraGroupStrategy;
import com.badlogic.gdx.graphics.g3d.decals.Decal;
import com.badlogic.gdx.graphics.g3d.decals.DecalBatch;
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight;
import com.badlogic.gdx.graphics.g3d.environment.DirectionalShadowLight;
import com.badlogic.gdx.graphics.g3d.environment.PointLight;
import com.badlogic.gdx.graphics.g3d.utils.DepthShaderProvider;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.viewport.Viewport;

@SuppressWarnings("deprecation")
public final class Scene3D implements Disposable {
    public static final float UNIT = 0.05f;
    private static final int SHADOW_MAP = 2048;

    public final PerspectiveCamera camera = new PerspectiveCamera(50, 960, 540);
    public final Environment environment = new Environment();
    private final ModelBatch batch = new ModelBatch();
    private final ModelBatch shadowBatch = new ModelBatch(new DepthShaderProvider());
    private final DecalBatch decals;
    private final Viewport viewport;
    private final DirectionalLight sun;
    private DirectionalShadowLight shadow;
    private final Array<PointLight> pointLights = new Array<>();
    private final Vector3 tmp = new Vector3();
    private float shadowSize = 60;
    private com.badlogic.gdx.graphics.g3d.ModelInstance sky;

    /** A sky sphere drawn unlit around the camera behind everything; null removes it. */
    public void setSky(com.badlogic.gdx.graphics.g3d.ModelInstance sky) {
        this.sky = sky;
    }

    public Scene3D(Viewport viewport) {
        this.viewport = viewport;
        camera.near = 0.3f;
        camera.far = 400f;
        decals = new DecalBatch(new CameraGroupStrategy(camera));
        sun = new DirectionalLight().set(0.8f, 0.78f, 0.75f, -0.4f, -1f, -0.3f);
        setMood(new Color(0.35f, 0.33f, 0.42f, 1f), new Color(0.85f, 0.82f, 0.78f, 1f));
    }

    public void setMood(Color ambient, Color sunColor) {
        environment.clear();
        environment.set(new ColorAttribute(ColorAttribute.AmbientLight, ambient));
        sun.color.set(sunColor);
        environment.add(sun);
        if (shadow != null) environment.shadowMap = shadow;
        for (PointLight p : pointLights) environment.add(p);
    }

    public void setSunDirection(float x, float y, float z) {
        sun.direction.set(x, y, z).nor();
        if (shadow != null) shadow.direction.set(sun.direction);
    }

    public void enableShadows(float size) {
        shadowSize = size;
        if (shadow != null) shadow.dispose();
        shadow = new DirectionalShadowLight(SHADOW_MAP, SHADOW_MAP, size, size, 1f, 200f);
        shadow.set(0.8f, 0.78f, 0.75f, sun.direction.x, sun.direction.y, sun.direction.z);
        environment.shadowMap = shadow;
    }

    public void disableShadows() {
        if (shadow != null) shadow.dispose();
        shadow = null;
        environment.shadowMap = null;
    }

    public boolean floorAt(float vx, float vy, Vector3 out) {
        return com.badlogic.gdx.math.Intersector.intersectRayPlane(pickRay(vx, vy), FLOOR, out);
    }

    public com.badlogic.gdx.math.collision.Ray pickRay(float vx, float vy) {
        camera.update();
        return camera.getPickRay(vx, Gdx.graphics.getHeight() - 1 - vy, 0, 0, 960, 540);
    }

    private static final com.badlogic.gdx.math.Plane FLOOR = new com.badlogic.gdx.math.Plane(Vector3.Y, 0);

    public PointLight addPointLight(Color c, float x, float y, float z, float intensity) {
        PointLight p = new PointLight().set(c, x, y, z, intensity);
        pointLights.add(p);
        environment.add(p);
        return p;
    }

    /**
     * Frustum culling for model instances: each one's bounding sphere (in its own space, measured once) is moved by its
     * transform and tested against the camera. Without it every prop of a real-scale circuit (trees, lamps, stands
     * across a world kilometres wide) was drawn every frame. Very large instances (the track surfaces) always draw.
     */
    /** Weak keys: instances of an old scene drop out (ModelInstance keeps identity equals). */
    private final java.util.WeakHashMap<com.badlogic.gdx.graphics.g3d.ModelInstance, float[]> bounds = new java.util.WeakHashMap<>();
    private final com.badlogic.gdx.math.collision.BoundingBox box = new com.badlogic.gdx.math.collision.BoundingBox();
    private final Vector3 centre = new Vector3(), scaleTmp = new Vector3();
    private static final float ALWAYS_DRAW_RADIUS = 150f;

    private boolean visible(RenderableProvider r) {
        if (!(r instanceof com.badlogic.gdx.graphics.g3d.ModelInstance mi)) return true;
        float[] b = bounds.get(mi);
        if (b == null) {
            mi.calculateBoundingBox(box);
            box.getCenter(centre);
            b = new float[] {centre.x, centre.y, centre.z, box.getDimensions(scaleTmp).len() / 2f};
            bounds.put(mi, b);
        }
        mi.transform.getScale(scaleTmp);
        float radius = b[3] * Math.max(scaleTmp.x, Math.max(scaleTmp.y, scaleTmp.z));
        if (radius > ALWAYS_DRAW_RADIUS) return true;
        centre.set(b[0], b[1], b[2]).mul(mi.transform);
        return camera.frustum.sphereInFrustum(centre, radius);
    }

    /** Forget measured bounds (a new scene: instances are rebuilt). */
    public void clearCulling() { bounds.clear(); }

    public void clearPointLights() {
        for (PointLight p : pointLights) environment.remove(p);
        pointLights.clear();
    }

    public void render(Iterable<? extends RenderableProvider> things, Vector3 shadowCenter) {
        render(things, null, shadowCenter);
    }

    /** {@code overlay} (soft translucent effects) is drawn in the colour pass only, never into the shadow map. */
    public void render(Iterable<? extends RenderableProvider> things, Iterable<? extends RenderableProvider> overlay,
                       Vector3 shadowCenter) {
        render(things, things, overlay, shadowCenter);
    }

    /**
     * Like {@link #render(Iterable, Iterable, Vector3)}, but only {@code casters} go into the shadow map. Large
     * static geometry should not cast: on the race track the lamp heads and terraces threw hard, straight-edged
     * shadows across the asphalt that read as rendering seams.
     */
    public void render(Iterable<? extends RenderableProvider> things, Iterable<? extends RenderableProvider> casters,
                       Iterable<? extends RenderableProvider> overlay, Vector3 shadowCenter) {
        viewport.apply();
        camera.viewportWidth = 960;
        camera.viewportHeight = 540;
        camera.update();
        if (shadow != null) {
            shadow.begin(shadowCenter, tmp.set(sun.direction));
            shadowBatch.begin(shadow.getCamera());
            for (RenderableProvider r : casters) shadowBatch.render(r);
            shadowBatch.end();
            shadow.end();
            viewport.apply();
        }
        Gdx.gl.glClear(GL20.GL_DEPTH_BUFFER_BIT);
        if (sky != null) {
            sky.transform.setTranslation(camera.position);
            batch.begin(camera);
            batch.render(sky);
            batch.end();
            Gdx.gl.glClear(GL20.GL_DEPTH_BUFFER_BIT);
        }
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST);
        batch.begin(camera);
        for (RenderableProvider r : things) if (visible(r)) batch.render(r, environment);
        if (overlay != null) for (RenderableProvider r : overlay) if (visible(r)) batch.render(r, environment);
        batch.end();
        decals.flush();
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST);
    }

    public void decal(Decal d) {
        decals.add(d);
    }

    public static Vector3 toWorld(float simX, float simY, float height, Vector3 out) {
        return out.set(simX * UNIT, height, -simY * UNIT);
    }

    public boolean toScreen(Vector3 world, Vector2 out) {
        tmp.set(world);
        camera.project(tmp, 0, 0, 960, 540);
        out.set(tmp.x, tmp.y);
        return tmp.z < 1f;
    }

    @Override
    public void dispose() {
        batch.dispose();
        shadowBatch.dispose();
        decals.dispose();
        if (shadow != null) shadow.dispose();
    }
}
