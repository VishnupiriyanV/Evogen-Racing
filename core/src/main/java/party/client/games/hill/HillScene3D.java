package party.client.games.hill;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import party.client.services.Palette;
import party.client.three.Avatars3D;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.common.game.GameConstants;
import party.common.game.hill.ArenaSim;

/**
 * King of the Hill in 3D: a raised hex-tiled platform with a violet neon rim over a dark pit, a
 * pulsing gold zone that shrinks with the server's radius, Kenney mini-arena columns and banners
 * around it, and each player as their Cube Pet riding a glowing disc in their seat colour.
 * Everything has a procedural fallback; the simulation plane maps to the floor through Scene3D.UNIT.
 */
final class HillScene3D {
    private static final float U = Scene3D.UNIT;
    static final float CX = ArenaSim.ARENA_X * U, CZ = -ArenaSim.ARENA_Y * U;
    private static final float ARENA_R = ArenaSim.ARENA_RADIUS * U;
    private static final float DISC_D = 2 * ArenaSim.DISC_RADIUS * U;
    private static final float PLATFORM_H = 1.2f, PIT_Y = -3f;
    private static final float HEX_R = 0.95f, HEX_GAP = 0.07f;
    private static final float PET_SCALE = 0.72f;
    /** Avatars3D.base is 1.8 units across at scale 1. */
    private static final float BASE_DIAMETER = 1.8f;
    private static final float CAM_UP = 16.5f, CAM_BACK = 12.5f, CAM_FOLLOW = 0.18f, CAM_RATE = 3f;
    private static final int COLUMNS = 12, RING_SEGMENTS = 96;
    private static final float FLASH_SECONDS = 0.45f;
    private static final Color PIT = Color.valueOf("05040A"), PLATFORM = Color.valueOf("0B0916"), GAP = Color.valueOf("07060E");
    private static final Color[] HEX_TONES = {Color.valueOf("161229"), Color.valueOf("1C1735"), Color.valueOf("120F22")};

