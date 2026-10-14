package party.client.games.hunt;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.RenderableProvider;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.environment.PointLight;
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.BoxShapeBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import java.util.Random;
import party.client.services.Palette;
import party.client.three.Avatars3D;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.common.game.hunt.HuntMap;
import party.common.game.hunt.Visibility;

/**
 * Shadow Hunt in 3D: a walled graveyard maze at night. Walls are stone boxes clad with Kenney
 * graveyard-kit wall tiles, an iron fence rings the map, pines and crypts stand outside, lanterns
 * glow on three walls. Players are Cube Pets; the hunter carries a flashlight whose light on the
 * floor is the exact vision cone (cut by walls). Every model has a procedural fallback.
 */
final class HuntScene3D implements Disposable {
    private static final float U = Scene3D.UNIT;
    private static final float WALL_H = 1.5f;
    private static final float MAP_W = HuntMap.WIDTH * U, MAP_D = HuntMap.HEIGHT * U;
    private static final float OUTSIDE = 9f;
    private static final Color GROUND = Color.valueOf("1E2B22"), OUTER = Color.valueOf("121A16");
    private static final Color STONE = Color.valueOf("4A4E5A"), STONE_TOP = Color.valueOf("5C6170");
    private static final Color LANTERN = Color.valueOf("FFB25C");
    private static final float CAM_UP = 17f, CAM_BACK = 10f, CAM_RATE = 5f;
    private static final float HALF_CONE = 35 * MathUtils.degreesToRadians;
    private static final float[][] LANTERNS = {{480, 262}, {132, 320}, {828, 320}};
    private static final String DIR = "models/hunt/";

    private final Scene3D scene;
    private final Models models;
    private final Avatars3D avatars;
    private final Array<ModelInstance> world = new Array<>();
    private final Array<RenderableProvider> frame = new Array<>();
    private final ModelInstance[] pets = new ModelInstance[4], bases = new ModelInstance[4], scanRings = new ModelInstance[4];
    private final int[] petAvatar = {-1, -1, -1, -1};
    private final LightFan fanOuter = new LightFan(Color.WHITE, 0.16f), fanInner = new LightFan(Color.WHITE, 0.14f);
    private final ModelInstance torch, scanWave;
    private final PointLight flashlight, scanLight;
    private final Vector3 camPos = new Vector3(), camLook = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private final Color tmpColor = new Color();
    private boolean camPlaced;

    HuntScene3D(Scene3D scene, Models models, Avatars3D avatars) {
        this.scene = scene;
        this.models = models;
        this.avatars = avatars;
        scene.disableShadows();
        scene.clearPointLights();
        buildGround();
        buildWalls();
        buildFence();
        buildScenery();
        for (float[] l : LANTERNS) buildLantern(l[0], l[1]);
        flashlight = scene.addPointLight(Color.WHITE, 0, -10, 0, 0);
        scanLight = scene.addPointLight(Palette.GOLD, 0, -10, 0, 0);
        torch = new ModelInstance(models.custom("hunt-torch", mb -> {
            BoxShapeBuilder.build(Models.part(mb, "body", Models.plain(Color.valueOf("2B2B33"))), 0, 0, 0, 0.16f, 0.16f, 0.5f);
            BoxShapeBuilder.build(Models.part(mb, "lens", Models.glow(Color.valueOf("FFF4C8"))), 0, 0, 0.27f, 0.2f, 0.2f, 0.06f);
        }));
        scanWave = new ModelInstance(models.cylinder("hunt-scan", 1, 0.04f, 1, 64, Models.translucent(Palette.GOLD, 0.4f)));
        setNight(false);
    }

    /** The hunter's world is darker: only its flashlight shows much. Hiders see by moonlight. */
    void setNight(boolean hunterView) {
        if (hunterView) scene.setMood(new Color(0.09f, 0.09f, 0.15f, 1), new Color(0.13f, 0.14f, 0.24f, 1));
        else scene.setMood(new Color(0.2f, 0.21f, 0.32f, 1), new Color(0.3f, 0.33f, 0.48f, 1));
        scene.setSunDirection(-0.35f, -1f, -0.45f);
    }

