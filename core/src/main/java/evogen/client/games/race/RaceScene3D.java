package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import java.util.Random;
import evogen.client.services.Palette;
import evogen.client.three.Models;
import evogen.client.three.Scene3D;
import evogen.common.game.race.Paddock;
import evogen.common.game.race.Track;

public final class RaceScene3D implements Disposable {
    private static final float U = Scene3D.UNIT;
    /** Sector posts: plain lit posts like a circuit's marshal boards, not glowing game pickups. */
    private static final Color CHECKPOINT = Palette.SILVER;
    /** The next-sector marker on the road: a faint white disc, so it guides without looking like a power-up. */
    private static final float CP_RING_MIN = 0.06f, CP_RING_PULSE = 0.08f;
    private static final String CAR = "models/race/raceCarWhite.obj";
    private static final float CAR_SCALE = 1.05f;
    private static final float CHASE_BACK = 6.5f, CHASE_UP = 3.2f, LOOK_AHEAD = 4f, CAM_RATE = 6f;
    /** A chase camera stays at least this far above the ground under it (a crest behind the car). */
    private static final float CAM_CLEARANCE = 0.8f;
    private static final float CHASE_FOV = 50f;
    /** The close chase camera: just behind and above the car, a little wider so the car does not fill the frame. */
    private static final float CLOSE_BACK = 3.4f, CLOSE_UP = 1.45f, CLOSE_LOOK_AHEAD = 6f, CLOSE_RATE = 10f, CLOSE_FOV = 60f;
    /**
     * The cockpit camera: just ahead of the halo, above the nose (tools/make_car.py renders it as "aheadhalo"), looking
     * down the nose at the front tyres and the road. From behind the halo (the first onboard view) its bar filled the
     * top of the picture. Kept: smoothed yaw, lower shake, the eye rides the car's pitch and roll on hills.
     */
    private static final float EYE_FORWARD = 0.150f * 1.05f, EYE_UP = 0.172f * 1.05f, COCKPIT_LOOK = 7f, COCKPIT_LOOK_Y = 0.10f * 1.05f;
    private static final float COCKPIT_FOV = 72f, COCKPIT_NEAR = 0.03f, DEFAULT_NEAR = 0.3f, COCKPIT_SHAKE = 0.8f;
    /**
     * The onboard view follows the car's heading through a short low-pass (1/s): fixed rigidly, every small heading
     * change (a noisy stick, a steering step, an eased correction) rotated the whole picture and it shook.
     */
    private static final float COCKPIT_YAW_RATE = 16f;
    private static final int TREES = 60, TREES_MAX = 220;
    /** World area (units^2) TREES was set for: a pre-real-scale circuit, about 115 x 186 units. */
    private static final float TREES_AREA = 115f * 186f;
    private static final float LAMP_OFF = 2.4f, LAMP_EVERY = 14f;
    /** Floodlight towers: one per this many world units of lap, at least nine. */
    private static final float TOWER_EVERY = 12f;
    private static final int TOWERS_MIN = 9;
    private static final float TOWER_H = 8f, TOWER_PAST_WALL = 2.6f, POOL_R = 7f;
    private static final float TV_SPACING = 14f, TV_PAST_WALL = 3.2f, TV_H = 4f, TV_SWITCH = 1.3f;
    private static final float TV_LOOK_RATE = 9f, TV_FOV_MIN = 9f, TV_FOV_MAX = 36f, TV_FRAME = 4.2f;
    private static final float GRID_UP = 14f, GRID_DROP = 4f, GRID_BACK = 7f, GRID_FOV = 42f, GRID_LOOK = 0.5f;
    private static final float BRAKE_Y = 0.16f, BRAKE_Z = 0.67f, WING_LIGHT_Y = 0.32f, WING_Z = 0.69f;
    private static final Color BRAKE_ON = new Color(1f, 0.08f, 0.06f, 1f), BRAKE_OFF = Color.valueOf("3A0B0B");

    public enum Shot { CHASE, CLOSE, COCKPIT, TV, GRID }

    private final Track track;
    private final Scene3D scene;
    private final Models models;
    private final CircuitGeometry geo;
    private final RaceTextures textures;
    private final Array<Model> owned = new Array<>();
    private final Array<ModelInstance> world = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    /** Only the cars cast shadows: the static circuit casting hard shadows onto itself read as seams on the road. */
    private final Array<ModelInstance> casters = new Array<>();
    private static final int MAX = evogen.common.game.GameConstants.MAX_PLAYERS;
    private final ModelInstance[] cars = new ModelInstance[MAX];
    private final ModelInstance[] brakeLight = new ModelInstance[MAX], wingLight = new ModelInstance[MAX];
    /**
     * Built-in brake lights: a car model with a material named {@link #BRAKE_LENS} (evo26: rain light and rear-wing
     * endplate LEDs) has it lit while braking instead of the add-on light bar. LENS_Y/Z is the rain light in model units.
     */
    static final String BRAKE_LENS = "brakelight";
    private static final float LENS_Y = 0.075f, LENS_Z = 0.653f, LENS_GLOW_BACK = 0.04f, LENS_GLOW = 0.55f;
    private final com.badlogic.gdx.graphics.g3d.Material[] lens = new com.badlogic.gdx.graphics.g3d.Material[MAX];
    private final ColorAttribute[] lensGlow = new ColorAttribute[MAX];
    private final ModelInstance[] brakeOff = new ModelInstance[MAX], wingOff = new ModelInstance[MAX];
    private final ModelInstance[] halo = new ModelInstance[MAX];
    private ModelInstance ghost;
    private ModelInstance checkpointRing;
    private float[] tvCams = new float[0];
    private int tvCount, tvCurrent = -1;
    private final Vector3 camPos = new Vector3(), camLook = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private boolean camPlaced;
    /** Chase camera yaw (radians), eased toward the car's heading; live only while {@link #follow} runs every frame. */
    private float camYaw;
    private boolean yawLive;
    /** 0..1 while the chase camera blends from where another shot left it onto the car; 1 = locked on. */
    private float lockIn = 1f;
    /** The yaw eases this much faster than the old position glide did, so corners feel as before. */
    private static final float YAW_RATE_FACTOR = 1.2f;
    /** Seconds the chase camera takes to lock on after another shot (the paddock lane, a TV camera). */
    private static final float LOCK_IN_SECONDS = 0.6f;
    private Shot shot = Shot.CHASE;
    private float fov = CHASE_FOV;
    private final RaceFx fx;
    /** Ground height (hills): the track surfaces are displaced by it once, everything placed on it reads it. */
    private final Terrain terrain;
    /** The drawn surface the cars stand on, and each car's last nearest centreline segment (-1: none yet). */
    private RoadSurface surface;
    private final int[] segHint = new int[MAX];
    {
        java.util.Arrays.fill(segHint, -1);
    }
    /** The tyres' contact points on the evo26 model (tools/make_car.py FRONT_Y / REAR_Y / FRONT_X / REAR_X), scaled. */
    private static final float AXLE_FRONT = 0.45f * CAR_SCALE, AXLE_REAR = -0.40f * CAR_SCALE;
    private static final float TRACK_FRONT = 0.200f * CAR_SCALE, TRACK_REAR = 0.192f * CAR_SCALE;
    private final Lighting lighting;
    private final ColorAttribute fog;
    private boolean wideView;
    private float[] towerHeads = new float[0];
    private float camSpeed, fovBoost, shakePhase, shakeX, shakeY;
    private final float[] driveSpeed = new float[MAX], driveSlide = new float[MAX];
    private final boolean[] driven = new boolean[MAX];
    private final boolean[] damagedCar = new boolean[MAX];

    public RaceScene3D(Track track, Scene3D scene, Models models, Lighting lighting) {
        this.track = track;
        this.lighting = lighting;
        this.fog = ColorAttribute.createFog(lighting.skyHorizon());
        this.scene = scene;
        this.models = models;
        this.geo = new CircuitGeometry(track);
        this.terrain = new Terrain(track, geo);
        this.textures = new RaceTextures(models.assets(), lighting);
        this.fx = new RaceFx(models.assets(), MAX);
        build();
    }

    private void build() {
        float hw = geo.hw;
        TrackDressing dressing = new TrackDressing(geo, textures, lighting.crowdGlow());
        surface = new RoadSurface(geo, terrain, dressing.kerb);
        if (!terrain.flat) dressing.fineGround();
        Model terraceModel = models.file(evogen.client.services.AssetPaths.MODEL_TERRACE);
        if (terraceModel != null) dressing.useStandModels();
        float[] towers = placeTowers(dressing);
        placeTvCameras(dressing, towers);
        // the floodlights' pools of light are additive and would wash out a daylit road
        Model surfaces = dressing.build(track.worldW * U, track.worldH * U, lighting.floodlights() ? pools(towers) : new float[0]);
        owned.add(surfaces);
        if (!terrain.flat) displace(surfaces);
        int flatFrom = world.size;
        world.add(new ModelInstance(surfaces));
        if (terraceModel != null) buildTerraces(terraceModel, dressing);
        buildTowers(towers);
        buildFinish(hw);
        buildCheckpoints(hw);
        buildScenery(hw, towers, dressing);
        buildEnvironment(dressing, towers);
        buildTyreWalls(dressing);
        if (track.hasPaddock()) buildPaddock();
        if (!terrain.flat) {
            // every prop stands on the ground under its origin (the surfaces model is displaced vertex by vertex)
            for (int i = flatFrom + 1; i < world.size; i++) if (!grounded.contains(world.get(i))) lift(world.get(i));
            for (int k = 0; k + 2 < towerHeads.length; k += 3) towerHeads[k + 1] += terrain.at(towerHeads[k], towerHeads[k + 2]);
            for (int k = 0; k < tvCount; k++) tvCams[k * 3 + 1] += terrain.at(tvCams[k * 3], tvCams[k * 3 + 2]);
        }
        buildSky();
        checkpointRing = new ModelInstance(models.cylinder("race-cp-ring", 1, 0.05f, 1, 32,
                Models.translucent(Palette.TEXT, CP_RING_MIN)));
        buildCarLights();
    }

