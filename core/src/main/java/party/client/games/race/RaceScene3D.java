package party.client.games.race;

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
import party.client.services.Palette;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.common.game.race.Track;

/**
 * Neon Race in 3D, dressed as an F1 night race: grass, asphalt with edge lines, kerbs, gravel traps,
 * LED-lined barriers and floodlight towers (TrackDressing), Kenney racing-kit scenery, and race cars
 * repainted in the seat colour with brake lights and a DRS flap. Three camera shots: the chase cam,
 * fixed trackside TV cameras with hard cuts, and an overhead start-grid shot. The simulation is
 * untouched: sim pixels map to the floor plane through Scene3D.UNIT.
 */
public final class RaceScene3D implements Disposable {
    private static final float U = Scene3D.UNIT;
    private static final Color CHECKPOINT = Palette.VIOLET;
    private static final String CAR = "models/race/raceCarWhite.obj";
    private static final float CAR_SCALE = 1.05f;
    private static final float CHASE_BACK = 6.5f, CHASE_UP = 3.2f, LOOK_AHEAD = 4f, CAM_RATE = 6f;
    private static final float CHASE_FOV = 50f;
    private static final int TREES = 60;
    private static final float LAMP_OFF = 2.4f;
    // floodlight towers and TV cameras along the lap
    private static final int TOWERS = 9;
    private static final float TOWER_H = 8f, TOWER_PAST_WALL = 2.6f, POOL_R = 7f;
    private static final float TV_SPACING = 14f, TV_PAST_WALL = 3.2f, TV_H = 4f, TV_SWITCH = 1.3f;
    private static final float TV_LOOK_RATE = 9f, TV_FOV_MIN = 9f, TV_FOV_MAX = 36f, TV_FRAME = 4.2f;
    private static final float GRID_UP = 14f, GRID_DROP = 4f, GRID_BACK = 7f, GRID_FOV = 42f, GRID_LOOK = 0.5f;
    // car lights, in the car model's own coordinates (it faces -z, rear at +z)
    private static final float BRAKE_Y = 0.16f, BRAKE_Z = 0.67f, WING_LIGHT_Y = 0.32f, WING_Z = 0.69f;
    private static final float DRS_Y = 0.405f, DRS_Z = 0.66f;
    private static final Color BRAKE_ON = new Color(1f, 0.08f, 0.06f, 1f), BRAKE_OFF = Color.valueOf("3A0B0B");
    private static final Color DRS_GREEN = Color.valueOf("38F07A");

    public enum Shot { CHASE, TV, GRID }

    private final Track track;
    private final Scene3D scene;
    private final Models models;
    private final CircuitGeometry geo;
    private final RaceTextures textures;
    private final Array<Model> owned = new Array<>();
    private final Array<ModelInstance> world = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    private final ModelInstance[] cars = new ModelInstance[4];
    private final ModelInstance[] brakeLight = new ModelInstance[4], wingLight = new ModelInstance[4];
    private final ModelInstance[] brakeOff = new ModelInstance[4], wingOff = new ModelInstance[4];
    private final ModelInstance[] halo = new ModelInstance[4], drsFlap = new ModelInstance[4];
    private ModelInstance ghost;
    private ModelInstance checkpointRing;
    /** TV camera positions (x, y, z per camera). */
    private float[] tvCams = new float[0];
    private int tvCount, tvCurrent = -1;
    private final Vector3 camPos = new Vector3(), camLook = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private boolean camPlaced;
    private Shot shot = Shot.CHASE;
    private float fov = CHASE_FOV;

    public RaceScene3D(Track track, Scene3D scene, Models models) {
        this.track = track;
        this.scene = scene;
        this.models = models;
        this.geo = new CircuitGeometry(track);
        this.textures = new RaceTextures();
        build();
    }

    // =====================================================================================
    // Building the circuit
    // =====================================================================================

    private void build() {
        float hw = geo.hw;
        TrackDressing dressing = new TrackDressing(geo, textures);
        float[] towers = placeTowers(dressing);
        placeTvCameras(dressing, towers);
        Model surfaces = dressing.build(track.worldW * U, track.worldH * U, pools(towers));
        owned.add(surfaces);
        world.add(new ModelInstance(surfaces));
        buildTowers(towers);
        buildFinish(hw);
        buildCheckpoints(hw);
        buildScenery(hw, towers);
        checkpointRing = new ModelInstance(models.cylinder("race-cp-ring", 1, 0.05f, 1, 32,
                Models.translucent(Palette.GOLD, 0.35f)));
        buildCarLights();
    }

