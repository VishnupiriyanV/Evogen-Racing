package party.client.games.goldrush;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.graphics.g3d.utils.shapebuilders.BoxShapeBuilder;
import com.badlogic.gdx.math.Intersector;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.math.collision.BoundingBox;
import com.badlogic.gdx.math.collision.Ray;
import com.badlogic.gdx.utils.Array;
import java.util.Random;
import party.client.services.Palette;
import party.client.three.Avatars3D;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.common.game.GameConstants;
import party.common.game.goldrush.GoldRushRules;

/**
 * Gold Rush in 3D: a wooden claim platform in a desert canyon at night, nine dirt mounds, lanterns,
 * a mine entrance, and the players as Cube Pets standing at the back of the claim. This class only
 * draws; GoldRushView owns what the client knows and sets the per-tile look fields every frame.
 * Kenney models (platformer and graveyard kits) are used when present, procedural shapes otherwise.
 */
final class GoldRushScene3D {
    /** World units between tile centres; tile 0 is the far-left mound, tile 8 the near-right one. */
    static final float STEP = 1.6f;
    private static final float TILE = 1.42f, MOUND_D = 1.25f, MOUND_H = 0.5f;
    private static final float DECK_Y = 0f, GROUND_Y = -0.62f, EDGE_Z = -12.5f, MINE_Z = -8.6f;
    private static final float DECK_HALF_X = 3.7f, DECK_BACK = -4.9f, DECK_FRONT = 2.75f;
    private static final float PET_Z = -3.75f, PET_SCALE = 0.82f, PET_GAP = 1.75f;
    private static final float CAM_R = 9.6f, CAM_H = 5.9f, CAM_SWAY_DEG = 5f, CAM_SWAY_RATE = 0.11f;
    private static final float FOG_FAR = 90f, DEFAULT_FAR = 400f, FOV = 46f, DEFAULT_FOV = 50f;
    private static final float ITEM_LIFT = 0.65f;
    static final int NONE = Integer.MIN_VALUE;

    private static final Color WOOD = Color.valueOf("6E4A2C"), WOOD_B = Color.valueOf("5C3D24"), WOOD_DARK = Color.valueOf("3B2615");
    private static final Color DIRT = Color.valueOf("7A5230"), DIRT_DARK = Color.valueOf("5A3A20"), HOLE = Color.valueOf("150C06");
    private static final Color SAND_A = Color.valueOf("4A3322"), SAND_B = Color.valueOf("553B27"), SAND_C = Color.valueOf("3F2B1D");
    private static final Color ROCK_A = Color.valueOf("5A3326"), ROCK_B = Color.valueOf("6B3E2A"), ROCK_C = Color.valueOf("47291E");
    private static final Color MESA = Color.valueOf("2A1A24"), CACTUS = Color.valueOf("2F5A34");
    private static final Color LANTERN = Color.valueOf("FFB25A"), FOG = Color.valueOf("3A2232");
    private static final Color BRONZE = Palette.BRONZE, STONE = Color.valueOf("8C8296"), TNT = Color.valueOf("D8402C");

    private final Scene3D scene;
    private final Models models;
    private final Avatars3D avatars;
    private final Array<ModelInstance> world = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();

    private final ModelInstance[] mounds = new ModelInstance[GoldRushRules.TILES];
    private final ModelInstance[][] clods = new ModelInstance[GoldRushRules.TILES][];
    private final float[][] clodPos = new float[GoldRushRules.TILES][];
    private final ModelInstance[] holes = new ModelInstance[GoldRushRules.TILES];
    private final ModelInstance[] spoil = new ModelInstance[GoldRushRules.TILES];
    private final ModelInstance[] pads = new ModelInstance[GoldRushRules.TILES];
    private final ModelInstance[] items = new ModelInstance[GoldRushRules.TILES];
    private final int[] itemValue = new int[GoldRushRules.TILES];
    private final ModelInstance[] flagPoles = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[][] flags = new ModelInstance[GoldRushRules.TILES][GameConstants.MAX_PLAYERS];
    private ModelInstance lockPad, lockFlag, lockPole;
    private int lockColor = -1;

    private final ModelInstance[] pets = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final ModelInstance[] bases = new ModelInstance[GameConstants.MAX_PLAYERS];
    private final float[] petX = new float[GameConstants.MAX_PLAYERS];