    private final Vector3 liftAt = new Vector3();
    /** Props already placed on the ground when built (the leaning paddock strips): the lift pass skips them. */
    private final java.util.Set<ModelInstance> grounded = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /**
     * The crowd banks: a terrace module (3D seats, fans, hoardings) at each of the dressing's slots, facing the track.
     * On a hill a module stands at the lower of the ground heights at its front and back; its walls reach below its
     * floor, so it never floats, and on the high side it is set into the bank like a real hillside stand.
     */
    private void buildTerraces(Model terraceModel, TrackDressing dressing) {
        float s = TrackDressing.TERRACE_SCALE;
        for (int k = 0; k + 2 < dressing.standSlots.size; k += 3) {
            float x = dressing.standSlots.get(k), z = dressing.standSlots.get(k + 1), yaw = dressing.standSlots.get(k + 2);
            float bx = x + MathUtils.sinDeg(yaw) * s, bz = z + MathUtils.cosDeg(yaw) * s;
            float y = Math.min(terrain.at(x, z), terrain.at(bx, bz));
            ModelInstance m = new ModelInstance(terraceModel);
            m.transform.setToTranslation(x, y, z).rotate(Vector3.Y, yaw).scale(s, s, s).translate(0.5f, 0, 0);
            world.add(m);
            grounded.add(m);
        }
    }

    private void lift(ModelInstance m) {
        m.transform.getTranslation(liftAt);
        m.transform.trn(0, terrain.at(liftAt.x, liftAt.z), 0);
    }

    /**
     * Raises every vertex of the track surfaces (road, kerbs, walls, grass, gravel, crowd, pools) onto the ground and
     * tilts the up-facing normals with the slope, so hills are shaded. Vertical faces keep their normals.
     */
    private void displace(Model m) {
        for (com.badlogic.gdx.graphics.Mesh mesh : m.meshes) {
            com.badlogic.gdx.graphics.VertexAttributes attrs = mesh.getVertexAttributes();
            int stride = attrs.vertexSize / 4;
            com.badlogic.gdx.graphics.VertexAttribute pos = attrs.findByUsage(com.badlogic.gdx.graphics.VertexAttributes.Usage.Position);
            com.badlogic.gdx.graphics.VertexAttribute nor = attrs.findByUsage(com.badlogic.gdx.graphics.VertexAttributes.Usage.Normal);
            if (pos == null) continue;
            int po = pos.offset / 4, no = nor == null ? -1 : nor.offset / 4;
            float[] v = new float[mesh.getNumVertices() * stride];
            mesh.getVertices(v);
            for (int k = 0; k < v.length; k += stride) {
                float x = v[k + po], y = v[k + po + 1], z = v[k + po + 2];
                // y == 0: the grass and the foot of walls and stands; they dip under the road's edge (Terrain.verge)
                v[k + po + 1] += terrain.at(x, z) - (y == 0f ? terrain.verge(x, z) : 0f);
                if (no >= 0 && v[k + no + 1] > 0.9f) {
                    float gx = terrain.grade(x, z, 1, 0), gz = terrain.grade(x, z, 0, 1);
                    float len = (float) Math.sqrt(gx * gx + 1 + gz * gz);
                    v[k + no] = -gx / len;
                    v[k + no + 1] = 1 / len;
                    v[k + no + 2] = -gz / len;
                }
            }
            mesh.setVertices(v);
        }
    }

    /** Ground height under a simulation position (px), for things the view draws on the track (name tags). */
    public float groundAtSim(float simX, float simY) { return terrain.atSim(simX, simY); }

    /** Inside the fog distance, and the sphere follows the camera so its size only has to stay under camera.far. */
    private static final float SKY_RADIUS = 100f;
    /** Fog reaches full strength at FOG_FAR (quadratic), in the sky's horizon colour. */
    private static final float FOG_FAR = 110f, OVERVIEW_FAR = 400f;
    /** Speed cues (chase and close cameras only): FOV widening, a tiny shake near top speed, an extra vignette. */
    private static final float FOV_BOOST = 11f, FOV_RATE = 3f, SPEED_FROM = 0.25f;
    private static final float SHAKE_FROM = 0.92f, SHAKE_AMP = 0.003f, SHAKE_FREQ_X = 47f, SHAKE_FREQ_Y = 61f;
    private static final float VIGNETTE_MAX = 0.55f;
    private static final float SLIDE_SKID = 0.12f, BRAKE_SKID_SPEED = 0.55f, SMOKE_SLIDE = 0.2f, SMOKE_MIN_SPEED = 0.2f;
    /**
     * Floodlight head glows. They used to switch on and off at the edge of a 70-unit box around the camera (a
     * row of lamps blinking as the car drove along) and sat 0.35 in front of a tilted frame, so the frame cut
     * the camera-facing quad differently every frame. Now each glow fades out between GLOW_FADE_FROM and
     * GLOW_RANGE (round, not a box) and is drawn GLOW_PULL toward the camera, clear of its own frame.
     */
    private static final float GLOW_FADE_FROM = 50f, GLOW_PULL = 1.2f;
    private static final float GLOW_RANGE = 70f, HEAD_GLOW = 3.6f, HEAD_GLOW_ALPHA = 0.6f, BRAKE_GLOW = 0.9f, BRAKE_GLOW_ALPHA = 0.9f;
    private static final Color LAMP_WARM = new Color(1f, 0.92f, 0.72f, 1f);
    private static final float TYRE_SPACING = 1.1f, TYRE_INSET = 0.32f, TYRE_SCALE = 0.62f, TYRE_HEIGHT = 0.103f;
    private static final int TYRE_STACKS_MAX = 18, TYRES_PER_STACK = 3;

    /** The generated sky (see {@link Lighting}) on an inward-facing sphere. */
    private void buildSky() {
        Material m = new Material(com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute.createDiffuse(textures.sky),
                com.badlogic.gdx.graphics.g3d.attributes.IntAttribute.createCullFace(com.badlogic.gdx.graphics.GL20.GL_NONE));
        Model sphere = new com.badlogic.gdx.graphics.g3d.utils.ModelBuilder().createSphere(2 * SKY_RADIUS, 2 * SKY_RADIUS,
                2 * SKY_RADIUS, 48, 24, m, com.badlogic.gdx.graphics.VertexAttributes.Usage.Position
                        | com.badlogic.gdx.graphics.VertexAttributes.Usage.TextureCoordinates);
        owned.add(sphere);
        scene.setSky(new ModelInstance(sphere));
    }

    /** Stacks of scanned tyres in front of the barrier on the outside of the tightest corners. */
    private void buildTyreWalls(TrackDressing d) {
        Model tyre = models.file(evogen.client.services.AssetPaths.MODEL_TYRE);
        if (tyre == null) return;
        int stacks = 0;
        float last = -TYRE_SPACING;
        for (int i = 0; i < geo.n && stacks < TYRE_STACKS_MAX; i++) {
            int side = d.gravel[i];
            if (side == 0 || geo.dist[i] - last < TYRE_SPACING) continue;
            boolean wall = side > 0 ? d.wallPos[i] : d.wallNeg[i];
            if (!wall) continue;
            float off = side * ((side > 0 ? d.barrierPos[i] : d.barrierNeg[i]) - TYRE_INSET);
            float x = geo.ox(i, off), z = geo.oz(i, off);
            for (int k = 0; k < TYRES_PER_STACK; k++) {
                ModelInstance inst = new ModelInstance(tyre);
                inst.transform.setToTranslation(x, TYRE_HEIGHT * (k + 0.5f), z).rotate(Vector3.X, 90).rotate(Vector3.Z, k * 37f)
                        .scale(TYRE_SCALE, TYRE_SCALE, TYRE_SCALE);
                world.add(inst);
            }
            last = geo.dist[i];
            stacks++;
        }
    }

    private float[] placeTowers(TrackDressing d) {
        int towers = Math.max(TOWERS_MIN, (int) (geo.length / TOWER_EVERY));
        float[] out = new float[towers * 3];
        int count = 0;
        for (int k = 0; k < towers; k++) {
            int i = vertexAtDistance((k + 0.5f) / towers * geo.length);
            int first = geo.outsideSide(i);
            for (int s : new int[] {first, -first}) {
                float off = (s > 0 ? d.barrierPos[i] : d.barrierNeg[i]) + TOWER_PAST_WALL;
                float x = geo.ox(i, s * off), z = geo.oz(i, s * off);
                if (!insideWorld(x, z) || !geo.clearOfRoad(x, z, geo.hw + 2f)) continue;
                out[count * 3] = x;
                out[count * 3 + 1] = z;
                out[count * 3 + 2] = i;
                count++;
                break;
            }
        }
        return java.util.Arrays.copyOf(out, count * 3);
    }

    private float[] pools(float[] towers) {
        float[] out = new float[towers.length];
        for (int k = 0; k < towers.length; k += 3) {
            int i = (int) towers[k + 2];
            float tx = towers[k], tz = towers[k + 1];
            out[k] = geo.x[i] + (tx - geo.x[i]) * 0.15f;
            out[k + 1] = geo.z[i] + (tz - geo.z[i]) * 0.15f;
            out[k + 2] = POOL_R;
        }
        return out;
    }

    private void buildTowers(float[] towers) {
        Model pole = models.cylinder("race-tower-pole", 0.3f, TOWER_H, 0.3f, 8, Models.plain(Color.valueOf("4A4E5C")));
        Model frameBox = models.box("race-tower-frame", 2.6f, 1.3f, 0.35f, Models.plain(Color.valueOf("23252E")));
        Model lamps = lighting.floodlights()
                ? models.box("race-tower-lamps", 2.3f, 1.05f, 0.06f, Models.glow(Color.valueOf("FFF6DC")))
                : models.box("race-tower-lamps-off", 2.3f, 1.05f, 0.06f, Models.plain(Color.valueOf("C9CDD2")));
        towerHeads = new float[towers.length];
        for (int k = 0; k < towers.length; k += 3) {
            float x = towers[k], z = towers[k + 1];
            int i = (int) towers[k + 2];
            float deg = MathUtils.atan2(-(geo.z[i] - z), geo.x[i] - x) * MathUtils.radiansToDegrees - 90; // lamp face (-Z) must look at the road
            ModelInstance p = new ModelInstance(pole);
            p.transform.setToTranslation(x, TOWER_H / 2, z);
            world.add(p);
            ModelInstance f = new ModelInstance(frameBox);
            f.transform.setToTranslation(x, TOWER_H, z).rotate(Vector3.Y, deg).rotate(Vector3.X, -25);
            world.add(f);
            ModelInstance l = new ModelInstance(lamps);
            l.transform.set(f.transform).translate(0, 0, -0.2f);
            world.add(l);
            tmp.set(0, 0, -0.35f).mul(f.transform);
            towerHeads[k] = tmp.x;
            towerHeads[k + 1] = tmp.y;
            towerHeads[k + 2] = tmp.z;
        }
    }