    // =====================================================================================
    // Building
    // =====================================================================================

    private void buildGround() {
        world.add(new ModelInstance(models.custom("hunt-ground", mb -> {
            // tessellated so the point lights (per-vertex) light the floor smoothly
            var inner = Models.part(mb, "inner", Models.plain(GROUND));
            for (float x = 0; x < MAP_W; x += 1) {
                for (float z = 0; z < MAP_D; z += 1) {
                    float x1 = Math.min(MAP_W, x + 1), z1 = Math.min(MAP_D, z + 1);
                    inner.rect(x, 0, -z, x1, 0, -z, x1, 0, -z1, x, 0, -z1, 0, 1, 0);
                }
            }
            var outer = Models.part(mb, "outer", Models.plain(OUTER));
            for (float x = -OUTSIDE; x < MAP_W + OUTSIDE; x += 2) {
                for (float z = -OUTSIDE; z < MAP_D + OUTSIDE; z += 2) {
                    if (x >= 0 && x + 2 <= MAP_W && z >= 0 && z + 2 <= MAP_D) continue;
                    outer.rect(x, -0.01f, -z, x + 2, -0.01f, -z, x + 2, -0.01f, -z - 2, x, -0.01f, -z - 2, 0, 1, 0);
                }
            }
        })));
    }

    private void buildWalls() {
        Model tile = models.file(DIR + "stone-wall.obj");
        Model column = models.file(DIR + "stone-wall-column.obj");
        for (int[] w : HuntMap.WALLS) {
            float cx = (w[0] + w[2] / 2f) * U, cz = -(w[1] + w[3] / 2f) * U, ww = w[2] * U, wd = w[3] * U;
            float inset = tile != null ? 0.08f : 0;
            Model core = models.box("hunt-wall-" + w[2] + "x" + w[3], ww - inset, WALL_H, wd - inset,
                    Models.plain(tile != null ? STONE : STONE_TOP));
            ModelInstance c = new ModelInstance(core);
            c.transform.setToTranslation(cx, WALL_H / 2, cz);
            world.add(c);
            if (tile == null) continue;
            float x0 = w[0] * U, x1 = (w[0] + w[2]) * U, z0 = -w[1] * U, z1 = -(w[1] + w[3]) * U;
            cladFace(tile, x0, z0, x1, z0, 0);      // south face (sim y0), outward +z
            cladFace(tile, x0, z1, x1, z1, 180);    // north face, outward -z
            cladFace(tile, x1, z0, x1, z1, 90);     // east face, outward +x
            cladFace(tile, x0, z0, x0, z1, -90);    // west face, outward -x
            if (column != null) {
                // columns at the two ends of the long axis
                boolean horizontal = w[2] >= w[3];
                float[][] ends = horizontal ? new float[][] {{x0, cz}, {x1, cz}} : new float[][] {{cx, z0}, {cx, z1}};
                for (float[] e : ends) {
                    ModelInstance col = new ModelInstance(column);
                    col.transform.setToTranslation(e[0], 0, e[1]).scale(1.4f, WALL_H / 0.85f * 1.08f, 1.4f).translate(0, 0, 0.4f);
                    world.add(col);
                }
            }
        }
    }

