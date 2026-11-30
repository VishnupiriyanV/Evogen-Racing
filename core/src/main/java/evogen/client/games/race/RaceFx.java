package evogen.client.games.race;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import evogen.client.services.AssetPaths;
import evogen.client.services.Assets;

/**
 * The soft, translucent things on and above the road: blob shadows under the cars, skid marks, tyre smoke and
 * additive glow sprites. They all go in one overlay list that the scene draws in the colour pass only (never the
 * shadow-map pass, where a flat quad would cast a hard-edged square). Everything is pooled: nothing is allocated
 * per frame, and each scene owns its own instance so split screen works.
 */
final class RaceFx implements Disposable {
    private static final long ATTRS = VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal
            | VertexAttributes.Usage.TextureCoordinates;
    private static final int TEX = 64, STRIP_W = 16, STRIP_H = 4;
    private static final float FALL_OFF = 2f;

    // blob shadow: above the road (0.02) and kerbs, below the light pools
    private static final float BLOB_Y = 0.045f, BLOB_W = 1.05f, BLOB_L = 2.0f, BLOB_ALPHA = 0.6f;

    // skid marks: a ring of segments, the oldest is overwritten first and every one fades with age
    private static final int SKID_MAX = 96;
    private static final float SKID_Y = 0.034f, SKID_W = 0.13f, SKID_ALPHA = 0.5f, SKID_LIFE = 25f;
    private static final float SKID_MIN_STEP = 0.1f, SKID_MAX_GAP = 1.2f;
    private static final float REAR_X = 0.3f, REAR_Z = 0.45f;

    // tyre smoke
    private static final int SMOKE_MAX = 32;
    private static final float SMOKE_LIFE = 0.9f, SMOKE_SIZE0 = 0.35f, SMOKE_SIZE1 = 1.3f, SMOKE_ALPHA = 0.38f;
    private static final float SMOKE_RISE = 0.6f, SMOKE_EVERY = 0.05f, SMOKE_Y = 0.12f, SMOKE_SPREAD = 0.15f;
    private static final Color SMOKE_TINT = new Color(0.62f, 0.62f, 0.68f, 1f);

    /**
     * Glow billboards: brake lights first ({@link #glow}), floodlight heads ({@link #lampGlow}) in their own
     * share. When both shared one 96 pool, a pack of braking cars used it up and the lamps the pool had no
     * room for went dark until the cars let off the brakes: floodlights flickering with the traffic.
     */
    private static final int BRAKE_GLOW_MAX = 2 * evogen.common.game.GameConstants.MAX_PLAYERS, LAMP_GLOW_MAX = 96;
    private static final int GLOW_MAX = BRAKE_GLOW_MAX + LAMP_GLOW_MAX;
    private static final float MIN_FACING = 0.0025f;

    private final Array<ModelInstance> overlay = new Array<>();
    private final Array<Texture> owned = new Array<>();
    private final Array<Model> models = new Array<>();
    private final Vector3 tmp = new Vector3(), tmp2 = new Vector3(), toCam = new Vector3();
    private static final Vector3 WORLD_UP = new Vector3(0, 1, 0);

    private final ModelInstance[] blobs;
    private final ModelInstance[] skids = new ModelInstance[SKID_MAX];
    private final float[] skidBorn = new float[SKID_MAX];
    private final boolean[] skidUsed = new boolean[SKID_MAX];
    private int skidHead;
    private final float[][] lastX, lastZ;
    private final boolean[][] hasLast;

    private final ModelInstance[] smoke = new ModelInstance[SMOKE_MAX];
    private final float[] smokeAge = new float[SMOKE_MAX], smokeX = new float[SMOKE_MAX], smokeY = new float[SMOKE_MAX],
            smokeZ = new float[SMOKE_MAX];
    private final boolean[] smokeUsed = new boolean[SMOKE_MAX];
    private int smokeHead;
    private float smokeTimer;

    private final ModelInstance[] glows = new ModelInstance[GLOW_MAX];
    private final float[] glowX = new float[GLOW_MAX], glowY = new float[GLOW_MAX], glowZ = new float[GLOW_MAX],
            glowSize = new float[GLOW_MAX];
    private int glowCount, brakeGlows, lampGlows;
    private float clock;