    // ---- per-frame look, set by the view ----
    /** Mound height factor 1 (untouched) .. 0 (dug out). */
    final float[] mound = new float[GoldRushRules.TILES];
    /** 0..1 hover highlight. */
    final float[] hover = new float[GoldRushRules.TILES];
    /** Item rise 0 (in the hole) .. 1 (floating); value NONE = no item. */
    final float[] rise = new float[GoldRushRules.TILES];
    final int[] value = new int[GoldRushRules.TILES];
    final int[] diggers = new int[GoldRushRules.TILES];
    /** My locked tile (-1 none), my seat colour, and the pulse 0..1. */
    int locked = -1, myColor;
    float lockPulse;
    /** Pet hop height (world units) and facing per player id. */
    final float[] hop = new float[GameConstants.MAX_PLAYERS];
    final float[] petYaw = new float[GameConstants.MAX_PLAYERS];

    private final Vector3 camPos = new Vector3(), look = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private final Ray ray = new Ray();
    private final BoundingBox box = new BoundingBox();
    private float shake;

    GoldRushScene3D(Scene3D scene, Models models, Avatars3D avatars) {
        this.scene = scene;
        this.models = models;
        this.avatars = avatars;
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            mound[t] = 1;
            value[t] = NONE;
            itemValue[t] = NONE;
        }
        build();
    }

    static float tileX(int t) { return (t % 3 - 1) * STEP; }
    static float tileZ(int t) { return (t / 3 - 1) * STEP; }

    /** Night mood: dim violet ambient, a cold moon, warm lanterns, and fog towards the far mesas. */
    void applyLighting() {
        scene.disableShadows();
        scene.clearPointLights();
        scene.setMood(new Color(0.30f, 0.26f, 0.38f, 1f), new Color(0.42f, 0.46f, 0.66f, 1f));
        scene.setSunDirection(0.45f, -1f, -0.55f);
        scene.enableShadows(18);
        scene.environment.set(new ColorAttribute(ColorAttribute.Fog, FOG));
        scene.camera.far = FOG_FAR;
        float c = 2.95f;
        scene.addPointLight(LANTERN, -c - 0.4f, 1.0f, DECK_FRONT - 0.25f, 7f);
        scene.addPointLight(LANTERN, c + 0.4f, 1.0f, DECK_FRONT - 0.25f, 7f);
        scene.addPointLight(LANTERN, -c - 0.4f, 1.0f, -2.9f, 6f);
        scene.addPointLight(LANTERN, c + 0.4f, 1.0f, -2.9f, 6f);
        scene.addPointLight(Color.valueOf("FF9A40"), 0, 0.8f, MINE_Z + 1.2f, 8f);
    }

    /** Leaves the shared scene as the next screen expects it. */
    void restore() {
        scene.clearPointLights();
        scene.disableShadows();
        scene.environment.remove(ColorAttribute.Fog);
        scene.camera.far = DEFAULT_FAR;
        scene.camera.fieldOfView = DEFAULT_FOV;
    }

    // =====================================================================================
    // Building
    // =====================================================================================

    private void build() {
        world.add(new ModelInstance(models.custom("gr-ground", this::buildGround)));
        world.add(new ModelInstance(models.custom("gr-deck", this::buildDeck)));
        world.add(new ModelInstance(models.custom("gr-cliffs", this::buildCliffs)));
        buildMine();
        buildProps();
        buildTiles();
    }

    /**
     * The plateau the claim stands on, subdivided because the default shader lights per vertex (the
     * lantern pools need vertices). It ends at a rim behind the mine: beyond it is only sky.
     */
    private void buildGround(ModelBuilder mb) {
        Color[] shades = {SAND_A, SAND_B, SAND_C};
        float cell = 1f, half = 40f;
        int nx = (int) (half * 2 / cell), nz = (int) ((half - EDGE_Z) / cell);
        for (int s = 0; s < shades.length; s++) {
            MeshPartBuilder p = Models.part(mb, "sand" + s, Models.plain(shades[s]));
            for (int i = 0; i < nx; i++) {
                for (int j = 0; j < nz; j++) {
                    if (Math.floorMod(i * 7919 + j * 104729 + i * j, 3) != s) continue;
                    float x0 = -half + i * cell, z0 = EDGE_Z + j * cell;
                    p.rect(x0, GROUND_Y, z0 + cell, x0 + cell, GROUND_Y, z0 + cell, x0 + cell, GROUND_Y, z0, x0, GROUND_Y, z0, 0, 1, 0);
                }
            }
        }
        // the cliff face below the rim, in case the camera ever sees over it
        MeshPartBuilder face = Models.part(mb, "face", Models.plain(ROCK_C));
        BoxShapeBuilder.build(face, 0, GROUND_Y - 20, EDGE_Z - 0.5f, half * 2, 40, 1);
    }

    /** Planks running left-right, two shades, on beams and posts. */
    private void buildDeck(ModelBuilder mb) {
        float plank = 0.38f, gap = 0.03f, thick = 0.12f;
        int count = (int) ((DECK_FRONT - DECK_BACK) / (plank + gap));
        for (int shade = 0; shade < 2; shade++) {
            MeshPartBuilder p = Models.part(mb, "plank" + shade, Models.plain(shade == 0 ? WOOD : WOOD_B));
            for (int k = 0; k < count; k++) {
                if (k % 2 != shade) continue;
                float z0 = DECK_BACK + k * (plank + gap), z1 = z0 + plank;
                float segs = 14, w = DECK_HALF_X * 2 / segs;
                for (int s = 0; s < segs; s++) {
                    float x0 = -DECK_HALF_X + s * w;
                    p.rect(x0, DECK_Y, z1, x0 + w, DECK_Y, z1, x0 + w, DECK_Y, z0, x0, DECK_Y, z0, 0, 1, 0);
                }
                // front face of the plank row edge and its sides
                BoxShapeBuilder.build(p, 0, DECK_Y - thick / 2 - 0.004f, (z0 + z1) / 2, DECK_HALF_X * 2, thick, plank);
            }
        }
        MeshPartBuilder beams = Models.part(mb, "beams", Models.plain(WOOD_DARK));
        float depth = DECK_FRONT - DECK_BACK, midZ = (DECK_FRONT + DECK_BACK) / 2;
        for (float x = -DECK_HALF_X + 0.2f; x <= DECK_HALF_X; x += (DECK_HALF_X * 2 - 0.4f) / 3) {
            BoxShapeBuilder.build(beams, x, DECK_Y - 0.25f, midZ, 0.22f, 0.2f, depth + 0.1f);
        }
        float legH = DECK_Y - GROUND_Y;
        for (float x : new float[] {-DECK_HALF_X + 0.2f, DECK_HALF_X - 0.2f}) {
            for (float z : new float[] {DECK_BACK + 0.2f, midZ, DECK_FRONT - 0.2f}) {
                BoxShapeBuilder.build(beams, x, GROUND_Y + legH / 2, z, 0.3f, legH, 0.3f);
            }
        }
        // a raised rim around the claim so the board reads as one object
        MeshPartBuilder rim = Models.part(mb, "rim", Models.plain(WOOD_DARK));
        float r = 1.5f * STEP + 0.12f;
        BoxShapeBuilder.build(rim, 0, 0.05f, -r, 2 * r + 0.24f, 0.1f, 0.12f);
        BoxShapeBuilder.build(rim, 0, 0.05f, r, 2 * r + 0.24f, 0.1f, 0.12f);
        BoxShapeBuilder.build(rim, -r, 0.05f, 0, 0.12f, 0.1f, 2 * r);
        BoxShapeBuilder.build(rim, r, 0.05f, 0, 0.12f, 0.1f, 2 * r);
    }

    /**
     * Eroded sandstone: boulders along the plateau rim, outcrops at the sides, the rock the mine is
     * cut into, and far mesas rising out of the dark valley below the rim.
     */
    private void buildCliffs(ModelBuilder mb) {
        Random r = new Random(1849); // fixed layout
        Color[] shades = {ROCK_A, ROCK_B, ROCK_C};
        float[][] blocks = new float[120][];
        int n = 0;
        for (float x = -30; x <= 30; x += 1.4f + r.nextFloat() * 1.6f) {
            if (Math.abs(x) < 3.4f) continue; // the mine rock sits there
            float h = 0.4f + r.nextFloat() * 0.9f + (Math.abs(x) > 8 ? r.nextFloat() * 1.6f : 0);
            blocks[n++] = new float[] {x, h, EDGE_Z + 0.6f + r.nextFloat() * 0.6f, 1.2f + r.nextFloat() * 1.4f, 1f + r.nextFloat()};
        }
        // the rock the mine is cut into
        blocks[n++] = new float[] {0, 3.0f, MINE_Z - 1.4f, 6.4f, 2.6f};
        blocks[n++] = new float[] {-2.6f, 2.2f, MINE_Z - 0.9f, 2.0f, 1.8f};
        blocks[n++] = new float[] {2.7f, 1.8f, MINE_Z - 0.9f, 2.0f, 1.8f};
        // side outcrops
        for (int side = -1; side <= 1; side += 2) {
            for (float z = EDGE_Z + 1; z <= 3; z += 2.2f + r.nextFloat() * 1.5f) {
                float h = 1.2f + r.nextFloat() * 2.6f;
                blocks[n++] = new float[] {side * (8.5f + r.nextFloat() * 3), h, z, 2.2f + r.nextFloat() * 2, 2f + r.nextFloat() * 1.4f};
            }
        }
        for (int s = 0; s < shades.length; s++) {
            MeshPartBuilder p = Models.part(mb, "rock" + s, Models.plain(shades[s]));
            for (int i = 0; i < n; i++) {
                if (i % shades.length != s) continue;
                float[] b = blocks[i];
                float h = b[1];
                // two tiers: a wide base and a narrower cap, like eroded sandstone
                BoxShapeBuilder.build(p, b[0], GROUND_Y + h * 0.35f, b[2], b[3], h * 0.7f, b[4]);
                BoxShapeBuilder.build(p, b[0] + 0.15f, GROUND_Y + h * 0.85f, b[2] - 0.1f, b[3] * 0.75f, h * 0.3f, b[4] * 0.8f);
            }
        }
        // mesas far out in the valley; their feet are hidden below the rim
        MeshPartBuilder far = Models.part(mb, "mesa", Models.plain(MESA));
        float[][] mesas = {{-38, -9, -52, 22}, {-14, -13, -58, 16}, {9, -8, -64, 26}, {30, -12, -50, 18}, {48, -7, -46, 14}, {-56, -10, -40, 16}};
        for (float[] m : mesas) {
            float top = m[1], bottom = -70;
            BoxShapeBuilder.build(far, m[0], (top + bottom) / 2 - 1.2f, m[2], m[3], top - bottom - 2.4f, 10);
            BoxShapeBuilder.build(far, m[0] + 0.5f, top - 1.2f, m[2], m[3] * 0.72f, 2.4f, 8);
        }
    }

    /** A timber-framed mine portal in a rock behind the players, glowing inside, with rails. */
    private void buildMine() {
        float z = MINE_Z;
        Model mine = models.custom("gr-mine", mb -> {
            MeshPartBuilder dark = Models.part(mb, "shaft", Models.plain(Color.valueOf("0A0604")));
            BoxShapeBuilder.build(dark, 0, GROUND_Y + 1.1f, z - 0.05f, 2.4f, 2.2f, 0.2f);
            MeshPartBuilder glow = Models.part(mb, "glow", Models.translucent(Color.valueOf("FF8A30"), 0.25f));
            BoxShapeBuilder.build(glow, 0, GROUND_Y + 0.7f, z + 0.08f, 1.8f, 1.4f, 0.04f);
            MeshPartBuilder wood = Models.part(mb, "frame", Models.plain(WOOD_B));
            BoxShapeBuilder.build(wood, -1.3f, GROUND_Y + 1.25f, z + 0.2f, 0.3f, 2.5f, 0.3f);
            BoxShapeBuilder.build(wood, 1.3f, GROUND_Y + 1.25f, z + 0.2f, 0.3f, 2.5f, 0.3f);
            BoxShapeBuilder.build(wood, 0, GROUND_Y + 2.6f, z + 0.2f, 3.2f, 0.34f, 0.4f);
            MeshPartBuilder rails = Models.part(mb, "rails", Models.plain(Color.valueOf("3A3540")));
            float len = DECK_BACK - z;
            BoxShapeBuilder.build(rails, -0.45f, GROUND_Y + 0.05f, z + len / 2, 0.08f, 0.1f, len);
            BoxShapeBuilder.build(rails, 0.45f, GROUND_Y + 0.05f, z + len / 2, 0.08f, 0.1f, len);
            MeshPartBuilder ties = Models.part(mb, "ties", Models.plain(WOOD_DARK));
            for (float tz = z + 0.3f; tz <= DECK_BACK; tz += 0.55f) BoxShapeBuilder.build(ties, 0, GROUND_Y + 0.02f, tz, 1.3f, 0.04f, 0.2f);
        });
        world.add(new ModelInstance(mine));
    }

    private void buildProps() {
        // lanterns on the four deck corners, each with a warm halo
        Model lantern = models.file("models/goldrush/yard/lantern-candle.obj");
        Model halo = models.sphere("gr-halo", 0.55f, 12, Models.translucent(LANTERN, 0.28f));
        Model flame = models.sphere("gr-flame", 0.16f, 8, Models.glow(LANTERN));
        Model postM = models.box("gr-post", 0.18f, 0.9f, 0.18f, Models.plain(WOOD_DARK));
        float[][] corners = {{-3.35f, DECK_FRONT - 0.25f}, {3.35f, DECK_FRONT - 0.25f}, {-3.35f, -2.9f}, {3.35f, -2.9f}};
        for (float[] c : corners) {
            ModelInstance post = new ModelInstance(postM);
            post.transform.setToTranslation(c[0], DECK_Y + 0.45f, c[1]);
            world.add(post);
            float top = DECK_Y + 0.9f;
            if (lantern != null) {
                ModelInstance l = new ModelInstance(lantern);
                l.transform.setToTranslation(c[0], top, c[1]).scale(1.3f, 1.3f, 1.3f);
                world.add(l);
            }
            ModelInstance f = new ModelInstance(flame);
            f.transform.setToTranslation(c[0], top + 0.22f, c[1]);
            world.add(f);
            ModelInstance h = new ModelInstance(halo);
            h.transform.setToTranslation(c[0], top + 0.22f, c[1]);
            world.add(h);
        }
        // mining clutter around the claim
        place("models/goldrush/barrel.obj", -4.6f, GROUND_Y, 0.6f, 20, 2.0f);
        place("models/goldrush/barrel.obj", -5.3f, GROUND_Y, 1.4f, 70, 1.8f);
        place("models/goldrush/crate.obj", 4.7f, GROUND_Y, 0.2f, 15, 1.9f);
        place("models/goldrush/crate.obj", 5.0f, GROUND_Y + 0.95f, 0.25f, 40, 1.4f);
        place("models/goldrush/crate.obj", -2.5f, GROUND_Y, -7.0f, 10, 1.8f);
        place("models/goldrush/barrel.obj", 2.3f, GROUND_Y, -7.4f, 0, 1.8f);
        place("models/goldrush/yard/shovel-dirt.obj", 4.9f, GROUND_Y, 2.4f, -30, 2.0f);
        place("models/goldrush/yard/shovel.obj", -3.2f, DECK_Y, -4.4f, 80, 1.6f);
        place("models/goldrush/yard/debris-wood.obj", -5.0f, GROUND_Y, -2.4f, 25, 2.2f);
        place("models/goldrush/yard/rocks-tall.obj", -7.6f, GROUND_Y, -4.2f, 30, 3.2f);
        place("models/goldrush/yard/rocks-tall.obj", 7.8f, GROUND_Y, -5.0f, 200, 3.6f);
        place("models/goldrush/yard/rocks.obj", 6.8f, GROUND_Y, 3.0f, 120, 2.4f);
        place("models/goldrush/yard/rocks.obj", -7.2f, GROUND_Y, 2.8f, 300, 2.2f);
        place("models/goldrush/rocks.obj", 4.0f, GROUND_Y, -6.5f, 60, 2.0f);
        place("models/goldrush/fence-rope.obj", -1.6f, GROUND_Y, 4.1f, 0, 2.6f);
        place("models/goldrush/fence-rope.obj", 1.6f, GROUND_Y, 4.1f, 0, 2.6f);
        // saguaro cacti (procedural: no desert kit)
        Model cactus = models.custom("gr-cactus", mb -> {
            MeshPartBuilder p = Models.part(mb, "cactus", Models.plain(CACTUS));
            BoxShapeBuilder.build(p, 0, 1.3f, 0, 0.42f, 2.6f, 0.42f);
            BoxShapeBuilder.build(p, -0.45f, 1.1f, 0, 0.5f, 0.3f, 0.3f);
            BoxShapeBuilder.build(p, -0.6f, 1.6f, 0, 0.3f, 1.0f, 0.3f);
            BoxShapeBuilder.build(p, 0.45f, 1.5f, 0, 0.5f, 0.3f, 0.3f);
            BoxShapeBuilder.build(p, 0.6f, 1.9f, 0, 0.3f, 0.8f, 0.3f);
        });
        float[][] cacti = {{-9.0f, -1.0f, 20}, {9.4f, 0.4f, -15}, {-6.0f, -8.4f, 50}, {7.0f, -8.8f, 0}, {-12f, -6f, 10}, {13f, -3f, 80}};
        for (float[] c : cacti) {
            ModelInstance m = new ModelInstance(cactus);
            m.transform.setToTranslation(c[0], GROUND_Y, c[1]).rotate(Vector3.Y, c[2]);
            world.add(m);
        }
    }

    private void place(String path, float x, float y, float z, float yaw, float scale) {
        Model m = models.file(path);
        if (m == null) return; // pure decoration: nothing stands in for it
        ModelInstance i = new ModelInstance(m);
        i.transform.setToTranslation(x, y, z).rotate(Vector3.Y, yaw).scale(scale, scale, scale);
        world.add(i);
    }

    private void buildTiles() {
        Model frameM = models.box("gr-tile", TILE, 0.06f, TILE, Models.plain(Color.valueOf("4A311C")));
        Model holeM = models.cylinder("gr-hole", 1.0f, 0.03f, 1.0f, 24, Models.plain(HOLE));
        Model spoilM = models.sphere("gr-spoil", 0.55f, 12, Models.plain(DIRT_DARK));
        Model clodM = models.sphere("gr-clod", 0.22f, 8, Models.plain(DIRT_DARK));
        Model padM = models.cylinder("gr-pad", 1.0f, 0.02f, 1.0f, 32, Models.translucent(Palette.GOLD, 0.3f));
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            float x = tileX(t), z = tileZ(t);
            ModelInstance f = new ModelInstance(frameM);
            f.transform.setToTranslation(x, DECK_Y + 0.03f, z);
            world.add(f);
            mounds[t] = new ModelInstance(models.sphere("gr-mound", MOUND_D, 20, Models.plain(DIRT)));
            holes[t] = new ModelInstance(holeM);
            spoil[t] = new ModelInstance(spoilM);
            pads[t] = new ModelInstance(padM);
            Random r = new Random(t * 31L + 7); // fixed per tile so the dirt never jumps around
            int n = 4 + r.nextInt(3);
            clods[t] = new ModelInstance[n];
            clodPos[t] = new float[n * 3];
            for (int i = 0; i < n; i++) {
                clods[t][i] = new ModelInstance(clodM);
                float a = r.nextFloat() * MathUtils.PI2, d = 0.2f + r.nextFloat() * 0.35f;
                clodPos[t][i * 3] = MathUtils.cos(a) * d;
                clodPos[t][i * 3 + 1] = MathUtils.sin(a) * d;
                clodPos[t][i * 3 + 2] = 0.6f + r.nextFloat() * 0.6f;
            }
        }
    }

    // =====================================================================================
    // Players
    // =====================================================================================

    /** Seats in order along the back of the claim, facing the camera. */
    void setPlayer(int seat, int seatCount, int playerId, int avatarIdx, int colorIdx) {
        pets[playerId] = avatars.pet(avatarIdx, colorIdx);
        bases[playerId] = avatars.base(colorIdx);
        petX[playerId] = (seat - (seatCount - 1) / 2f) * PET_GAP;
        if (flagPoles[playerId] == null) {
            flagPoles[playerId] = new ModelInstance(models.box("gr-flag-" + colorIdx, 0.26f, 0.16f, 0.02f, Models.glow(Palette.player(colorIdx))));
        }
    }

    /** World position just above a player's head, for name tags. */
    Vector3 petHead(int playerId, Vector3 out) {
        return out.set(petX[playerId], DECK_Y + Avatars3D.HEIGHT * PET_SCALE + 0.45f + hop[playerId], PET_Z);
    }

    float petX(int playerId) { return petX[playerId]; }
    static float petZ() { return PET_Z; }

    // =====================================================================================
    // Items
    // =====================================================================================

    private ModelInstance itemFor(int t, int v) {
        if (items[t] != null && itemValue[t] == v) return items[t];
        itemValue[t] = v;
        items[t] = newItem(v);
        return items[t];
    }

    private ModelInstance newItem(int v) {
        String path = switch (v) {
            case 5 -> "models/goldrush/jewel.obj";
            case 3 -> "models/goldrush/coin-gold.obj";
            case 1 -> "models/goldrush/coin-bronze.obj";
            case 0 -> "models/goldrush/rocks.obj";
            default -> "models/goldrush/bomb.obj";
        };
        Model m = models.file(path);
        if (m != null) {
            ModelInstance i = new ModelInstance(m);
            if (v == 5) {
                // the kit's jewel is blue: the Mother Lode is a glowing gold gem
                for (Material mat : i.materials) {
                    mat.remove(TextureAttribute.Diffuse);
                    mat.set(ColorAttribute.createDiffuse(Palette.GOLD), ColorAttribute.createEmissive(0.55f, 0.38f, 0.05f, 1f));
                }
            }
            if (v == 3) {
                for (Material mat : i.materials) mat.set(ColorAttribute.createEmissive(0.25f, 0.18f, 0.02f, 1f));
            }
            return i;
        }
        return new ModelInstance(switch (v) {
            case 5 -> models.sphere("gr-item-5", 0.8f, 4, Models.glow(Palette.GOLD));
            case 3 -> models.cylinder("gr-item-3", 0.8f, 0.18f, 0.8f, 16, Models.plain(Palette.GOLD));
            case 1 -> models.cylinder("gr-item-1", 0.6f, 0.14f, 0.6f, 12, Models.plain(BRONZE));
            case 0 -> models.sphere("gr-item-0", 0.6f, 6, Models.plain(STONE));
            default -> models.box("gr-item-tnt", 0.55f, 0.6f, 0.55f, Models.plain(TNT));
        });
    }

    private static float itemScale(int v) {
        return switch (v) {
            case 5 -> 1.9f;
            case 3 -> 1.6f;
            case 1 -> 1.35f;
            case 0 -> 1.25f;
            default -> 1.2f;
        };
    }

    /** Height above the deck where a floating item's middle is, for labels and particles. */
    static float itemCentreY(float rise) {
        return DECK_Y - 0.3f + rise * ITEM_LIFT + 0.3f;
    }

    // =====================================================================================
    // Picking and projection
    // =====================================================================================

    /** The undug-or-not tile under a 960x540 virtual screen point, or -1. */
    int pick(float vx, float vy) {
        ray.set(scene.pickRay(vx, vy));
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            float x = tileX(t), z = tileZ(t), h = TILE / 2;
            box.set(tmp.set(x - h, DECK_Y - 0.05f, z - h), tmp2.set(x + h, DECK_Y + MOUND_H, z + h));
            if (Intersector.intersectRayBounds(ray, box, tmp)) {
                float d = tmp.dst2(ray.origin);
                if (d < bestD) {
                    bestD = d;
                    best = t;
                }
            }
        }
        return best;
    }

    boolean toScreen(float x, float y, float z, Vector2 out) {
        return scene.toScreen(tmp.set(x, y, z), out);
    }

    void shake(float amount) {
        shake = Math.max(shake, amount);
    }

    // =====================================================================================
    // Rendering
    // =====================================================================================

    void render(float time, float delta) {
        shake = Math.max(0, shake - delta * 1.6f);
        float a = MathUtils.sin(time * CAM_SWAY_RATE * MathUtils.PI2) * CAM_SWAY_DEG * MathUtils.degreesToRadians;
        float bob = MathUtils.sin(time * 0.37f) * 0.12f;
        look.set(0, 0.7f, -1.9f);
        camPos.set(MathUtils.sin(a) * CAM_R, CAM_H + bob, look.z + MathUtils.cos(a) * CAM_R);
        if (shake > 0) {
            float s = shake * shake * 0.35f;
            camPos.add(MathUtils.random(-s, s), MathUtils.random(-s, s), MathUtils.random(-s, s));
        }
        scene.camera.fieldOfView = FOV; // the menus leave their own FOV behind
        scene.camera.position.set(camPos);
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(look);
        scene.camera.update();

        frame.addAll(world);
        for (int t = 0; t < GoldRushRules.TILES; t++) addTile(t, time);
        addLock(time);
        addPets(time);
        scene.render(frame, tmp.set(0, 0, -1.5f));
        frame.clear();
    }

    private void addTile(int t, float time) {
        float x = tileX(t), z = tileZ(t);
        float m = mound[t], hv = hover[t];
        if (m < 1) {
            float open = 1 - m;
            holes[t].transform.setToTranslation(x, DECK_Y + 0.065f, z).scale(0.95f * open + 0.05f, 1, 0.95f * open + 0.05f);
            frame.add(holes[t]);
            // the dug-out dirt piles up on the tile's back-right corner
            spoil[t].transform.setToTranslation(x + 0.5f, DECK_Y + 0.06f, z - 0.48f).scale(open, 0.45f * open, open);
            frame.add(spoil[t]);
        }
        if (m > 0.02f) {
            float s = 1 + 0.06f * hv;
            mounds[t].transform.setToTranslation(x, DECK_Y + 0.06f, z).scale(s, (MOUND_H * 2 / MOUND_D) * m * s * (1 + 0.08f * hv), s);
            ColorAttribute c = (ColorAttribute) mounds[t].materials.get(0).get(ColorAttribute.Diffuse);
            c.color.set(DIRT).lerp(Color.WHITE, 0.18f * hv);
            frame.add(mounds[t]);
            for (int i = 0; i < clods[t].length; i++) {
                float[] p = clodPos[t];
                float y = DECK_Y + 0.06f + MOUND_H * m * (1 - (p[i * 3] * p[i * 3] + p[i * 3 + 1] * p[i * 3 + 1]) * 1.8f) * 0.85f;
                float cs = p[i * 3 + 2] * m;
                clods[t][i].transform.setToTranslation(x + p[i * 3], y, z + p[i * 3 + 1]).scale(cs, cs * 0.7f, cs);
                frame.add(clods[t][i]);
            }
        }
        if (hv > 0.01f) {
            ((BlendingAttribute) pads[t].materials.get(0).get(BlendingAttribute.Type)).opacity = 0.35f * hv;
            pads[t].transform.setToTranslation(x, DECK_Y + 0.07f, z).scale(TILE * 1.02f, 1, TILE * 1.02f);
            frame.add(pads[t]);
        }
        int v = value[t];
        if (v != NONE) {
            ModelInstance item = itemFor(t, v);
            float r = rise[t];
            float bob = r >= 1 ? MathUtils.sin(time * 2.6f + t) * 0.07f : 0;
            float s = itemScale(v) * (0.4f + 0.6f * Math.min(1, r * 1.5f));
            float base = DECK_Y - 0.3f + r * ITEM_LIFT + bob;
            item.transform.setToTranslation(x, base, z).rotate(Vector3.Y, time * 70 + t * 40).scale(s, s, s);
            frame.add(item);
        }
        int n = 0;
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            if ((diggers[t] & (1 << id)) == 0 || flagPoles[id] == null) continue;
            // a little pennant in the digger's colour on the front rim of the hole
            ModelInstance f = flags[t][id];
            if (f == null) {
                f = flags[t][id] = new ModelInstance(flagPoles[id].model);
            }
            float fx = x - 0.5f + n * 0.33f, fz = z + 0.62f;
            f.transform.setToTranslation(fx + 0.13f, DECK_Y + 0.42f + MathUtils.sin(time * 4 + id + t) * 0.015f, fz);
            frame.add(f);
            ModelInstance pole = poleInstance(t, id);
            pole.transform.setToTranslation(fx, DECK_Y + 0.27f, fz);
            frame.add(pole);
            n++;
        }
    }

    private final ModelInstance[][] poles = new ModelInstance[GoldRushRules.TILES][GameConstants.MAX_PLAYERS];

    private ModelInstance poleInstance(int t, int id) {
        if (poles[t][id] == null) poles[t][id] = new ModelInstance(models.box("gr-flagpole", 0.03f, 0.5f, 0.03f, Models.plain(WOOD_DARK)));
        return poles[t][id];
    }

    private void addLock(float time) {
        if (locked < 0) return;
        if (lockColor != myColor) {
            Color c = Palette.player(myColor);
            lockPad = new ModelInstance(models.cylinder("gr-lock-pad-" + myColor, 1, 0.02f, 1, 32, Models.translucent(c, 0.5f)));
            lockFlag = new ModelInstance(models.box("gr-lock-flag-" + myColor, 0.5f, 0.32f, 0.03f, Models.glow(c)));
            lockPole = new ModelInstance(models.box("gr-lock-pole", 0.05f, 1.3f, 0.05f, Models.plain(Color.valueOf("D8D0C0"))));
            lockColor = myColor;
        }
        float x = tileX(locked), z = tileZ(locked);
        ((BlendingAttribute) lockPad.materials.get(0).get(BlendingAttribute.Type)).opacity = 0.35f + 0.3f * lockPulse;
        lockPad.transform.setToTranslation(x, DECK_Y + 0.075f, z).scale(TILE * 1.08f, 1, TILE * 1.08f);
        frame.add(lockPad);
        float top = DECK_Y + MOUND_H * mound[locked] + 0.05f;
        lockPole.transform.setToTranslation(x, top + 0.45f, z);
        frame.add(lockPole);
        lockFlag.transform.setToTranslation(x + 0.27f, top + 0.92f, z).rotate(Vector3.Y, MathUtils.sin(time * 5) * 12);
        frame.add(lockFlag);
    }

    private void addPets(float time) {
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            if (pets[id] == null) continue;
            float idle = MathUtils.sin(time * 2.2f + id * 1.7f) * 0.03f;
            tmp.set(petX[id], DECK_Y + hop[id] + Math.max(0, idle), PET_Z);
            Avatars3D.place(pets[id], bases[id], tmp, petYaw[id], PET_SCALE);
            // the base ring stays on the deck while the pet jumps
            bases[id].transform.setToTranslation(petX[id], DECK_Y + 0.06f * PET_SCALE, PET_Z).scale(PET_SCALE, PET_SCALE, PET_SCALE);
            frame.add(bases[id]);
            frame.add(pets[id]);
        }
    }
}