    /** Wall tiles along one face from (ax, az) to (bx, bz), their fronts on the face, facing yawDeg. */
    private void cladFace(Model tile, float ax, float az, float bx, float bz, float yawDeg) {
        float len = (float) Math.hypot(bx - ax, bz - az);
        int n = Math.max(1, Math.round(len / 1.2f));
        float seg = len / n;
        for (int i = 0; i < n; i++) {
            float t = (i + 0.5f) / n;
            ModelInstance m = new ModelInstance(tile);
            // the tile spans z -0.5..-0.3: shift it so its front (z = -0.3 -> 0) lies on the face and it sinks inward
            m.transform.setToTranslation(ax + (bx - ax) * t, 0, az + (bz - az) * t).rotate(Vector3.Y, yawDeg)
                    .scale(seg, WALL_H / 0.72f, 1).translate(0, 0, 0.3f);
            world.add(m);
        }
    }

    private void buildFence() {
        Model fence = models.file(DIR + "iron-fence.obj");
        Model post = fence == null ? models.box("hunt-fence", 1f, 0.9f, 0.08f, Models.plain(Color.valueOf("2A2A30"))) : null;
        for (int edge = 0; edge < 4; edge++) {
            boolean alongX = edge < 2;
            float len = alongX ? MAP_W : MAP_D;
            int n = Math.round(len);
            for (int i = 0; i < n; i++) {
                float t = (i + 0.5f) * len / n;
                float x = alongX ? t : (edge == 2 ? -0.15f : MAP_W + 0.15f);
                float z = alongX ? (edge == 0 ? 0.15f : -MAP_D - 0.15f) : -t;
                ModelInstance m = new ModelInstance(fence != null ? fence : post);
                m.transform.setToTranslation(x, fence != null ? 0 : 0.45f, z).rotate(Vector3.Y, alongX ? 0 : 90)
                        .scale(len / n, 1.1f, 1);
                if (fence != null) m.transform.translate(0, 0, 0.33f);
                world.add(m);
            }
        }
    }

    private void buildScenery() {
        Random r = new Random(5); // the same graveyard every time
        Model pine = models.file(DIR + "pine.obj"), crooked = models.file(DIR + "pine-crooked.obj");
        Model treeFallback = models.cone("hunt-tree", 1.4f, 3f, 1.4f, 7, Models.plain(Color.valueOf("173A2A")));
        for (int i = 0; i < 70; i++) {
            float x = -OUTSIDE + r.nextFloat() * (MAP_W + 2 * OUTSIDE), z = -(-OUTSIDE + r.nextFloat() * (MAP_D + 2 * OUTSIDE));
            if (x > -1.2f && x < MAP_W + 1.2f && z < 1.2f && z > -MAP_D - 1.2f) continue; // outside the fence only
            Model m = pine != null ? (r.nextBoolean() || crooked == null ? pine : crooked) : treeFallback;
            ModelInstance t = new ModelInstance(m);
            float s = pine != null ? 1.6f + r.nextFloat() * 1.2f : 1f;
            t.transform.setToTranslation(x, pine != null ? 0 : 1.5f, z).rotate(Vector3.Y, r.nextFloat() * 360).scale(s, s, s);
            world.add(t);
        }
        Model crypt = models.file(DIR + "crypt-small.obj");
        if (crypt != null) {
            float[][] spots = {{-3.5f, 3f}, {MAP_W + 3.5f, 3f}, {-3.5f, -MAP_D - 3f}, {MAP_W + 3.5f, -MAP_D - 3f}, {MAP_W / 2, 4f}};
            for (float[] s : spots) {
                ModelInstance c = new ModelInstance(crypt);
                c.transform.setToTranslation(s[0], 0, s[1]).rotate(Vector3.Y, s[1] > 0 ? 180 : 0).scale(2.2f, 2.2f, 2.2f);
                world.add(c);
            }
        }
        // gravestones in rows along the long walls, out of the way of the paths
        Model[] stones = {models.file(DIR + "gravestone-cross.obj"), models.file(DIR + "gravestone-round.obj"),
                models.file(DIR + "gravestone-bevel.obj"), models.file(DIR + "gravestone-broken.obj")};
        Model pumpkin = models.file(DIR + "pumpkin-carved.obj");
        for (int[] w : HuntMap.WALLS) {
            boolean horizontal = w[2] >= w[3];
            int len = horizontal ? w[2] : w[3];
            for (int along = 30; along < len - 20; along += 46) {
                for (int side = -1; side <= 1; side += 2) {
                    if (r.nextFloat() < 0.45f) continue;
                    float sx, sy, yaw;
                    if (horizontal) {
                        sx = w[0] + along;
                        sy = side < 0 ? w[1] - 9 : w[1] + w[3] + 9;
                        yaw = side < 0 ? 0 : 180;
                    } else {
                        sx = side < 0 ? w[0] - 9 : w[0] + w[2] + 9;
                        sy = w[1] + along;
                        yaw = side < 0 ? -90 : 90;
                    }
                    Model m = r.nextFloat() < 0.12f && pumpkin != null ? pumpkin : stones[r.nextInt(stones.length)];
                    if (m == null) continue;
                    ModelInstance g = new ModelInstance(m);
                    g.transform.setToTranslation(sx * U, 0, -sy * U).rotate(Vector3.Y, yaw + r.nextFloat() * 16 - 8).scale(1.1f, 1.1f, 1.1f);
                    world.add(g);
                }
            }
        }
    }