    RaceFx(Assets assets, int maxCars) {
        Texture soft = own(softDisc());
        Texture strip = own(skidStrip());
        Texture puff = assets.has(AssetPaths.PARTICLE_SMOKE) ? assets.texture(AssetPaths.PARTICLE_SMOKE) : soft;

        Model blobModel = quad(material(soft, Color.BLACK, null, blend(GL20.GL_ONE_MINUS_SRC_ALPHA, BLOB_ALPHA)));
        Model skidModel = quad(material(strip, Color.BLACK, null, blend(GL20.GL_ONE_MINUS_SRC_ALPHA, SKID_ALPHA)));
        Model smokeModel = quad(material(puff, Color.BLACK, SMOKE_TINT, blend(GL20.GL_ONE_MINUS_SRC_ALPHA, SMOKE_ALPHA)));
        Model glowModel = quad(material(soft, Color.BLACK, Color.WHITE, blend(GL20.GL_ONE, 1f)));
        blobs = new ModelInstance[maxCars];
        for (int i = 0; i < maxCars; i++) blobs[i] = new ModelInstance(blobModel);
        for (int i = 0; i < SKID_MAX; i++) skids[i] = new ModelInstance(skidModel);
        for (int i = 0; i < SMOKE_MAX; i++) smoke[i] = new ModelInstance(smokeModel);
        for (int i = 0; i < GLOW_MAX; i++) glows[i] = new ModelInstance(glowModel);
        lastX = new float[maxCars][2];
        lastZ = new float[maxCars][2];
        hasLast = new boolean[maxCars][2];
    }

    Array<ModelInstance> overlay() {
        return overlay;
    }

    /** Blob shadow under a car, following its transform (position and heading). */
    void blob(int id, ModelInstance car) {
        ModelInstance b = blobs[id];
        b.transform.set(car.transform).translate(0, BLOB_Y, 0).scale(BLOB_W, 1f, BLOB_L);
        overlay.add(b);
    }

    /** Lays rubber behind both rear wheels while {@code on}; call every frame the car is drawn. */
    void skid(int id, ModelInstance car, boolean on) {
        for (int w = 0; w < 2; w++) {
            if (!on) {
                hasLast[id][w] = false;
                continue;
            }
            tmp.set(w == 0 ? -REAR_X : REAR_X, 0, REAR_Z).mul(car.transform);
            if (!hasLast[id][w]) {
                remember(id, w);
                continue;
            }
            float dx = tmp.x - lastX[id][w], dz = tmp.z - lastZ[id][w];
            float len = (float) Math.sqrt(dx * dx + dz * dz);
            if (len > SKID_MAX_GAP) {
                remember(id, w);
            } else if (len >= SKID_MIN_STEP) {
                lay(lastX[id][w] + dx * 0.5f, tmp.y, lastZ[id][w] + dz * 0.5f, MathUtils.atan2(dx, dz), len);
                remember(id, w);
            }
        }
    }

    private void remember(int id, int w) {
        lastX[id][w] = tmp.x;
        lastZ[id][w] = tmp.z;
        hasLast[id][w] = true;
    }

    /** groundY: the height of the road under the wheel (hills); the mark sits SKID_Y above it. */
    private void lay(float x, float groundY, float z, float yawRad, float len) {
        int i = skidHead;
        skidHead = (skidHead + 1) % SKID_MAX;
        skids[i].transform.setToTranslation(x, groundY + SKID_Y, z).rotateRad(0, 1, 0, yawRad).scale(SKID_W, 1f, len + SKID_W * 0.5f);
        skidBorn[i] = clock;
        skidUsed[i] = true;
    }

    /** A puff of tyre smoke at the rear of a car; rate limited so holding a slide gives a steady trail. */
    void smoke(ModelInstance car) {
        if (smokeTimer > 0) return;
        smokeTimer = SMOKE_EVERY;
        int i = smokeHead;
        smokeHead = (smokeHead + 1) % SMOKE_MAX;
        tmp.set(MathUtils.random(-REAR_X, REAR_X), 0, REAR_Z).mul(car.transform);
        smokeX[i] = tmp.x + MathUtils.random(-SMOKE_SPREAD, SMOKE_SPREAD);
        smokeZ[i] = tmp.z + MathUtils.random(-SMOKE_SPREAD, SMOKE_SPREAD);
        smokeY[i] = SMOKE_Y;
        smokeAge[i] = 0;
        smokeUsed[i] = true;
    }

    /** An additive glow sprite for this frame only; ignored once the pool is full. */
    void glow(float x, float y, float z, float size, Color tint, float alpha) {
        if (brakeGlows >= BRAKE_GLOW_MAX) return;
        brakeGlows++;
        addGlow(x, y, z, size, tint, alpha);
    }

    /** A floodlight head; never takes the brake lights' share. */
    void lampGlow(float x, float y, float z, float size, Color tint, float alpha) {
        if (alpha <= 0 || lampGlows >= LAMP_GLOW_MAX) return;
        lampGlows++;
        addGlow(x, y, z, size, tint, alpha);
    }

    private void addGlow(float x, float y, float z, float size, Color tint, float alpha) {
        int i = glowCount++;
        glowX[i] = x;
        glowY[i] = y;
        glowZ[i] = z;
        glowSize[i] = size;
        Material m = glows[i].materials.get(0);
        ((ColorAttribute) m.get(ColorAttribute.Emissive)).color.set(tint);
        ((BlendingAttribute) m.get(BlendingAttribute.Type)).opacity = alpha;
    }