    private void placeTvCameras(TrackDressing d, float[] towers) {
        int max = (int) (geo.length / TV_SPACING) + 1;
        tvCams = new float[max * 3];
        tvCount = 0;
        for (int k = 0; k < max; k++) {
            int i = vertexAtDistance(k * TV_SPACING);
            int first = (k & 1) == 0 ? geo.outsideSide(i) : -geo.outsideSide(i);
            for (int s : new int[] {first, -first}) {
                float off = (s > 0 ? d.barrierPos[i] : d.barrierNeg[i]) + TV_PAST_WALL;
                float x = geo.ox(i, s * off), z = geo.oz(i, s * off);
                if (!insideWorld(x, z) || !geo.clearOfRoad(x, z, geo.hw + 2.5f) || nearAny(towers, x, z, 3f)) continue;
                tvCams[tvCount * 3] = x;
                tvCams[tvCount * 3 + 1] = TV_H;
                tvCams[tvCount * 3 + 2] = z;
                tvCount++;
                break;
            }
        }
    }

    private int vertexAtDistance(float d) {
        for (int i = geo.n - 1; i >= 0; i--) if (geo.dist[i] <= d) return i;
        return 0;
    }

    private boolean insideWorld(float x, float z) {
        return x > 1 && x < track.worldW * U - 1 && z < -1 && z > -track.worldH * U + 1;
    }

    private static boolean nearAny(float[] pts, float x, float z, float r) {
        for (int k = 0; k + 2 < pts.length; k += 3) {
            if (Math.hypot(pts[k] - x, pts[k + 1] - z) < r) return true;
        }
        return false;
    }

    private boolean nearCamera(float x, float z, float r) {
        for (int k = 0; k < tvCount; k++) if (Math.hypot(tvCams[k * 3] - x, tvCams[k * 3 + 2] - z) < r) return true;
        return false;
    }

    private float roadDegAt(int px, int py) {
        int best = track.nearestSegment(px, py), j = (best + 1) % track.xs.length;
        return MathUtils.atan2(track.ys[j] - track.ys[best], track.xs[j] - track.xs[best]) * MathUtils.radiansToDegrees;
    }

    private void buildFinish(float hw) {
        float deg = roadDegAt(track.cpX[0], track.cpY[0]);
        float cx = track.cpX[0] * U, cz = -track.cpY[0] * U;
        float sq = 0.4f;
        Model white = models.box("race-check-w", sq, 0.05f, sq, Models.plain(Color.WHITE));
        Model black = models.box("race-check-b", sq, 0.05f, sq, Models.plain(Color.BLACK));
        int squares = (int) (hw * 2 / sq);
        float ux = MathUtils.cosDeg(deg), uz = -MathUtils.sinDeg(deg), vx = -uz, vz = ux;
        for (int row = 0; row < 2; row++) {
            for (int i = 0; i < squares; i++) {
                float along = (row - 0.5f) * sq, across = -hw + (i + 0.5f) * sq;
                ModelInstance m = new ModelInstance((i + row) % 2 == 0 ? white : black);
                m.transform.setToTranslation(cx + ux * along + vx * across, 0.03f, cz + uz * along + vz * across).rotate(Vector3.Y, deg);
                world.add(m);
            }
        }
        buildGantry(cx, cz, ux, uz, vx, vz, deg, hw);
    }

    private static final float GANTRY_H = 2.7f, GANTRY_OUT = 0.55f, PILLAR_W = 0.32f, BEAM_H = 0.42f, BEAM_D = 0.36f;
    private static final float POD_W = 0.34f, POD_GAP = 0.12f;
    private static final Color STEEL = Color.valueOf("3B3F4A"), BEAM = Color.valueOf("16171D"), POD_RED = Color.valueOf("E0141B");

    /** Start/finish gantry spanning the road on the finish line: two pillars, a beam and five light pods. */
    private void buildGantry(float cx, float cz, float ux, float uz, float vx, float vz, float deg, float hw) {
        float half = hw + GANTRY_OUT, span = 2 * half + PILLAR_W;
        Model pillar = models.box("race-gantry-pillar", PILLAR_W, GANTRY_H, PILLAR_W, Models.plain(STEEL));
        Model beam = models.box("race-gantry-beam-" + Math.round(span * 100), BEAM_D, BEAM_H, span, Models.plain(BEAM));
        Model pod = models.box("race-gantry-pod", BEAM_D * 0.8f, 0.3f, POD_W, Models.glow(POD_RED));
        for (int side = -1; side <= 1; side += 2) {
            ModelInstance p = new ModelInstance(pillar);
            p.transform.setToTranslation(cx + vx * side * half, GANTRY_H / 2, cz + vz * side * half).rotate(Vector3.Y, deg);
            world.add(p);
        }
        ModelInstance b = new ModelInstance(beam);
        b.transform.setToTranslation(cx, GANTRY_H + BEAM_H / 2, cz).rotate(Vector3.Y, deg);
        world.add(b);
        for (int k = -2; k <= 2; k++) {
            float across = k * (POD_W + POD_GAP);
            ModelInstance l = new ModelInstance(pod);
            l.transform.setToTranslation(cx + vx * across - ux * 0.05f, GANTRY_H - 0.15f, cz + vz * across - uz * 0.05f).rotate(Vector3.Y, deg);
            world.add(l);
        }
    }

    private static final Color PADDOCK_ASPHALT = Color.valueOf("2A2A30"), PADDOCK_LINE = Color.valueOf("F2F2F5");
    private static final float PADDOCK_Y = 0.012f, PADDOCK_LINE_W = 0.08f;
    /** Kenney pits modules are 1 x 1 unit; at this scale one is a garage ({@link Paddock#GARAGE_WIDTH} px). */
    /** A garage module (one unit square) is Paddock.GARAGE_WIDTH wide; its height stays 2 units (5.8 m at real scale). */
    private static final float GARAGE_SCALE = Paddock.GARAGE_WIDTH * U, GARAGE_HEIGHT = 2f;

    /**
     * The qualifying paddock: asphalt from the road edge to the garages' back wall with a white line along the road,
     * a pit garage (open side to the lane) round every pair of start slots, and a team office at each end.
     * The barrier is open along it (TrackDressing leaves the wall out there).
     */
    private void buildPaddock() {
        Model floor = paddockFloor();
        owned.add(floor);
        ModelInstance f = new ModelInstance(floor);
        world.add(f);
        grounded.add(f);
        Model pitWall = models.file(evogen.client.services.AssetPaths.MODEL_PIT_WALL);
        if (pitWall != null) buildPitWall(pitWall);
        Model garage = models.file(evogen.client.services.AssetPaths.MODEL_PIT_GARAGE);
        Model office = models.file(evogen.client.services.AssetPaths.MODEL_PIT_OFFICE);
        Model crew = models.file(evogen.client.services.AssetPaths.MODEL_CREW);
        int last = track.garageXs.length - 1;
        for (int g = 0; g <= last; g++) {
            if (garage != null) placePitBuilding(garage, track.garageXs[g], track.garageYs[g], 0);
            if (crew != null) placeCrew(crew, track.garageXs[g], track.garageYs[g]);
            if (office == null) continue;
            if (g == 0) placePitBuilding(office, track.garageXs[g], track.garageYs[g], Paddock.GARAGE_WIDTH);
            if (g == last) placePitBuilding(office, track.garageXs[g], track.garageYs[g], -Paddock.GARAGE_WIDTH);
        }
    }

    /**
     * A Kenney pits module (origin at a back corner, x -1..0, open front towards -z) whose open front is centred on
     * (px, py) moved {@code ahead} px along the road, reaching back from the lane.
     */
    private void placePitBuilding(Model m, int px, int py, float ahead) {
        float deg = roadDegAt(px, py);
        float ux = MathUtils.cosDeg(deg), uy = MathUtils.sinDeg(deg);
        float nx = -uy * track.paddockSide, ny = ux * track.paddockSide;
        float back = Paddock.GARAGE_DEPTH / 2f;
        float gx = px + ux * ahead + nx * back, gy = py + uy * ahead + ny * back;
        ModelInstance g = new ModelInstance(m);
        g.transform.setToTranslation(gx * U, 0, -gy * U).rotate(Vector3.Y, deg + (track.paddockSide > 0 ? 180 : 0))
                .scale(GARAGE_SCALE, GARAGE_HEIGHT, GARAGE_SCALE * Paddock.GARAGE_DEPTH / Paddock.GARAGE_WIDTH).translate(0.5f, 0, -0.5f);
        world.add(g);
    }

    /** Sponsor hoardings behind the walls on the straights, one sponsor bridge, marshal posts at the corners. */
    private static final float BOARD_SCALE = 1.6f, BOARD_EVERY = 22f, MARSHAL_EVERY = 30f;
    /** The bridge's deck stays this far above the road: over the chase camera (CHASE_UP 3.2) with room to spare. */
    private static final float BRIDGE_CLEAR = 4.2f, BRIDGE_MODEL_CLEAR = 2.6f, BRIDGE_MODEL_HALF = 4.3f;