    private void buildLantern(float simX, float simY) {
        Model lantern = models.file(DIR + "lantern-candle.obj");
        ModelInstance l = new ModelInstance(lantern != null ? lantern
                : models.box("hunt-lantern", 0.25f, 0.4f, 0.25f, Models.glow(LANTERN)));
        l.transform.setToTranslation(simX * U, WALL_H + (lantern != null ? 0 : 0.2f), -simY * U).scale(1.6f, 1.6f, 1.6f);
        world.add(l);
        ModelInstance glow = new ModelInstance(models.sphere("hunt-lantern-glow", 0.35f, 10, Models.glow(LANTERN)));
        glow.transform.setToTranslation(simX * U, WALL_H + 0.35f, -simY * U);
        world.add(glow);
        scene.addPointLight(LANTERN, simX * U, WALL_H + 0.9f, -simY * U, 9f);
    }

    // =====================================================================================
    // Per frame
    // =====================================================================================

    /** A player. alpha fades sight changes in and out; ghosts float, see-through. */
    void placePet(int id, int avatarIdx, int colorIdx, float simX, float simY, float headingRad, float alpha,
                  boolean ghost, boolean hunter, boolean scanned, float time) {
        if (id < 0 || id >= pets.length || alpha <= 0.01f) return;
        if (pets[id] == null || petAvatar[id] != avatarIdx) {
            pets[id] = avatars.pet(avatarIdx, colorIdx);
            bases[id] = avatars.base(colorIdx);
            petAvatar[id] = avatarIdx;
        }
        float a = ghost ? alpha * 0.4f : alpha;
        float lift = ghost ? 0.5f + 0.15f * MathUtils.sin(time * 3 + id) : 0;
        float scale = hunter ? 1.15f : 1f;
        float yaw = 90 + headingRad * MathUtils.radiansToDegrees;
        Scene3D.toWorld(simX, simY, lift, tmp);
        Avatars3D.place(pets[id], ghost ? null : bases[id], tmp, yaw, scale);
        setOpacity(pets[id], a);
        frame.add(pets[id]);
        if (!ghost) {
            setOpacity(bases[id], a);
            frame.add(bases[id]);
        }
        if (hunter) {
            torch.transform.setToTranslation(tmp).rotate(Vector3.Y, yaw).translate(0.42f * scale, 0.75f * scale, 0.55f * scale);
            setOpacity(torch, a);
            frame.add(torch);
        }
        if (scanned) {
            if (scanRings[id] == null) {
                scanRings[id] = new ModelInstance(models.cylinder("hunt-scan-ring", 2.4f, 0.05f, 2.4f, 32,
                        Models.translucent(Palette.GOLD, 0.55f)));
            }
            scanRings[id].transform.setToTranslation(tmp.x, 0.05f, tmp.z).scale(1 + 0.1f * MathUtils.sin(time * 10), 1, 1 + 0.1f * MathUtils.sin(time * 10));
            frame.add(scanRings[id]);
        }
    }