    private final Scene3D scene;
    private final Models models;
    private final Avatars3D avatars;
    private final Array<ModelInstance> world = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    private final ModelInstance[] pets = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] bases = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] halos = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] streaks = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final float[] yaw = new float[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] zoneLayers = new ModelInstance[3];
    private final ModelInstance zoneRing;
    private ModelInstance trophy;
    private final ModelInstance ghost;
    private final ModelInstance[] rewindRings = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] flashes = new ModelInstance[8];
    private final float[] flashAge = new float[8], flashX = new float[8], flashZ = new float[8];
    private final Vector3 camPos = new Vector3(), camLook = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private boolean camPlaced;
    private float time;

    HillScene3D(Scene3D scene, Models models, Avatars3D avatars) {
        this.scene = scene;
        this.models = models;
        this.avatars = avatars;
        buildArena();
        buildScenery();
        Model disc = models.cylinder("hill-zone-disc", 1, 0.03f, 1, 64, Models.translucent(Palette.GOLD, 0.2f));
        for (int i = 0; i < zoneLayers.length; i++) zoneLayers[i] = new ModelInstance(disc);
        zoneRing = new ModelInstance(models.custom("hill-zone-ring", mb -> annulus(Models.part(mb, "ring",
                Models.doubleSided(Models.glow(Palette.GOLD))), 0.955f, 1f, 0, RING_SEGMENTS)));
        ghost = new ModelInstance(models.cylinder("hill-ghost", DISC_D, 0.1f, DISC_D, 32, Models.translucent(Palette.DIAGNOSTIC, 0.35f)));
        Model ring = models.custom("hill-rewind-ring", mb -> annulus(Models.part(mb, "ring",
                Models.doubleSided(Models.glow(Palette.DIAGNOSTIC))), 0.82f, 1f, 0, 48));
        for (int i = 0; i < rewindRings.length; i++) rewindRings[i] = new ModelInstance(ring);
        Model flash = models.custom("hill-flash-ring", mb -> annulus(Models.part(mb, "ring",
                Models.doubleSided(Models.translucent(Color.WHITE, 0.8f))), 0.8f, 1f, 0, 48));
        for (int i = 0; i < flashes.length; i++) {
            flashes[i] = new ModelInstance(flash);
            flashAge[i] = FLASH_SECONDS;
        }
    }

    // =====================================================================================
    // Building
    // =====================================================================================

    private void buildArena() {
        ModelInstance pit = new ModelInstance(models.box("hill-pit", 160, 0.2f, 160, Models.plain(PIT)));
        pit.transform.setToTranslation(CX, PIT_Y - 0.1f, CZ);
        world.add(pit);
        ModelInstance platform = new ModelInstance(models.cylinder("hill-platform", 2 * ARENA_R, PLATFORM_H, 2 * ARENA_R, 96,
                Models.plain(PLATFORM)));
        platform.transform.setToTranslation(CX, -PLATFORM_H / 2, CZ);
        world.add(platform);
        ModelInstance tiles = new ModelInstance(models.custom("hill-hex-floor", this::hexFloor));
        tiles.transform.setToTranslation(CX, 0, CZ);
        world.add(tiles);
        ModelInstance rim = new ModelInstance(models.custom("hill-rim", mb -> {
            // write each part completely before starting the next (ModelBuilder ends a part on the next)
            MeshPartBuilder top = Models.part(mb, "rim-top", Models.doubleSided(Models.glow(Palette.VIOLET)));
            annulus(top, ARENA_R - 0.18f, ARENA_R + 0.05f, 0.05f, RING_SEGMENTS);
            MeshPartBuilder wall = Models.part(mb, "rim-wall", Models.doubleSided(Models.glow(Palette.VIOLET)));
            wallRing(wall, ARENA_R + 0.05f, -0.35f, 0.05f, RING_SEGMENTS);
            MeshPartBuilder halo = Models.part(mb, "rim-halo", Models.doubleSided(Models.translucent(Palette.VIOLET, 0.16f)));
            annulus(halo, ARENA_R + 0.05f, ARENA_R + 1.1f, 0.0f, RING_SEGMENTS);
        }));
        rim.transform.setToTranslation(CX, 0, CZ);
        world.add(rim);
    }

    /** Hexagon tiles in three dark tones; the gaps between them show the darker platform: a hex grid. */
    private void hexFloor(ModelBuilder mb) {
        float w = (float) Math.sqrt(3) * HEX_R; // centre-to-centre across flats
        int n = (int) (ARENA_R / w) + 2;
        float r = HEX_R - HEX_GAP;
        for (int tone = 0; tone < HEX_TONES.length; tone++) {
            MeshPartBuilder part = Models.part(mb, "hex" + tone, Models.doubleSided(Models.plain(HEX_TONES[tone])));
            for (int q = -n; q <= n; q++) {
                for (int s = -n; s <= n; s++) {
                    float x = w * (q + s / 2f), z = 1.5f * HEX_R * s;
                    if (Math.hypot(x, z) + HEX_R > ARENA_R - 0.2f) continue;
                    if (Math.floorMod(q * 7 + s * 13 + q * s, HEX_TONES.length) != tone) continue;
                    hexagon(part, x, z, r);
                }
            }
        }
        MeshPartBuilder gaps = Models.part(mb, "gaps", Models.doubleSided(Models.plain(GAP)));
        annulus(gaps, 0, ARENA_R, 0.004f, RING_SEGMENTS);
    }

    private static void hexagon(MeshPartBuilder p, float cx, float cz, float r) {
        float[] vx = new float[6], vz = new float[6];
        for (int i = 0; i < 6; i++) {
            float a = MathUtils.PI / 3 * i + MathUtils.PI / 6;
            vx[i] = cx + r * MathUtils.cos(a);
            vz[i] = cz + r * MathUtils.sin(a);
        }
        float y = 0.01f;
        p.rect(vx[0], y, vz[0], vx[1], y, vz[1], vx[2], y, vz[2], vx[3], y, vz[3], 0, 1, 0);
        p.rect(vx[3], y, vz[3], vx[4], y, vz[4], vx[5], y, vz[5], vx[0], y, vz[0], 0, 1, 0);
    }

    /** A flat ring (or a disc when inner = 0) at height y, centred on the origin. */
    static void annulus(MeshPartBuilder p, float inner, float outer, float y, int segments) {
        for (int i = 0; i < segments; i++) {
            float a0 = MathUtils.PI2 * i / segments, a1 = MathUtils.PI2 * (i + 1) / segments;
            float c0 = MathUtils.cos(a0), s0 = MathUtils.sin(a0), c1 = MathUtils.cos(a1), s1 = MathUtils.sin(a1);
            p.rect(inner * c0, y, inner * s0, outer * c0, y, outer * s0, outer * c1, y, outer * s1, inner * c1, y, inner * s1, 0, 1, 0);
        }
    }

    private static void wallRing(MeshPartBuilder p, float r, float y0, float y1, int segments) {
        for (int i = 0; i < segments; i++) {
            float a0 = MathUtils.PI2 * i / segments, a1 = MathUtils.PI2 * (i + 1) / segments;
            float c0 = MathUtils.cos(a0), s0 = MathUtils.sin(a0), c1 = MathUtils.cos(a1), s1 = MathUtils.sin(a1);
            p.rect(r * c0, y0, r * s0, r * c1, y0, r * s1, r * c1, y1, r * s1, r * c0, y1, r * s0, c0, 0, s0);
        }
    }

    /** Kenney mini-arena columns and banners stand in the pit around the platform; a trophy hovers over the hill. */
    private void buildScenery() {
        Model column = models.file("models/hill/column.obj");
        Model banner = models.file("models/hill/banner.obj");
        Model statue = models.file("models/hill/statue.obj");
        Model fallbackColumn = models.cylinder("hill-column", 0.6f, 1f, 0.6f, 12, Models.plain(Color.valueOf("C9A27E")));
        float ring = ARENA_R + 3.2f;
        for (int i = 0; i < COLUMNS; i++) {
            float a = MathUtils.PI2 * (i + 0.5f) / COLUMNS;
            float x = CX + ring * MathUtils.cos(a), z = CZ + ring * MathUtils.sin(a);
            boolean bannerSlot = i % 3 == 1 && banner != null;
            ModelInstance m = new ModelInstance(bannerSlot ? banner : column != null ? column : fallbackColumn);
            float s = bannerSlot ? 3.6f : 4.2f;
            float y = column != null || bannerSlot ? PIT_Y : PIT_Y + s / 2;
            // face the arena centre
            m.transform.setToTranslation(x, y, z).rotate(Vector3.Y, -a * MathUtils.radiansToDegrees - 90).scale(s, s, s);
            world.add(m);
        }
        if (statue != null) {
            for (int i = 0; i < 4; i++) {
                float a = MathUtils.PI2 * i / 4 + MathUtils.PI / 4;
                float r = ARENA_R + 7f;
                ModelInstance m = new ModelInstance(statue);
                m.transform.setToTranslation(CX + r * MathUtils.cos(a), PIT_Y, CZ + r * MathUtils.sin(a))
                        .rotate(Vector3.Y, -a * MathUtils.radiansToDegrees - 90).scale(4.5f, 4.5f, 4.5f);
                world.add(m);
            }
        }
        Model cup = models.file("models/hill/trophy.obj");
        trophy = new ModelInstance(cup != null ? cup : models.cone("hill-trophy", 0.5f, 0.6f, 0.5f, 12, Models.glow(Palette.GOLD)));
    }

    // =====================================================================================
    // Per frame
    // =====================================================================================

    void update(float delta) {
        time += delta;
        for (int i = 0; i < flashes.length; i++) flashAge[i] += delta;
    }

    /** The zone: three stacked translucent discs (a cheap radial gradient) and a glowing ring. */
    void zone(float radiusPx, float pulse) {
        float r = radiusPx * U;
        float[] scale = {1f, 0.72f, 0.42f};
        for (int i = 0; i < zoneLayers.length; i++) {
            ModelInstance m = zoneLayers[i];
            ((BlendingAttribute) m.materials.get(0).get(BlendingAttribute.Type)).opacity = 0.12f + 0.08f * pulse;
            float d = 2 * r * scale[i];
            m.transform.setToTranslation(CX, 0.02f + 0.004f * i, CZ).scale(d, 1, d);
            frame.add(m);
        }
        float ringR = r * (1f + 0.012f * pulse);
        zoneRing.transform.setToTranslation(CX, 0.035f, CZ).scale(ringR, 1, ringR);
        frame.add(zoneRing);
        trophy.transform.setToTranslation(CX, 3.4f + 0.25f * MathUtils.sin(time * 1.6f), CZ).rotate(Vector3.Y, time * 50).scale(2.6f, 2.6f, 2.6f);
        frame.add(trophy);
    }

    /**
     * A player at sim (x, y) px. height lifts or drops the whole disc (respawn animation), scale
     * shrinks it while falling. headingRad/speed point the pet (and the dash streak) along its travel.
     */
    void player(int id, int avatarIdx, int colorIdx, float simX, float simY, float height, float scale,
                float headingRad, float speedPx, boolean dashing, float glow) {
        if (pets[id] == null) {
            pets[id] = avatars.pet(avatarIdx, colorIdx);
            bases[id] = avatars.base(colorIdx);
            halos[id] = new ModelInstance(models.cylinder("hill-halo-" + colorIdx, 1, 0.02f, 1, 32,
                    Models.translucent(Palette.player(colorIdx), 0.3f)));
            streaks[id] = new ModelInstance(models.box("hill-streak", 1, 0.06f, 1, Models.translucent(Color.WHITE, 0.45f)));
            yaw[id] = 0;
        }
        if (speedPx > 0.4f) {
            // pets face +z at yaw 0; sim heading h points along (cos h, 0, -sin h) in the world
            float want = MathUtils.atan2(MathUtils.cos(headingRad), -MathUtils.sin(headingRad)) * MathUtils.radiansToDegrees;
            float d = ((want - yaw[id]) % 360 + 540) % 360 - 180;
            yaw[id] += d * Math.min(1f, 0.25f);
        }
        Scene3D.toWorld(simX, simY, height, tmp);
        // the pet rides on its disc (a little hop while dashing); the disc is the sim's 36 px
        tmp2.set(tmp).add(0, 0.12f * scale + (dashing ? 0.25f : 0), 0);
        Avatars3D.place(pets[id], null, tmp2, yaw[id], PET_SCALE * scale);
        float bs = DISC_D / BASE_DIAMETER * scale;
        bases[id].transform.setToTranslation(tmp.x, tmp.y + 0.06f * scale, tmp.z).scale(bs, scale, bs);
        float hd = DISC_D * (1.35f + 0.25f * glow) * scale;
        ((BlendingAttribute) halos[id].materials.get(0).get(BlendingAttribute.Type)).opacity = 0.18f + 0.3f * glow;
        halos[id].transform.setToTranslation(tmp.x, tmp.y + 0.02f, tmp.z).scale(hd, 1, hd);
        frame.add(halos[id]);
        frame.add(bases[id]);
        frame.add(pets[id]);
        if (dashing && speedPx > 1f) {
            float len = 2.4f;
            float dx = MathUtils.cos(headingRad), dz = -MathUtils.sin(headingRad);
            streaks[id].transform.setToTranslation(tmp.x - dx * (len / 2 + 0.4f), tmp.y + 0.35f, tmp.z - dz * (len / 2 + 0.4f))
                    .rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees).scale(len, 1, 0.55f);
            frame.add(streaks[id]);
        }
    }

    /** F4: where the server last put my disc. */
    void ghost(float simX, float simY) {
        Scene3D.toWorld(simX, simY, 0.05f, tmp);
        ghost.transform.setToTranslation(tmp);
        frame.add(ghost);
    }

    /** F4: a hollow pink ring where the server judged a shove victim to be. */
    void rewindGhost(int slot, float simX, float simY, float fade) {
        ModelInstance m = rewindRings[slot % rewindRings.length];
        ColorAttribute e = (ColorAttribute) m.materials.get(0).get(ColorAttribute.Emissive);
        if (e != null) e.color.set(Palette.DIAGNOSTIC).mul(0.4f + 0.6f * fade);
        float r = ArenaSim.DISC_RADIUS * U;
        Scene3D.toWorld(simX, simY, 0.06f, tmp);
        m.transform.setToTranslation(tmp).scale(r, 1, r);
        frame.add(m);
    }

    /** A white ring burst on the floor (contact flash). */
    void flash(float simX, float simY) {
        int best = 0;
        for (int i = 1; i < flashes.length; i++) if (flashAge[i] > flashAge[best]) best = i;
        flashAge[best] = 0;
        flashX[best] = simX * U;
        flashZ[best] = -simY * U;
    }

    private void drawFlashes() {
        for (int i = 0; i < flashes.length; i++) {
            if (flashAge[i] >= FLASH_SECONDS) continue;
            float k = flashAge[i] / FLASH_SECONDS;
            float r = DISC_D * (0.6f + 1.6f * k);
            ((BlendingAttribute) flashes[i].materials.get(0).get(BlendingAttribute.Type)).opacity = 0.85f * (1 - k);
            flashes[i].transform.setToTranslation(flashX[i], 0.3f, flashZ[i]).scale(r, 1, r);
            frame.add(flashes[i]);
        }
    }

    /**
     * Angled camera over the arena: it drifts a little toward my disc and pulls back when the
     * players spread out, so everyone stays in view.
     */
    void camera(float focusX, float focusY, boolean hasFocus, float spreadPx, float delta) {
        float fx = CX, fz = CZ;
        if (hasFocus) {
            fx += (focusX * U - CX) * CAM_FOLLOW;
            fz += (-focusY * U - CZ) * CAM_FOLLOW;
        }
        float zoom = 1f + MathUtils.clamp((spreadPx - 200f) / 900f, 0f, 0.12f);
        tmp.set(fx, CAM_UP * zoom, fz + CAM_BACK * zoom);
        tmp2.set(fx, 0, fz - 0.6f);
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

    void render(float shakeX, float shakeY) {
        drawFlashes();
        scene.camera.position.set(camPos).add(shakeX * 0.02f, shakeY * 0.02f, 0);
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(camLook);
        scene.camera.update();
        frame.addAll(world);
        scene.render(frame, camLook);
        frame.clear();
    }
}