    private void buildEnvironment(TrackDressing dressing, float[] towers) {
        float hw = geo.hw, wall = hw + evogen.common.game.race.Track.BARRIER_GAP_PX * U + 0.18f;
        Model boards = models.file(evogen.client.services.AssetPaths.MODEL_BOARDS);
        Model marshal = models.file(evogen.client.services.AssetPaths.MODEL_MARSHAL);
        Model bridge = models.file(evogen.client.services.AssetPaths.MODEL_BRIDGE);
        float lastBoard = -1e9f, lastMarshal = -1e9f;
        int brand = 0;
        for (int i = 0; i < geo.n; i++) {
            boolean straight = geo.absRadius(i) > 40f;
            if (boards != null && straight && geo.dist[i] - lastBoard > BOARD_EVERY) {
                int side = brand % 2 == 0 ? 1 : -1;
                String b = "board" + brand % 8;   // the OBJ groups are named <object>_<mesh>
                if (placeFacing(boards, i, side, wall + 0.9f, BOARD_SCALE, dressing, towers, b + "_" + b, b + "_ads_" + b + "_ads")) {
                    lastBoard = geo.dist[i];
                    brand++;
                }
            }
            if (marshal != null && geo.absRadius(i) < 14f && geo.dist[i] - lastMarshal > MARSHAL_EVERY) {
                if (placeFacing(marshal, i, geo.outsideSide(i), wall + 1.2f, 1.6f, dressing, towers)) lastMarshal = geo.dist[i];
            }
        }
        if (bridge != null) placeBridge(bridge);
    }

    /** Places a model facing the track from {@code off} out on {@code side} of vertex i, if the spot is clear. */
    private boolean placeFacing(Model m, int i, int side, float off, float scale, TrackDressing dressing, float[] towers, String... nodes) {
        float x = geo.ox(i, side * off), z = geo.oz(i, side * off);
        if (!geo.clearOfRoad(x, z, off - 0.5f) || nearPaddock(x, z, 6f) || dressing.nearCrowd(x, z, 1.5f)
                || nearCamera(x, z, 2.5f) || nearAny(towers, x, z, 2f)) return false;
        ModelInstance inst = nodes.length == 0 ? new ModelInstance(m) : new ModelInstance(m, nodes);
        // the model's front (-z) towards the road: -z turned by yaw is (-sin, -cos), which must be -side * normal
        float yaw = (float) Math.atan2(side * geo.nx[i], side * geo.nz[i]) * MathUtils.radiansToDegrees;
        inst.transform.setToTranslation(x, 0, z).rotate(Vector3.Y, yaw).scale(scale, scale, scale);
        world.add(inst);
        return true;
    }

    /** One sponsor bridge over the straightest stretch away from the start, scaled to clear the cameras and the walls. */
    private void placeBridge(Model bridge) {
        int best = -1;
        float bestScore = 0;
        for (int i = 0; i < geo.n; i++) {
            float frac = geo.dist[i] / geo.length;
            if (frac < 0.15f || frac > 0.85f) continue;
            float straight = Float.MAX_VALUE;
            for (int k = -4; k <= 4; k++) straight = Math.min(straight, geo.absRadius((i + k + geo.n) % geo.n));
            if (straight > bestScore) {
                bestScore = straight;
                best = i;
            }
        }
        if (best < 0) return;
        float wall = geo.hw + evogen.common.game.race.Track.BARRIER_GAP_PX * U + 0.6f;
        float s = Math.max(BRIDGE_CLEAR / BRIDGE_MODEL_CLEAR, wall / BRIDGE_MODEL_HALF);
        float x = geo.x[best], z = geo.z[best];
        if (!geo.clearOfRoad(geo.ox(best, wall * 1.2f + 1f), geo.oz(best, wall * 1.2f + 1f), geo.hw + 0.5f)
                || !geo.clearOfRoad(geo.ox(best, -wall * 1.2f - 1f), geo.oz(best, -wall * 1.2f - 1f), geo.hw + 0.5f)) return;
        // the model's span (x) along the road's normal
        float yaw = (float) Math.atan2(-geo.nz[best], geo.nx[best]) * MathUtils.radiansToDegrees;
        ModelInstance b = new ModelInstance(bridge);
        b.transform.setToTranslation(x, 0, z).rotate(Vector3.Y, yaw).scale(s, s, s);
        world.add(b);
    }

    /** Across the paddock the floor has this many strips, so it follows a sideways slope instead of cutting into it. */
    private static final int PADDOCK_ACROSS = 8;
    /** The floor's top above the ground (RoadSurface stands the cars on it). */
    static final float PADDOCK_TOP = 0.022f;