    private static void setOpacity(ModelInstance inst, float a) {
        for (Material m : inst.materials) {
            if (a >= 0.99f) {
                m.remove(BlendingAttribute.Type);
            } else {
                BlendingAttribute b = (BlendingAttribute) m.get(BlendingAttribute.Type);
                if (b == null) m.set(new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, a));
                else b.opacity = a;
            }
        }
    }

    /** The hunter's light: the floor fan (cut by walls) and a point light ahead of it. strength 0..1 fades it. */
    void flashlight(float simX, float simY, float headingRad, Color hunterColor, float strength) {
        if (strength <= 0.01f) {
            hideFlashlight();
            return;
        }
        tmpColor.set(hunterColor).lerp(Color.WHITE, 0.45f);
        fanOuter.setColor(tmpColor);
        fanInner.setColor(tmpColor);
        fanOuter.setOpacity(0.2f * strength);
        fanInner.setOpacity(0.16f * strength);
        fanOuter.update(simX, simY, headingRad, HALF_CONE, Visibility.HUNTER_RANGE, 0.03f);
        fanInner.update(simX, simY, headingRad, HALF_CONE * 0.8f, Visibility.HUNTER_RANGE * 0.55f, 0.035f);
        frame.add(fanOuter);
        frame.add(fanInner);
        float ahead = 70;
        flashlight.color.set(tmpColor);
        flashlight.position.set((simX + MathUtils.cos(headingRad) * ahead) * U, 1.4f, -(simY + MathUtils.sin(headingRad) * ahead) * U);
        flashlight.intensity = 14f * strength;
    }

    void hideFlashlight() {
        fanOuter.hide();
        fanInner.hide();
        flashlight.intensity = 0;
    }

    /** The scan: a gold ring sweeping out from the hunter. progress 0..1, or < 0 for none. */
    void scanPulse(float simX, float simY, float progress) {
        if (progress < 0 || progress > 1) {
            scanLight.intensity = 0;
            return;
        }
        float radius = 1 + progress * 30;
        scanWave.transform.setToTranslation(simX * U, 0.06f, -simY * U).scale(radius * 2, 1, radius * 2);
        ((BlendingAttribute) scanWave.materials.get(0).get(BlendingAttribute.Type)).opacity = 0.45f * (1 - progress);
        frame.add(scanWave);
        scanLight.position.set(simX * U, 3f, -simY * U);
        scanLight.intensity = 40f * (1 - progress);
    }

    /** Angled overhead camera following a sim point, smoothed. */
    void follow(float simX, float simY, float delta) {
        tmp.set(simX * U, CAM_UP, -simY * U + CAM_BACK);
        tmp2.set(simX * U, 0, -simY * U - 0.5f);
        if (!camPlaced) {
            camPos.set(tmp);
            camLook.set(tmp2);
            camPlaced = true;
        } else {
            float k = 1f - (float) Math.exp(-CAM_RATE * delta);
            camPos.lerp(tmp, k);
            camLook.lerp(tmp2, k);
        }
    }

    void overview() {
        camPos.set(MAP_W / 2, 34, 8);
        camLook.set(MAP_W / 2, 0, -MAP_D / 2);
        camPlaced = true;
    }

    void render(float shakeX, float shakeY) {
        scene.camera.position.set(camPos).add(shakeX * 0.02f, shakeY * 0.02f, 0);
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(camLook);
        scene.camera.update();
        for (ModelInstance m : world) frame.add(m);
        scene.render(frame, camLook);
        frame.clear();
    }

    @Override
    public void dispose() {
        fanOuter.dispose();
        fanInner.dispose();
        scene.clearPointLights();
    }
}