    /**
     * Floodlight towers spread evenly along the lap, on the outside of the bend where possible, a
     * little past the barrier. Returns (x, z, facingVertex) triples.
     */
    private float[] placeTowers(TrackDressing d) {
        float[] out = new float[TOWERS * 3];
        int count = 0;
        for (int k = 0; k < TOWERS; k++) {
            int i = vertexAtDistance((k + 0.5f) / TOWERS * geo.length);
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

    /** Where each tower's light lands: the road in front of it. */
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
        Model lamps = models.box("race-tower-lamps", 2.3f, 1.05f, 0.06f, Models.glow(Color.valueOf("FFF6DC")));
        for (int k = 0; k < towers.length; k += 3) {
            float x = towers[k], z = towers[k + 1];
            int i = (int) towers[k + 2];
            float deg = MathUtils.atan2(-(geo.z[i] - z), geo.x[i] - x) * MathUtils.radiansToDegrees + 90;
            ModelInstance p = new ModelInstance(pole);
            p.transform.setToTranslation(x, TOWER_H / 2, z);
            world.add(p);
            ModelInstance f = new ModelInstance(frameBox);
            f.transform.setToTranslation(x, TOWER_H, z).rotate(Vector3.Y, deg).rotate(Vector3.X, -25);
            world.add(f);
            ModelInstance l = new ModelInstance(lamps);
            l.transform.set(f.transform).translate(0, 0, -0.2f);
            world.add(l);
        }
    }

    /** TV cameras every TV_SPACING along the lap, outside the wall, away from the towers. */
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

    /** Points as (x, z, extra) triples. */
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

    /** Direction (degrees, 3D) of the road segment nearest to a sim point. */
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
        // a lit gantry over the line
        Model gantry = models.file("models/race/overheadLights.obj");
        if (gantry != null) {
            ModelInstance g = new ModelInstance(gantry);
            g.transform.setToTranslation(cx + vx * (hw + 0.6f), 0, cz + vz * (hw + 0.6f)).rotate(Vector3.Y, deg + 90).scale(hw * 1.75f, 3.2f, 3.2f);
            world.add(g);
        }
    }

    private void buildCheckpoints(float hw) {
        Model pillar = models.cylinder("race-cp-pillar", 0.25f, 1.6f, 0.25f, 10, Models.glow(CHECKPOINT));
        for (int c = 1; c < track.checkpointCount(); c++) {
            float deg = roadDegAt(track.cpX[c], track.cpY[c]);
            float cx = track.cpX[c] * U, cz = -track.cpY[c] * U;
            float vx = MathUtils.sinDeg(deg), vz = MathUtils.cosDeg(deg); // across the road
            for (int side = -1; side <= 1; side += 2) {
                ModelInstance p = new ModelInstance(pillar);
                p.transform.setToTranslation(cx + vx * side * (hw + 0.4f), 0.8f, cz + vz * side * (hw + 0.4f));
                world.add(p);
            }
        }
    }