    /**
     * The paddock's tarmac and the white line along its road side, as one mesh whose every vertex sits on the ground
     * (it was a row of flat slabs tilted along their length only, and across a slope on a hill they cut through the
     * ground and the cars).
     */
    private Model paddockFloor() {
        com.badlogic.gdx.graphics.g3d.utils.ModelBuilder mb = new com.badlogic.gdx.graphics.g3d.utils.ModelBuilder();
        mb.begin();
        long attrs = com.badlogic.gdx.graphics.VertexAttributes.Usage.Position | com.badlogic.gdx.graphics.VertexAttributes.Usage.Normal;
        com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder floor = mb.part("paddock-floor", com.badlogic.gdx.graphics.GL20.GL_TRIANGLES, attrs,
                Models.doubleSided(Models.plain(PADDOCK_ASPHALT)));
        int n = track.paddockXs.length;
        // the road's side of the middle line: the normal whose point is nearer the centreline
        int mid = n / 2;
        float mx = track.paddockXs[mid], my = track.paddockYs[mid];
        float ex0 = track.paddockXs[Math.min(n - 1, mid + 1)] - track.paddockXs[Math.max(0, mid - 1)];
        float ey0 = track.paddockYs[Math.min(n - 1, mid + 1)] - track.paddockYs[Math.max(0, mid - 1)];
        float l0 = Math.max(1e-3f, (float) Math.hypot(ex0, ey0));
        float half = Paddock.DEPTH / 2f;
        int roadSign = centrelineDist(mx - ey0 / l0 * half, my + ex0 / l0 * half) < centrelineDist(mx + ey0 / l0 * half, my - ex0 / l0 * half) ? 1 : -1;
        float[][] row = new float[n][(PADDOCK_ACROSS + 1) * 3];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
            float ex = track.paddockXs[b] - track.paddockXs[a], ey = track.paddockYs[b] - track.paddockYs[a];
            float l = Math.max(1e-3f, (float) Math.hypot(ex, ey));
            float nx = -ey / l * roadSign, ny = ex / l * roadSign;   // towards the road
            for (int k = 0; k <= PADDOCK_ACROSS; k++) {
                float off = half - Paddock.DEPTH * k / (float) PADDOCK_ACROSS;   // the road side first
                float sx = track.paddockXs[i] + nx * off, sy = track.paddockYs[i] + ny * off;
                float wx = sx * U, wz = -sy * U;
                row[i][k * 3] = wx;
                row[i][k * 3 + 1] = terrain.at(wx, wz) + PADDOCK_TOP;
                row[i][k * 3 + 2] = wz;
            }
        }
        com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder.VertexInfo v1 = new com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder.VertexInfo(),
                v2 = new com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder.VertexInfo(),
                v3 = new com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder.VertexInfo(),
                v4 = new com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder.VertexInfo();
        for (int i = 0; i + 1 < n; i++) {
            for (int k = 0; k < PADDOCK_ACROSS; k++) {
                float[] p = row[i], q = row[i + 1];
                v1.setPos(p[k * 3], p[k * 3 + 1], p[k * 3 + 2]).setNor(0, 1, 0);
                v2.setPos(q[k * 3], q[k * 3 + 1], q[k * 3 + 2]).setNor(0, 1, 0);
                v3.setPos(q[k * 3 + 3], q[k * 3 + 4], q[k * 3 + 5]).setNor(0, 1, 0);
                v4.setPos(p[k * 3 + 3], p[k * 3 + 4], p[k * 3 + 5]).setNor(0, 1, 0);
                floor.rect(v1, v2, v3, v4);
            }
        }
        // the white line along the road side, a little inside the edge and just above the floor
        com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder line = mb.part("paddock-line", com.badlogic.gdx.graphics.GL20.GL_TRIANGLES, attrs,
                Models.doubleSided(Models.plain(PADDOCK_LINE)));
        float lw = PADDOCK_LINE_W / (Paddock.DEPTH * U / PADDOCK_ACROSS);
        for (int i = 0; i + 1 < n; i++) {
            float[] p = row[i], q = row[i + 1];
            float lift = 0.004f;
            v1.setPos(p[0], p[1] + lift, p[2]).setNor(0, 1, 0);
            v2.setPos(q[0], q[1] + lift, q[2]).setNor(0, 1, 0);
            v3.setPos(q[0] + (q[3] - q[0]) * lw, q[1] + (q[4] - q[1]) * lw + lift, q[2] + (q[5] - q[2]) * lw).setNor(0, 1, 0);
            v4.setPos(p[0] + (p[3] - p[0]) * lw, p[1] + (p[4] - p[1]) * lw + lift, p[2] + (p[5] - p[2]) * lw).setNor(0, 1, 0);
            line.rect(v1, v2, v3, v4);
        }
        return mb.end();
    }

    /**
     * The pit wall where the sim has it (Paddock.PIT_WALL past the road edge, between the paddock's end margins): a
     * module (two units, 40 px) at a time, its track side towards the road, the team stands on the lane side.
     */
    private void buildPitWall(Model module) {
        int n = track.paddockXs.length;
        float[] cum = new float[n];
        for (int i = 1; i < n; i++) {
            cum[i] = cum[i - 1] + (float) Math.hypot(track.paddockXs[i] - track.paddockXs[i - 1], track.paddockYs[i] - track.paddockYs[i - 1]);
        }
        float total = cum[n - 1], len = 40f, toWall = Paddock.DEPTH / 2f - Paddock.PIT_WALL;
        int k = 0;
        for (float at = Paddock.END_MARGIN + len / 2; at <= total - Paddock.END_MARGIN - len / 2 + 1; at += len) {
            while (k + 2 < n && cum[k + 1] < at) k++;
            float ex = track.paddockXs[k + 1] - track.paddockXs[k], ey = track.paddockYs[k + 1] - track.paddockYs[k];
            float l = Math.max(1e-3f, (float) Math.hypot(ex, ey)), f = (at - cum[k]) / l;
            float mx = track.paddockXs[k] + ex * f, my = track.paddockYs[k] + ey * f;
            // the normal towards the road: of the two, the one whose point is nearer the centreline
            float nx = -ey / l, ny = ex / l;
            if (centrelineDist(mx + nx * toWall, my + ny * toWall) > centrelineDist(mx - nx * toWall, my - ny * toWall)) {
                nx = -nx;
                ny = -ny;
            }
            float wx = (mx + nx * toWall) * U, wz = -(my + ny * toWall) * U;
            // the module's track side (-z) towards the road: -z turned by yaw is (-sin, -cos) = the road's way in the world
            float yaw = (float) Math.atan2(-nx, ny) * MathUtils.radiansToDegrees;
            ModelInstance m = new ModelInstance(module);
            m.transform.setToTranslation(wx, 0, wz).rotate(Vector3.Y, yaw);
            world.add(m);
        }
    }

    /** Distance (px) from a sim point to the nearest point of the centreline. */
    private float centrelineDist(float px, float py) {
        float best = Float.MAX_VALUE;
        int n = track.xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = track.xs[i], ay = track.ys[i], ex = track.xs[j] - ax, ey = track.ys[j] - ay;
            float l2 = ex * ex + ey * ey;
            float t = l2 < 1e-6f ? 0 : Math.max(0, Math.min(1, ((px - ax) * ex + (py - ay) * ey) / l2));
            float dx = ax + ex * t - px, dy = ay + ey * t - py;
            best = Math.min(best, dx * dx + dy * dy);
        }
        return (float) Math.sqrt(best);
    }

    /** Three engineers on headsets at the back of a garage, facing out to the lane, clear of the cars' slots. */
    private void placeCrew(Model crew, int px, int py) {
        float deg = roadDegAt(px, py);
        float ux = MathUtils.cosDeg(deg), uy = MathUtils.sinDeg(deg);
        float nx = -uy * track.paddockSide, ny = ux * track.paddockSide;
        float back = Paddock.GARAGE_DEPTH * 0.82f;
        float wx = (px + nx * back) * U, wz = -(py + ny * back) * U;
        // face the lane (-n in the world: (-nx, +ny)); -z turned by yaw is (-sin, -cos)
        float yaw = (float) Math.atan2(nx, -ny) * MathUtils.radiansToDegrees;
        ModelInstance c = new ModelInstance(crew, "crew_idle_crew_idle");
        c.transform.setToTranslation(wx, 0, wz).rotate(Vector3.Y, yaw);
        world.add(c);
    }

    /** True within {@code r} world units of a garage (scenery keeps clear of the paddock). */
    private boolean nearPaddock(float x, float z, float r) {
        for (int g = 0; g < track.garageXs.length; g++) {
            if (Math.hypot(track.garageXs[g] * U - x, -track.garageYs[g] * U - z) < r) return true;
        }
        return false;
    }



    private void buildCheckpoints(float hw) {
        Model pillar = models.cylinder("race-cp-pillar", 0.18f, 1.6f, 0.18f, 10, Models.plain(CHECKPOINT));
        for (int c = 1; c < track.checkpointCount(); c++) {
            float deg = roadDegAt(track.cpX[c], track.cpY[c]);
            float cx = track.cpX[c] * U, cz = -track.cpY[c] * U;
            float vx = MathUtils.sinDeg(deg), vz = MathUtils.cosDeg(deg);
            for (int side = -1; side <= 1; side += 2) {
                ModelInstance p = new ModelInstance(pillar);
                p.transform.setToTranslation(cx + vx * side * (hw + 0.4f), 0.8f, cz + vz * side * (hw + 0.4f));
                world.add(p);
            }
        }
    }

    /** Trees and lamps keep this far (beyond their own trunk) from the terraces and covered grandstands. */
    private static final float STAND_CLEARANCE = 2.5f, GRANDSTAND_HALF = 2.2f;

    private void buildScenery(float hw, float[] towers, TrackDressing dressing) {
        com.badlogic.gdx.utils.FloatArray stands = new com.badlogic.gdx.utils.FloatArray();
        Random r = new Random(track.name.hashCode());
        float deg = roadDegAt(track.cpX[0], track.cpY[0]);
        float ux = MathUtils.cosDeg(deg), uz = -MathUtils.sinDeg(deg), vx = -uz, vz = ux;
        float cx = track.cpX[0] * U, cz = -track.cpY[0] * U;
        Model stand = models.file(evogen.client.services.AssetPaths.MODEL_GRANDSTAND);
        if (stand != null) {
            for (int k = -2; k <= 1; k++) {
                ModelInstance s = new ModelInstance(stand);
                s.transform.setToTranslation(cx + ux * k * 3.2f + vx * (hw + 7f), 0, cz + uz * k * 3.2f + vz * (hw + 7f))
                        .rotate(Vector3.Y, deg + 180).scale(3, 3, 3);
                if (!footprintClear(s, hw + 1f)) continue;
                world.add(s);
                tmp2.set(-0.5f, 0, 0.5f).mul(s.transform); // the middle of the stand's one-unit footprint
                stands.add(tmp2.x, tmp2.z);
            }
        }
        Model lamp = models.file(evogen.client.services.AssetPaths.MODEL_LAMP_POST);
        Model tree = models.file(evogen.client.services.AssetPaths.MODEL_TREE);
        Model small = models.file(evogen.client.services.AssetPaths.MODEL_TREE_SMALL);
        int n = track.xs.length;
        if (lamp != null) {
            float sinceLamp = LAMP_EVERY;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                // one every LAMP_EVERY units of road (every third point was ~270 posts on a real-scale circuit)
                sinceLamp += (float) Math.hypot((track.xs[j] - track.xs[i]) * U, (track.ys[j] - track.ys[i]) * U);
                if (sinceLamp < LAMP_EVERY) continue;
                sinceLamp = 0;
                float ax = track.xs[i] * U, az = -track.ys[i] * U, bx = track.xs[j] * U, bz = -track.ys[j] * U;
                float len = (float) Math.hypot(bx - ax, bz - az);
                float nx = -(bz - az) / len, nz = (bx - ax) / len;
                float lx = (ax + bx) / 2 + nx * (hw + LAMP_OFF), lz = (az + bz) / 2 + nz * (hw + LAMP_OFF);
                if (!geo.clearOfRoad(lx, lz, hw + LAMP_OFF - 0.3f) || nearCamera(lx, lz, 5f) || nearAny(towers, lx, lz, 2f)
                        || nearPaddock(lx, lz, 5f) || inStands(dressing, stands, lx, lz, 0.5f)) continue;
                ModelInstance l = new ModelInstance(lamp);
                l.transform.setToTranslation(lx, 0, lz).scale(3.5f, 3.5f, 3.5f);
                world.add(l);
            }
        }
        Model treeFallback = models.cone("race-tree", 1.4f, 3f, 1.4f, 7, Models.plain(Color.valueOf("1F5A3A")));
        float ww = track.worldW * U, wh = track.worldH * U;
        // as many trees an area as the old (smaller) circuits had, up to a cap that keeps the frame rate
        int trees = (int) Math.min(TREES_MAX, TREES * ww * wh / TREES_AREA);
        for (int t = 0, tries = 0; t < trees && tries < trees * 20; tries++) {
            float x = r.nextFloat() * ww, z = -r.nextFloat() * wh;
            if (!geo.clearOfRoad(x, z, hw + 4f) || nearCamera(x, z, 4f) || nearAny(towers, x, z, 2.5f) || nearPaddock(x, z, 8f)
                    || inStands(dressing, stands, x, z, STAND_CLEARANCE)) continue;
            Model m = tree != null ? (r.nextBoolean() || small == null ? tree : small) : treeFallback;
            ModelInstance inst = new ModelInstance(m);
            float s = tree != null ? 2.2f + r.nextFloat() * 1.5f : 1f;
            inst.transform.setToTranslation(x, tree != null ? 0 : 1.5f, z).rotate(Vector3.Y, r.nextFloat() * 360).scale(s, s, s);
            world.add(inst);
            t++;
        }
    }

    /** Keeps trees and lamps out of the crowd terraces and grandstands. */
    private static boolean inStands(TrackDressing dressing, com.badlogic.gdx.utils.FloatArray stands, float x, float z, float margin) {
        if (dressing.nearCrowd(x, z, margin)) return true;
        float r = GRANDSTAND_HALF + margin;
        for (int k = 0; k + 1 < stands.size; k += 2) {
            if (Math.hypot(stands.get(k) - x, stands.get(k + 1) - z) < r) return true;
        }
        return false;
    }

    private boolean footprintClear(ModelInstance inst, float margin) {
        float[][] corners = {{-1, 0}, {0, 0}, {-1, 1}, {0, 1}, {-0.5f, 0.5f}};
        for (float[] c : corners) {
            tmp2.set(c[0], 0, c[1]).mul(inst.transform);
            if (!geo.clearOfRoad(tmp2.x, tmp2.z, margin)) return false;
        }
        return true;
    }

    private void buildCarLights() {
        Model on = models.box("race-brake-on", 0.2f, 0.07f, 0.04f, Models.glow(BRAKE_ON));
        Model off = models.box("race-brake-off", 0.2f, 0.07f, 0.04f, Models.plain(BRAKE_OFF));
        Model wingOn = models.box("race-wing-on", 0.5f, 0.025f, 0.02f, Models.glow(BRAKE_ON));
        Model wingDark = models.box("race-wing-off", 0.5f, 0.025f, 0.02f, Models.plain(BRAKE_OFF));
        Model glowBall = models.sphere("race-brake-halo", 0.45f, 10, Models.translucent(BRAKE_ON, 0.28f));
        for (int i = 0; i < cars.length; i++) {
            brakeLight[i] = new ModelInstance(on);
            brakeOff[i] = new ModelInstance(off);
            wingLight[i] = new ModelInstance(wingOn);
            wingOff[i] = new ModelInstance(wingDark);
            halo[i] = new ModelInstance(glowBall);
        }
    }

    private ModelInstance car(int id, int colorIdx) {
        if (cars[id] != null) return cars[id];
        ModelInstance inst = models.teamCar(colorIdx);
        cars[id] = inst;
        findFrontWheels(id, inst);
        lens[id] = null;
        for (com.badlogic.gdx.graphics.g3d.Material m : inst.materials) {
            if (!BRAKE_LENS.equals(m.id)) continue;
            lensGlow[id] = ColorAttribute.createEmissive(Color.BLACK);
            m.set(lensGlow[id]);
            lens[id] = m;
        }
        return inst;
    }

    /** Front wheels swing up to this far; they follow the steering at this rate (1/s) so a tap does not flick them. */
    private static final float MAX_STEER_DEG = 24f, STEER_RATE = 14f;
    /** Full lock yaw rate at speed (CarSim.TURN_RATE per tick), rad/s, and the speed it is reached at, px/s. */
    private static final float FULL_LOCK_YAW = evogen.common.game.race.CarSim.TURN_RATE / 65536f * MathUtils.PI2 * 30f;
    private static final float FULL_TURN_SPEED = (evogen.common.game.race.CarSim.TURN_FULL_SPEED >> 16) * 30f;
    /** Wheel parts: in the front third of the model (its nose is -z), out at the sides, at least a quarter of its height. */
    private static final float FRONT_ZONE = 0.35f, SIDE_ZONE = 0.25f, WHEEL_HEIGHT = 0.25f;
    private final com.badlogic.gdx.graphics.g3d.model.Node[][] wheels = new com.badlogic.gdx.graphics.g3d.model.Node[MAX][];
    private final Vector3[][] wheelPivot = new Vector3[MAX][], wheelRest = new Vector3[MAX][];
    private final float[] steerShown = new float[MAX], lastHeading = new float[MAX], lastX = new float[MAX], lastY = new float[MAX];
    private final long[] lastPlaced = new long[MAX];
    private final com.badlogic.gdx.math.Quaternion steerQ = new com.badlogic.gdx.math.Quaternion();

    /** The model's front wheel parts (tyres, rims), found by where they sit, and the centre each one turns about. */
    private void findFrontWheels(int id, ModelInstance inst) {
        com.badlogic.gdx.math.collision.BoundingBox all = inst.calculateBoundingBox(new com.badlogic.gdx.math.collision.BoundingBox());
        float front = all.min.z + all.getDepth() * FRONT_ZONE;
        Array<com.badlogic.gdx.graphics.g3d.model.Node> found = new Array<>();
        Array<Vector3> pivots = new Array<>(), rest = new Array<>();
        com.badlogic.gdx.math.collision.BoundingBox b = new com.badlogic.gdx.math.collision.BoundingBox();
        for (com.badlogic.gdx.graphics.g3d.model.Node n : inst.nodes) {
            n.calculateBoundingBox(b, false);
            if (!b.isValid()) continue;
            Vector3 centre = b.getCenter(new Vector3());
            if (centre.z < front && Math.abs(centre.x) > all.getWidth() * SIDE_ZONE && b.getHeight() > all.getHeight() * WHEEL_HEIGHT) {
                found.add(n);
                pivots.add(centre);
                rest.add(new Vector3(n.translation));
            }
        }
        wheels[id] = found.toArray(com.badlogic.gdx.graphics.g3d.model.Node.class);
        wheelPivot[id] = pivots.toArray(Vector3.class);
        wheelRest[id] = rest.toArray(Vector3.class);
    }

    private void steerWheels(int id, ModelInstance c, float simX, float simY, float headingRad, float steer) {
        long now = System.nanoTime();
        float dt = lastPlaced[id] == 0 ? 0 : Math.min(0.25f, (now - lastPlaced[id]) / 1e9f);
        float target = steer;
        if (Float.isNaN(target)) {
            target = 0;
            if (dt > 0) {
                float yaw = (float) Math.atan2(Math.sin(headingRad - lastHeading[id]), Math.cos(headingRad - lastHeading[id])) / dt;
                float speed = (float) Math.hypot(simX - lastX[id], simY - lastY[id]) / dt;
                float lockYaw = FULL_LOCK_YAW * Math.min(1f, speed / FULL_TURN_SPEED);
                if (lockYaw > 0.05f) target = MathUtils.clamp(yaw / lockYaw, -1f, 1f);
            }
        }
        lastPlaced[id] = now;
        lastHeading[id] = headingRad;
        lastX[id] = simX;
        lastY[id] = simY;
        steerShown[id] += (target - steerShown[id]) * Math.min(1f, dt * STEER_RATE);
        com.badlogic.gdx.graphics.g3d.model.Node[] w = wheels[id];
        if (w == null || w.length == 0) return;
        // +Y turns the model's nose (-z) towards its left (-x)
        steerQ.set(Vector3.Y, steerShown[id] * MAX_STEER_DEG);
        for (int k = 0; k < w.length; k++) {
            Vector3 p = wheelPivot[id][k];
            tmp.set(p);
            steerQ.transform(tmp);
            w[k].translation.set(wheelRest[id][k]).add(p).sub(tmp);
            w[k].rotation.set(steerQ);
        }
        c.calculateTransforms();
    }

    public void placeCar(int id, int colorIdx, float simX, float simY, float headingRad, boolean braking, boolean drsOpen) {
        placeCar(id, colorIdx, simX, simY, headingRad, braking, drsOpen, Float.NaN);
    }

    /**
     * steer: the driver's steering, -1 (right) .. 1 (left), for the front wheels; NaN works it out from how fast the
     * car is turning (remote cars and replays, whose inputs we do not have).
     */
    public void placeCar(int id, int colorIdx, float simX, float simY, float headingRad, boolean braking, boolean drsOpen, float steer) {
        ModelInstance c = car(id, colorIdx);
        steerWheels(id, c, simX, simY, headingRad, steer);
        orient(c.transform, id, simX, simY, headingRad);
        frame.add(c);
        casters.add(c);
        if (lens[id] != null) {
            // the car's own rain light and endplate LEDs light up; a soft glow sits just behind the rain light
            lensGlow[id].color.set(braking ? BRAKE_ON : Color.BLACK);
            if (braking) {
                tmp.set(0, LENS_Y, LENS_Z + LENS_GLOW_BACK).mul(c.transform);
                fx.glow(tmp.x, tmp.y, tmp.z, LENS_GLOW, BRAKE_ON, BRAKE_GLOW_ALPHA);
            }
        } else {
            // a fallback car without built-in lights carries the old add-on light bar
            attach(braking ? brakeLight[id] : brakeOff[id], c, 0, BRAKE_Y, BRAKE_Z);
            attach(braking ? wingLight[id] : wingOff[id], c, 0, WING_LIGHT_Y, WING_Z);
            if (braking) attach(halo[id], c, 0, BRAKE_Y, BRAKE_Z + 0.05f);
            if (braking) {
                tmp.set(0, BRAKE_Y, BRAKE_Z + 0.1f).mul(c.transform);
                fx.glow(tmp.x, tmp.y, tmp.z, BRAKE_GLOW, BRAKE_ON, BRAKE_GLOW_ALPHA);
            }
        }
        fx.blob(id, c);
        if (driven[id]) {
            boolean sliding = driveSlide[id] > SLIDE_SKID;
            boolean hardBrake = braking && driveSpeed[id] > BRAKE_SKID_SPEED;
            fx.skid(id, c, sliding || hardBrake);
            if (driveSlide[id] > SMOKE_SLIDE && driveSpeed[id] > SMOKE_MIN_SPEED) fx.smoke(c);
            driven[id] = false;
        } else {
            fx.skid(id, c, false);
        }
        if (damagedCar[id]) fx.smoke(c);   // a badly damaged car trails smoke for everyone
    }

    /** The pit crew round a car stopped in its box (crew_stop is laid out round a car at the origin, nose to -z). */
    private ModelInstance[] crewAt;

    public void pitCrew(int id) {
        ModelInstance c = cars[id];
        if (c == null) return;
        if (crewAt == null) {
            Model crew = models.file(evogen.client.services.AssetPaths.MODEL_CREW);
            if (crew == null) return;
            crewAt = new ModelInstance[MAX];
            for (int i = 0; i < MAX; i++) crewAt[i] = new ModelInstance(crew, "crew_stop_crew_stop");
        }
        // the car's own frame without its model scale: the crew is built in world units round the car
        crewAt[id].transform.set(c.transform).scale(1f / CAR_SCALE, 1f / CAR_SCALE, 1f / CAR_SCALE);
        frame.add(crewAt[id]);
    }

    /** Whether a car is at least half damaged (the server's flag for other cars, the predicted state for mine). */
    public void setDamaged(int id, boolean damaged) {
        damagedCar[id] = damaged;
    }

    /**
     * The local car's state for this frame, called before {@link #placeCar}: speed 0..1 of top speed, slide 0..1
     * (sideways velocity), used for the speed cues, skid marks and tyre smoke. Remote cars never call it.
     */
    public void setDrive(int id, float speedFrac, float slide) {
        driven[id] = true;
        driveSpeed[id] = speedFrac;
        driveSlide[id] = slide;
        camSpeed = speedFrac;
    }

    /** 0..1: how strongly the speed vignette should show. */
    public float speedVignette() {
        return VIGNETTE_MAX * fovBoost / FOV_BOOST;
    }

    /**
     * A car standing on the drawn surface: the surface height (road, kerb or ground) is read under each of the four
     * tyres, the car pitches and rolls to the planes through them and rises until no tyre is under the surface. Read
     * at the car's centre alone (the first version), the tyres sank into the asphalt, which is drawn above the
     * ground, and deeper into kerbs.
     */
    private void orient(com.badlogic.gdx.math.Matrix4 m, int id, float simX, float simY, float headingRad) {
        float x = simX * U, z = -simY * U;
        float fx = MathUtils.cos(headingRad), fz = -MathUtils.sin(headingRad);
        float rx = -fz, rz = fx;   // the model's +x side
        int seg = segHint[id] = surface.nearest(segHint[id], x, z);
        float fl = contact(seg, x, z, fx, fz, rx, rz, AXLE_FRONT, -TRACK_FRONT);
        float fr = contact(seg, x, z, fx, fz, rx, rz, AXLE_FRONT, TRACK_FRONT);
        float rl = contact(seg, x, z, fx, fz, rx, rz, AXLE_REAR, -TRACK_REAR);
        float rr = contact(seg, x, z, fx, fz, rx, rz, AXLE_REAR, TRACK_REAR);
        float wheelbase = AXLE_FRONT - AXLE_REAR;
        float pitchSlope = ((fl + fr) - (rl + rr)) / (2 * wheelbase);
        float rollSlope = ((fr - fl) / (2 * TRACK_FRONT) + (rr - rl) / (2 * TRACK_REAR)) / 2;
        // the plane through the four tyres' mean, at the car's centre, then up until every tyre is on or above
        float centre = (fl + fr + rl + rr) / 4 - pitchSlope * (AXLE_FRONT + AXLE_REAR) / 2;
        float raise = 0;
        raise = Math.max(raise, fl - plane(centre, pitchSlope, rollSlope, AXLE_FRONT, -TRACK_FRONT));
        raise = Math.max(raise, fr - plane(centre, pitchSlope, rollSlope, AXLE_FRONT, TRACK_FRONT));
        raise = Math.max(raise, rl - plane(centre, pitchSlope, rollSlope, AXLE_REAR, -TRACK_REAR));
        raise = Math.max(raise, rr - plane(centre, pitchSlope, rollSlope, AXLE_REAR, TRACK_REAR));
        // the floor between the axles clears the road too: over a crest the tyres alone let the middle sink into it
        for (float along : FLOOR_POINTS) {
            float h = contact(seg, x, z, fx, fz, rx, rz, along, 0) - FLOOR_CLEAR;
            raise = Math.max(raise, h - plane(centre, pitchSlope, rollSlope, along, 0));
        }
        float pitch = (float) Math.atan(pitchSlope) * MathUtils.radiansToDegrees;
        float roll = (float) Math.atan(rollSlope) * MathUtils.radiansToDegrees;
        // the body follows the ground through a short low-pass, like suspension: a kerb strike (a few degrees of roll in
        // one frame) eases in instead of jolting the car and its onboard camera; a long gap snaps
        long now = System.nanoTime();
        float dt = poseTime[id] == 0 ? 1f : (now - poseTime[id]) / 1e9f;
        poseTime[id] = now;
        if (!posed[id] || dt > POSE_SNAP_SECONDS) {
            pitchShown[id] = pitch;
            rollShown[id] = roll;
            heaveShown[id] = centre + raise;
            raiseShown[id] = raise;
        } else {
            float k = 1f - (float) Math.exp(-SUSPENSION_RATE * dt);
            pitchShown[id] += (pitch - pitchShown[id]) * k;
            rollShown[id] += (roll - rollShown[id]) * k;
            // the tyres' plane follows the road exactly (smoothed, the car lagged behind a falling road at speed and
            // floated, skid marks too); only the floor-clearance lift is smoothed, as it jumps between sample points
            raiseShown[id] += (raise - raiseShown[id]) * k;
            heaveShown[id] = centre + Math.max(raiseShown[id], raise * 0.5f);
        }
        posed[id] = true;
        carBase[id] = heaveShown[id];
        carX[id] = simX;
        carY[id] = simY;
        m.setToTranslation(x, heaveShown[id], z).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90);
        m.rotate(Vector3.X, pitchShown[id]).rotate(Vector3.Z, rollShown[id]);
        m.scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
    }

    /** Points along the car's middle (model units x scale) whose floor must clear the road, and the floor's height. */
    private static final float[] FLOOR_POINTS = {0.62f * CAR_SCALE, 0.25f * CAR_SCALE, 0f, -0.25f * CAR_SCALE, -0.55f * CAR_SCALE};
    private static final float FLOOR_CLEAR = 0.016f * CAR_SCALE;

    /** Suspension: the body's pitch, roll and height follow the ground at this rate (1/s). */
    private static final float SUSPENSION_RATE = 12f, POSE_SNAP_SECONDS = 0.5f;
    private final boolean[] posed = new boolean[MAX];
    private final long[] poseTime = new long[MAX];
    private final float[] pitchShown = new float[MAX], rollShown = new float[MAX], heaveShown = new float[MAX], raiseShown = new float[MAX];
    private final float[] carBase = new float[MAX], carX = new float[MAX], carY = new float[MAX];

    private float contact(int seg, float x, float z, float fx, float fz, float rx, float rz, float along, float side) {
        float px = x + fx * along + rx * side, pz = z + fz * along + rz * side;
        // each point on its own nearest segment (a tyre past the end of the centre's segment read a clamped height
        // there, which jumped as the car crossed onto the next segment: the car shook)
        return surface.height(surface.nearest(seg, px, pz), px, pz);
    }

    private static float plane(float centre, float pitchSlope, float rollSlope, float along, float side) {
        return centre + pitchSlope * along + rollSlope * side;
    }

    private void attach(ModelInstance part, ModelInstance car, float x, float y, float z) {
        part.transform.set(car.transform).translate(x, y, z);
        frame.add(part);
    }

    public void placeGhost(float simX, float simY, float headingRad) {
        if (ghost == null) {
            Model m = models.file(evogen.client.services.AssetPaths.CAR_MODEL);
            if (m == null) m = models.file(CAR);
            if (m != null) {
                ghost = new ModelInstance(m);
                for (Material mat : ghost.materials) {
                    mat.remove(com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute.Diffuse);
                    mat.set(ColorAttribute.createDiffuse(Palette.DIAGNOSTIC), ColorAttribute.createEmissive(Palette.DIAGNOSTIC),
                            new BlendingAttribute(0.3f));
                }
            } else {
                ghost = new ModelInstance(models.box("race-ghost", 0.7f, 0.35f, 1.4f, Models.translucent(Palette.DIAGNOSTIC, 0.3f)));
            }
        }
        ghost.transform.setToTranslation(simX * U, TrackDressing.Y_ROAD + 0.01f + terrain.atSim(simX, simY), -simY * U).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90)
                .scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
        frame.add(ghost);
    }

    private ModelInstance timeTrialGhost;
    private static final float TT_GHOST_ALPHA = 0.35f;

    /** The time-trial ghost: a translucent silver car (pink stays reserved for the F4 network ghost). */
    public void placeTimeTrialGhost(float simX, float simY, float headingRad) {
        if (timeTrialGhost == null) {
            Model m = models.file(evogen.client.services.AssetPaths.CAR_MODEL);
            if (m == null) m = models.file(CAR);
            if (m != null) {
                timeTrialGhost = new ModelInstance(m);
                for (Material mat : timeTrialGhost.materials) {
                    mat.remove(com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute.Diffuse);
                    mat.set(ColorAttribute.createDiffuse(Palette.SILVER), new BlendingAttribute(TT_GHOST_ALPHA));
                }
            } else {
                timeTrialGhost = new ModelInstance(models.box("race-tt-ghost", 0.7f, 0.35f, 1.4f,
                        Models.translucent(Palette.SILVER, TT_GHOST_ALPHA)));
            }
        }
        timeTrialGhost.transform.setToTranslation(simX * U, TrackDressing.Y_ROAD + 0.012f + terrain.atSim(simX, simY), -simY * U).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90)
                .scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
        frame.add(timeTrialGhost);
    }

    public void showCheckpoint(int cp, float pulse) {
        ((BlendingAttribute) checkpointRing.materials.get(0).get(BlendingAttribute.Type)).opacity = CP_RING_MIN + CP_RING_PULSE * pulse;
        float d = track.cpRadius * 2 * U;
        checkpointRing.transform.setToTranslation(track.cpX[cp] * U, 0.06f + terrain.atSim(track.cpX[cp], track.cpY[cp]), -track.cpY[cp] * U)
                .scale(d, 1, d);
        frame.add(checkpointRing);
    }

    public Shot shot() { return shot; }

    /** Cut (not glide) to the next chase shot: the look-back key swings the view half a turn. */
    public void snapCamera() { camPlaced = false; }

    private void cutTo(Shot s) {
        if (shot != s) camPlaced = false;
        shot = s;
        wideView = false;
    }

    public void follow(float simX, float simY, float headingRad, float delta) {
        follow(simX, simY, headingRad, delta, false);
    }

    /**
     * The chase camera; {@code close} rides low just behind the car instead of high and further back.
     * It is fixed to the car's position and smooths only its yaw: a camera that eased its world position fell
     * behind by speed x frame time, so uneven frame times (vsync on a 144 Hz panel at ~60 fps) shook the car in
     * the frame. From the paddock lane (the same shot) it glides in and locks on over {@link #LOCK_IN_SECONDS}; any other shot is a cut.
     */
    public void follow(float simX, float simY, float headingRad, float delta, boolean close) {
        cutTo(close ? Shot.CLOSE : Shot.CHASE);
        speedCues(delta);
        fov = (close ? CLOSE_FOV : CHASE_FOV) + fovBoost;
        float back = close ? CLOSE_BACK : CHASE_BACK, ahead = close ? CLOSE_LOOK_AHEAD : LOOK_AHEAD;
        float rate = close ? CLOSE_RATE : CAM_RATE;
        boolean continuing = camPlaced && yawLive;
        if (!continuing) {
            camYaw = headingRad;
            lockIn = camPlaced ? 0f : 1f;   // a hard cut is placed at once; from another shot it glides in
        } else {
            float d = headingRad - camYaw;
            d = (float) Math.atan2(Math.sin(d), Math.cos(d));
            camYaw += d * (1f - (float) Math.exp(-rate * YAW_RATE_FACTOR * delta));
        }
        float fx = MathUtils.cos(camYaw), fz = -MathUtils.sin(camYaw);
        float ground = terrain.atSim(simX, simY);
        tmp.set(simX * U - fx * back, ground + (close ? CLOSE_UP : CHASE_UP), -simY * U - fz * back);
        tmp.y = Math.max(tmp.y, terrain.at(tmp.x, tmp.z) + CAM_CLEARANCE);   // over a crest behind the car
        tmp2.set(simX * U + fx * ahead, close ? 0.7f : 0.5f, -simY * U + fz * ahead);
        tmp2.y += (ground + terrain.at(tmp2.x, tmp2.z)) / 2;
        glide(delta, rate);
        lockIn = Math.min(1f, lockIn + delta / LOCK_IN_SECONDS);
        float w = lockIn * lockIn * (3f - 2f * lockIn);
        camPos.lerp(tmp, w);
        camLook.lerp(tmp2, w);
        yawLive = true;
    }

    /**
     * The driver's-eye camera of car {@code id}: the eye and the look point are fixed in the car's frame (its height,
     * pitch and roll from {@link #orient}, already smoothed like suspension), only the yaw is smoothed here. Placed
     * from the bare ground instead, the eye stayed level while the car pitched on a hill, and the halo bar crossed
     * the middle of the view.
     */
    public void cockpit(int id, float simX, float simY, float headingRad, float delta) {
        boolean continuing = shot == Shot.COCKPIT && camPlaced;
        cutTo(Shot.COCKPIT);
        yawLive = false;
        speedCues(delta);
        fov = COCKPIT_FOV + fovBoost;
        if (!continuing) {
            camYaw = headingRad;
        } else {
            float d = (float) Math.atan2(Math.sin(headingRad - camYaw), Math.cos(headingRad - camYaw));
            camYaw += d * (1f - (float) Math.exp(-COCKPIT_YAW_RATE * delta));
        }
        float x = simX * U, z = -simY * U;
        float base = posed[id] ? carBase[id] : terrain.at(x, z) + TrackDressing.Y_ROAD;
        float pitch = posed[id] ? pitchShown[id] : 0f, roll = posed[id] ? rollShown[id] : 0f;
        eyeFrame.setToTranslation(x, base, z).rotate(Vector3.Y, camYaw * MathUtils.radiansToDegrees - 90)
                .rotate(Vector3.X, pitch).rotate(Vector3.Z, roll);
        camPos.set(0, EYE_UP, -EYE_FORWARD).mul(eyeFrame);       // the model's nose is -z
        camLook.set(0, COCKPIT_LOOK_Y, -COCKPIT_LOOK).mul(eyeFrame);
        camPlaced = true;
    }

    /** The cockpit camera of the car placed nearest (sim) (x, y): for callers that follow a position, not a car id. */
    public void cockpit(float simX, float simY, float headingRad, float delta) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < MAX; i++) {
            if (!posed[i]) continue;
            float d = (carX[i] - simX) * (carX[i] - simX) + (carY[i] - simY) * (carY[i] - simY);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        if (best >= 0) cockpit(best, simX, simY, headingRad, delta);
    }

    private final com.badlogic.gdx.math.Matrix4 eyeFrame = new com.badlogic.gdx.math.Matrix4();

    private void speedCues(float delta) {
        float s = MathUtils.clamp((camSpeed - SPEED_FROM) / (1f - SPEED_FROM), 0f, 1f);
        float target = FOV_BOOST * s * s * (3f - 2f * s);
        fovBoost += (target - fovBoost) * (1f - (float) Math.exp(-FOV_RATE * delta));
        float shake = SHAKE_AMP * MathUtils.clamp((camSpeed - SHAKE_FROM) / (1f - SHAKE_FROM), 0f, 1f);
        shakePhase += delta;
        shakeX = shake * MathUtils.sin(shakePhase * SHAKE_FREQ_X);
        shakeY = shake * MathUtils.sin(shakePhase * SHAKE_FREQ_Y + 1.3f);
    }

    /**
     * A car in its garage or the pit lane: the camera rides in the middle of the lane behind it, looking along
     * the road (a chase camera behind a car facing out of its garage would sit inside the building).
     */
    public void followInPaddock(float simX, float simY, float delta) {
        yawLive = false;
        cutTo(Shot.CHASE);
        fov = CHASE_FOV;
        float deg = roadDegAt(Math.round(simX), Math.round(simY));
        float ux = MathUtils.cosDeg(deg), uy = MathUtils.sinDeg(deg);
        // from the garages towards the road: minus the paddock side's left normal
        float nx = uy * track.paddockSide, ny = -ux * track.paddockSide;
        float toLane = Math.max(0f, distanceFromRoad(simX, simY) - Paddock.LANE / 2f);
        float cx = simX + nx * toLane - ux * CHASE_BACK / U, cy = simY + ny * toLane - uy * CHASE_BACK / U;
        float ground = terrain.atSim(simX, simY);
        tmp.set(cx * U, CHASE_UP + ground, -cy * U);
        tmp2.set((simX + ux * LOOK_AHEAD / U) * U, 0.5f + ground, -(simY + uy * LOOK_AHEAD / U) * U);
        glide(delta, CAM_RATE);
    }

    /** How far past the road edge (px) a point is. */
    private float distanceFromRoad(float simX, float simY) {
        int seg = track.nearestSegment(Math.round(simX), Math.round(simY));
        long d2 = Track.distSqToSegment(Math.round(simX), Math.round(simY), track.xs[seg], track.ys[seg],
                track.xs[(seg + 1) % track.xs.length], track.ys[(seg + 1) % track.ys.length]);
        return (float) Math.sqrt(d2) - track.halfWidth;
    }

    public void tv(float simX, float simY, float headingRad, float delta) {
        yawLive = false;
        if (tvCount == 0) {
            follow(simX, simY, headingRad, delta);
            return;
        }
        cutTo(Shot.TV);
        float cx = simX * U, cz = -simY * U;
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int k = 0; k < tvCount; k++) {
            float d = (float) Math.hypot(tvCams[k * 3] - cx, tvCams[k * 3 + 2] - cz);
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        if (tvCurrent >= 0 && tvCurrent < tvCount && best != tvCurrent) {
            float cur = (float) Math.hypot(tvCams[tvCurrent * 3] - cx, tvCams[tvCurrent * 3 + 2] - cz);
            if (cur < bestD * TV_SWITCH) best = tvCurrent;
        }
        if (best != tvCurrent) camPlaced = false;
        tvCurrent = best;
        float lead = 0.8f;
        tmp.set(tvCams[best * 3], tvCams[best * 3 + 1], tvCams[best * 3 + 2]);
        tmp2.set(cx + MathUtils.cos(headingRad) * lead, 0.35f + terrain.at(cx, cz), cz - MathUtils.sin(headingRad) * lead);
        float dist = tmp.dst(tmp2);
        fov = MathUtils.clamp(2 * MathUtils.atan2(TV_FRAME / 2, dist) * MathUtils.radiansToDegrees, TV_FOV_MIN, TV_FOV_MAX);
        if (!camPlaced) {
            camPos.set(tmp);
            camLook.set(tmp2);
            camPlaced = true;
        } else {
            camPos.set(tmp);
            camLook.lerp(tmp2, 1f - (float) Math.exp(-TV_LOOK_RATE * delta));
        }
    }

    public void gridShot(float t) {
        yawLive = false;
        cutTo(Shot.GRID);
        fov = GRID_FOV;
        float gx = 0, gy = 0;
        for (int i = 0; i < track.startX.length; i++) {
            gx += track.startX[i];
            gy += track.startY[i];
        }
        gx = gx / track.startX.length * U;
        float gz = -gy / track.startY.length * U;
        float h = track.startHeading / 65536f * MathUtils.PI2;
        float fx = MathUtils.cos(h), fz = -MathUtils.sin(h);
        float up = GRID_UP - GRID_DROP * MathUtils.clamp(t, 0, 1);
        float ground = terrain.at(gx, gz);
        camPos.set(gx - fx * GRID_BACK, up + ground, gz - fz * GRID_BACK);
        camLook.set(gx + fx * GRID_LOOK, ground, gz + fz * GRID_LOOK);
        camPlaced = true;
    }

    public void overview() {
        yawLive = false;
        cutTo(Shot.GRID);
        wideView = true;
        fov = CHASE_FOV;
        float ww = track.worldW * U, wh = track.worldH * U;
        camPos.set(ww / 2, Math.max(ww, wh) * 0.75f, wh * 0.35f);
        camLook.set(ww / 2, 0, -wh / 2);
        camPlaced = true;
    }

    private void glide(float delta, float rate) {
        if (!camPlaced) {
            camPos.set(tmp);
            camLook.set(tmp2);
            camPlaced = true;
        } else {
            float k = 1f - (float) Math.exp(-rate * delta);
            camPos.lerp(tmp, k);
            camLook.lerp(tmp2, k);
        }
    }

    public void render(float shakeX, float shakeY) {
        scene.camera.position.set(camPos).add(shakeX * 0.02f, shakeY * 0.02f, 0);
        if (shot == Shot.CHASE || shot == Shot.CLOSE) scene.camera.position.add(this.shakeX, this.shakeY, 0);
        if (shot == Shot.COCKPIT) scene.camera.position.add(this.shakeX * COCKPIT_SHAKE, this.shakeY * COCKPIT_SHAKE, 0);
        scene.camera.near = shot == Shot.COCKPIT ? COCKPIT_NEAR : DEFAULT_NEAR;
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(camLook);
        scene.camera.fieldOfView = fov;
        scene.camera.far = wideView ? OVERVIEW_FAR : FOG_FAR;
        scene.camera.update();
        scene.environment.set(fog);
        for (int k = 0; lighting.floodlights() && k + 2 < towerHeads.length; k += 3) {
            float hx = towerHeads[k], hy = towerHeads[k + 1], hz = towerHeads[k + 2];
            float dx = scene.camera.position.x - hx, dy = scene.camera.position.y - hy, dz = scene.camera.position.z - hz;
            float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d >= GLOW_RANGE || d < GLOW_PULL * 2) continue;
            float fade = MathUtils.clamp((GLOW_RANGE - d) / (GLOW_RANGE - GLOW_FADE_FROM), 0f, 1f);
            float pull = GLOW_PULL / d;
            fx.lampGlow(hx + dx * pull, hy + dy * pull, hz + dz * pull, HEAD_GLOW, LAMP_WARM, HEAD_GLOW_ALPHA * fade);
        }
        fx.flush(scene.camera);
        frame.addAll(world);
        scene.render(frame, casters, fx.overlay(), camLook);
        frame.clear();
        casters.clear();
        fx.endFrame();
        camSpeed = 0;
    }

    @Override
    public void dispose() {
        scene.setSky(null);
        scene.camera.fieldOfView = CHASE_FOV;
        scene.camera.far = OVERVIEW_FAR;
        scene.environment.remove(ColorAttribute.Fog);
        scene.camera.update();
        fx.dispose();
        for (Model m : owned) m.dispose();
        owned.clear();
        textures.dispose();
    }
}