    /** Ages everything, orients the billboards towards the camera and appends all of it to the overlay list. */
    void flush(Camera cam) {
        float dt = Math.min(Gdx.graphics.getDeltaTime(), 0.1f);
        clock += dt;
        smokeTimer -= dt;
        for (int i = 0; i < SKID_MAX; i++) {
            if (!skidUsed[i]) continue;
            float k = (clock - skidBorn[i]) / SKID_LIFE;
            if (k >= 1f) {
                skidUsed[i] = false;
                continue;
            }
            ((BlendingAttribute) skids[i].materials.get(0).get(BlendingAttribute.Type)).opacity = SKID_ALPHA * (1f - k * k);
            overlay.add(skids[i]);
        }
        for (int i = 0; i < SMOKE_MAX; i++) {
            if (!smokeUsed[i]) continue;
            smokeAge[i] += dt;
            float k = smokeAge[i] / SMOKE_LIFE;
            if (k >= 1f) {
                smokeUsed[i] = false;
                continue;
            }
            smokeY[i] += SMOKE_RISE * dt;
            ((BlendingAttribute) smoke[i].materials.get(0).get(BlendingAttribute.Type)).opacity = SMOKE_ALPHA * (1f - k);
            if (billboard(smoke[i], cam, smokeX[i], smokeY[i], smokeZ[i], MathUtils.lerp(SMOKE_SIZE0, SMOKE_SIZE1, k))) {
                overlay.add(smoke[i]);
            }
        }
        for (int i = 0; i < glowCount; i++) {
            if (billboard(glows[i], cam, glowX[i], glowY[i], glowZ[i], glowSize[i])) overlay.add(glows[i]);
        }
        glowCount = brakeGlows = lampGlows = 0;
    }

    void endFrame() {
        overlay.clear();
    }

    /** A vertical quad turned to face the camera around the Y axis; false when the camera is straight above. */
    private boolean billboard(ModelInstance m, Camera cam, float x, float y, float z, float size) {
        toCam.set(cam.position.x - x, 0, cam.position.z - z);
        if (toCam.len2() < MIN_FACING) return false;
        m.transform.setToWorld(tmp2.set(x, y, z), WORLD_UP, toCam).scale(size, 1f, size);
        return true;
    }

    private static Material material(Texture t, Color diffuse, Color emissive, BlendingAttribute blend) {
        Material m = new Material(TextureAttribute.createDiffuse(t), ColorAttribute.createDiffuse(diffuse),
                ColorAttribute.createEmissive(emissive != null ? emissive : Color.BLACK), blend,
                IntAttribute.createCullFace(GL20.GL_NONE),
                // read the depth buffer (cars hide a glow behind them) but never write it, so draw order cannot cut holes
                new DepthTestAttribute(GL20.GL_LEQUAL, false));
        return m;
    }

    private static BlendingAttribute blend(int dst, float opacity) {
        return new BlendingAttribute(GL20.GL_SRC_ALPHA, dst, opacity);
    }

    /** A unit square on the XZ plane, facing up. */
    private Model quad(Material m) {
        Model q = new ModelBuilder().createRect(-0.5f, 0, 0.5f, 0.5f, 0, 0.5f, 0.5f, 0, -0.5f, -0.5f, 0, -0.5f,
                0, 1, 0, m, ATTRS);
        models.add(q);
        return q;
    }

    private Texture own(Pixmap p) {
        Texture t = new Texture(p);
        p.dispose();
        t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        owned.add(t);
        return t;
    }

    /** White disc fading to nothing at the rim; coloured by the material. */
    private static Pixmap softDisc() {
        Pixmap p = new Pixmap(TEX, TEX, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        float c = (TEX - 1) / 2f;
        for (int y = 0; y < TEX; y++) {
            for (int x = 0; x < TEX; x++) {
                float d = (float) Math.hypot(x - c, y - c) / c;
                float a = d >= 1 ? 0 : (float) Math.pow(1 - d * d, FALL_OFF);
                p.setColor(1f, 1f, 1f, a);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    /** Across the strip (x): solid in the middle, soft at both edges; constant along it (y). */
    private static Pixmap skidStrip() {
        Pixmap p = new Pixmap(STRIP_W, STRIP_H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        for (int x = 0; x < STRIP_W; x++) {
            float d = Math.abs((x + 0.5f) / STRIP_W * 2f - 1f);
            float a = MathUtils.clamp((1f - d) * 2.5f, 0f, 1f);
            for (int y = 0; y < STRIP_H; y++) {
                p.setColor(1f, 1f, 1f, a);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    @Override
    public void dispose() {
        for (Model m : models) m.dispose();
        for (Texture t : owned) t.dispose();
        models.clear();
        owned.clear();
    }
}