    /** Grandstands and lights along the start straight, trees anywhere the road is not. */
    private void buildScenery(float hw, float[] towers) {
        Random r = new Random(track.name.hashCode()); // the same layout every time for this track
        float deg = roadDegAt(track.cpX[0], track.cpY[0]);
        float ux = MathUtils.cosDeg(deg), uz = -MathUtils.sinDeg(deg), vx = -uz, vz = ux;
        float cx = track.cpX[0] * U, cz = -track.cpY[0] * U;
        Model stand = models.file("models/race/grandStandCovered.obj");
        if (stand != null) {
            for (int k = -2; k <= 1; k++) {
                ModelInstance s = new ModelInstance(stand);
                s.transform.setToTranslation(cx + ux * k * 3.2f + vx * (hw + 7f), 0, cz + uz * k * 3.2f + vz * (hw + 7f))
                        .rotate(Vector3.Y, deg + 180).scale(3, 3, 3);
                if (footprintClear(s, hw + 1f)) world.add(s);
            }
        }
        Model lamp = models.file("models/race/lightPostLarge.obj");
        Model tree = models.file("models/race/treeLarge.obj");
        Model small = models.file("models/race/treeSmall.obj");
        int n = track.xs.length;
        if (lamp != null) {
            for (int i = 0; i < n; i += 3) {
                int j = (i + 1) % n;
                float ax = track.xs[i] * U, az = -track.ys[i] * U, bx = track.xs[j] * U, bz = -track.ys[j] * U;
                float len = (float) Math.hypot(bx - ax, bz - az);
                float nx = -(bz - az) / len, nz = (bx - ax) / len;
                // just outside the barrier, and never between a TV camera and the road
                float lx = (ax + bx) / 2 + nx * (hw + LAMP_OFF), lz = (az + bz) / 2 + nz * (hw + LAMP_OFF);
                if (!geo.clearOfRoad(lx, lz, hw + LAMP_OFF - 0.3f) || nearCamera(lx, lz, 5f) || nearAny(towers, lx, lz, 2f)) continue;
                ModelInstance l = new ModelInstance(lamp);
                l.transform.setToTranslation(lx, 0, lz).scale(3.5f, 3.5f, 3.5f);
                world.add(l);
            }
        }
        Model treeFallback = models.cone("race-tree", 1.4f, 3f, 1.4f, 7, Models.plain(Color.valueOf("1F5A3A")));
        float ww = track.worldW * U, wh = track.worldH * U;
        for (int t = 0, tries = 0; t < TREES && tries < TREES * 20; tries++) {
            float x = r.nextFloat() * ww, z = -r.nextFloat() * wh;
            if (!geo.clearOfRoad(x, z, hw + 4f) || nearCamera(x, z, 4f) || nearAny(towers, x, z, 2.5f)) continue;
            Model m = tree != null ? (r.nextBoolean() || small == null ? tree : small) : treeFallback;
            ModelInstance inst = new ModelInstance(m);
            float s = tree != null ? 2.2f + r.nextFloat() * 1.5f : 1f;
            inst.transform.setToTranslation(x, tree != null ? 0 : 1.5f, z).rotate(Vector3.Y, r.nextFloat() * 360).scale(s, s, s);
            world.add(inst);
            t++;
        }
    }

    /** The grandstand model spans x -1..0, z 0..1: every corner of it must be off the road. */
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
        Model flap = models.box("race-drs-flap", 0.64f, 0.03f, 0.08f, Models.glow(DRS_GREEN));
        for (int i = 0; i < cars.length; i++) {
            brakeLight[i] = new ModelInstance(on);
            brakeOff[i] = new ModelInstance(off);
            wingLight[i] = new ModelInstance(wingOn);
            wingOff[i] = new ModelInstance(wingDark);
            halo[i] = new ModelInstance(glowBall);
            drsFlap[i] = new ModelInstance(flap);
        }
    }

    // =====================================================================================
    // Cars
    // =====================================================================================

    private ModelInstance car(int id, int colorIdx) {
        if (cars[id] != null) return cars[id];
        Model m = models.file(CAR);
        ModelInstance inst;
        if (m != null) {
            inst = new ModelInstance(m);
            for (Material mat : inst.materials) {
                // the white car's body paint is the "grey" material: repaint it in the seat colour
                if (mat.id.equals("grey")) mat.set(ColorAttribute.createDiffuse(Palette.player(colorIdx)));
            }
        } else {
            inst = new ModelInstance(models.box("race-car-" + colorIdx, 0.7f, 0.35f, 1.4f, Models.plain(Palette.player(colorIdx))));
        }
        cars[id] = inst;
        return inst;
    }

    /**
     * Places a car: sim pixels and heading in radians (0 = east, counter-clockwise). braking lights
     * the rear red; drsOpen shows the open flap as a green bar on the rear wing.
     */
    public void placeCar(int id, int colorIdx, float simX, float simY, float headingRad, boolean braking, boolean drsOpen) {
        ModelInstance c = car(id, colorIdx);
        // the kit's cars face -z; sim heading 0 points along +x
        c.transform.setToTranslation(simX * U, 0, -simY * U).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90)
                .scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
        frame.add(c);
        attach(braking ? brakeLight[id] : brakeOff[id], c, 0, BRAKE_Y, BRAKE_Z);
        attach(braking ? wingLight[id] : wingOff[id], c, 0, WING_LIGHT_Y, WING_Z);
        if (braking) attach(halo[id], c, 0, BRAKE_Y, BRAKE_Z + 0.05f);
        if (drsOpen) attach(drsFlap[id], c, 0, DRS_Y, DRS_Z);
    }

    private void attach(ModelInstance part, ModelInstance car, float x, float y, float z) {
        part.transform.set(car.transform).translate(x, y, z);
        frame.add(part);
    }

    /** F4: where the server last put my car, as a see-through pink car. */
    public void placeGhost(float simX, float simY, float headingRad) {
        if (ghost == null) {
            Model m = models.file(CAR);
            if (m != null) {
                ghost = new ModelInstance(m);
                for (Material mat : ghost.materials) {
                    mat.set(ColorAttribute.createDiffuse(Palette.DIAGNOSTIC), ColorAttribute.createEmissive(Palette.DIAGNOSTIC),
                            new BlendingAttribute(0.3f));
                }
            } else {
                ghost = new ModelInstance(models.box("race-ghost", 0.7f, 0.35f, 1.4f, Models.translucent(Palette.DIAGNOSTIC, 0.3f)));
            }
        }
        ghost.transform.setToTranslation(simX * U, 0.01f, -simY * U).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90)
                .scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
        frame.add(ghost);
    }

    public void showCheckpoint(int cp, float pulse) {
        ((BlendingAttribute) checkpointRing.materials.get(0).get(BlendingAttribute.Type)).opacity = 0.2f + 0.25f * pulse;
        float d = track.cpRadius * 2 * U;
        checkpointRing.transform.setToTranslation(track.cpX[cp] * U, 0.06f, -track.cpY[cp] * U).scale(d, 1, d);
        frame.add(checkpointRing);
    }

    // =====================================================================================
    // Cameras
    // =====================================================================================

    public Shot shot() { return shot; }

    /** A change of shot is a hard cut: no glide from the old camera to the new one. */
    private void cutTo(Shot s) {
        if (shot != s) camPlaced = false;
        shot = s;
    }

    /** Chase camera behind the followed car (sim pixels), smoothed. */
    public void follow(float simX, float simY, float headingRad, float delta) {
        cutTo(Shot.CHASE);
        fov = CHASE_FOV;
        float fx = MathUtils.cos(headingRad), fz = -MathUtils.sin(headingRad);
        tmp.set(simX * U - fx * CHASE_BACK, CHASE_UP, -simY * U - fz * CHASE_BACK);
        tmp2.set(simX * U + fx * LOOK_AHEAD, 0.5f, -simY * U + fz * LOOK_AHEAD);
        glide(delta, CAM_RATE);
    }

    /**
     * Broadcast camera: the trackside camera nearest the car, fixed in place, panning and zooming to
     * keep the car framed. A new camera is only taken when it is clearly nearer (no flicker).
     */
    public void tv(float simX, float simY, float headingRad, float delta) {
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
        if (best != tvCurrent) camPlaced = false; // hard cut to the new camera
        tvCurrent = best;
        float lead = 0.8f;
        tmp.set(tvCams[best * 3], tvCams[best * 3 + 1], tvCams[best * 3 + 2]);
        tmp2.set(cx + MathUtils.cos(headingRad) * lead, 0.35f, cz - MathUtils.sin(headingRad) * lead);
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

    /** High over the start grid looking down the straight, slowly craning down; t = 0..1 of the shot. */
    public void gridShot(float t) {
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
        camPos.set(gx - fx * GRID_BACK, up, gz - fz * GRID_BACK);
        camLook.set(gx + fx * GRID_LOOK, 0, gz + fz * GRID_LOOK);
        camPlaced = true;
    }

    /** No car to follow: look down on the whole circuit at an angle. */
    public void overview() {
        cutTo(Shot.GRID);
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
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(camLook);
        scene.camera.fieldOfView = fov;
        scene.camera.update();
        frame.addAll(world);
        scene.render(frame, camLook);
        frame.clear();
    }

    /** The shared camera goes back to its default lens for the next game. */
    @Override
    public void dispose() {
        scene.camera.fieldOfView = CHASE_FOV;
        scene.camera.update();
        for (Model m : owned) m.dispose();
        owned.clear();
        textures.dispose();
    }
}
