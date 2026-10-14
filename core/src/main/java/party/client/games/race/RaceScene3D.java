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
import java.util.Random;
import party.client.services.Palette;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.common.game.race.Track;

/**
 * Neon Race in 3D: the circuit is built once from the track polyline (asphalt, neon rails, dashes,
 * a chequered finish, checkpoint posts) and dressed with Kenney racing-kit scenery. Cars are the
 * kit's race car with the body repainted in the seat colour. The simulation is untouched: sim
 * pixels map to the floor plane through Scene3D.UNIT.
 */
public final class RaceScene3D {
    private static final float U = Scene3D.UNIT;
    private static final Color GROUND = Color.valueOf("0B0A14");
    private static final Color ASPHALT = Color.valueOf("1C1A2B");
    private static final Color CHECKPOINT = Palette.VIOLET;
    private static final String CAR = "models/race/raceCarWhite.obj";
    private static final float CAR_SCALE = 1.05f;
    private static final float CHASE_BACK = 6.5f, CHASE_UP = 3.2f, LOOK_AHEAD = 4f, CAM_RATE = 6f;
    private static final int TREES = 60;

    private final Track track;
    private final Scene3D scene;
    private final Models models;
    private final Array<ModelInstance> world = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    private final ModelInstance[] cars = new ModelInstance[4];
    private ModelInstance ghost;
    private ModelInstance checkpointRing;
    private final Vector3 camPos = new Vector3(), camLook = new Vector3(), tmp = new Vector3(), tmp2 = new Vector3();
    private boolean camPlaced;

    public RaceScene3D(Track track, Scene3D scene, Models models) {
        this.track = track;
        this.scene = scene;
        this.models = models;
        build();
    }

    // =====================================================================================
    // Building the circuit
    // =====================================================================================

    private void build() {
        float ww = track.worldW * U, wh = track.worldH * U;
        ModelInstance ground = new ModelInstance(models.box("race-ground-" + track.name, ww + 40, 0.2f, wh + 40, Models.plain(GROUND)));
        ground.transform.setToTranslation(ww / 2, -0.1f, -wh / 2);
        world.add(ground);
        buildGrid(ww, wh);

        float hw = track.halfWidth * U;
        float[][] path = renderPath();
        world.add(new ModelInstance(models.custom("race-ribbons-" + track.name, mb -> buildRibbons(mb, path, hw))));
        Model dash = models.box("race-dash", 0.5f, 0.045f, 0.06f, Models.plain(new Color(1, 1, 1, 1).mul(0.45f)));
        float carry = 0.6f;
        for (int i = 0; i < path.length; i++) {
            float[] p0 = path[i], p1 = path[(i + 1) % path.length];
            float len = (float) Math.hypot(p1[0] - p0[0], p1[1] - p0[1]);
            float deg = MathUtils.atan2(-(p1[1] - p0[1]), p1[0] - p0[0]) * MathUtils.radiansToDegrees;
            float d = carry;
            for (; d < len; d += 1.4f) {
                ModelInstance m = new ModelInstance(dash);
                m.transform.setToTranslation(p0[0] + (p1[0] - p0[0]) * d / len, 0.03f, p0[1] + (p1[1] - p0[1]) * d / len).rotate(Vector3.Y, deg);
                world.add(m);
            }
            carry = d - len;
        }
        buildFinish(hw);
        buildCheckpoints(hw);
        buildScenery(hw);
        checkpointRing = new ModelInstance(models.cylinder("race-cp-ring", 1, 0.05f, 1, 32,
                Models.translucent(Palette.GOLD, 0.35f)));
    }

    /**
     * The centreline in world units (x, z), with long segments subdivided by a Catmull-Rom spline so
     * the drawn road has no hard corners. The F1 tracks are already smooth in the simulation.
     */
    private float[][] renderPath() {
        int n = track.xs.length;
        java.util.List<float[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            int i0 = (i - 1 + n) % n, i2 = (i + 1) % n, i3 = (i + 2) % n;
            float len = (float) Math.hypot(track.xs[i2] - track.xs[i], track.ys[i2] - track.ys[i]);
            int steps = Math.max(1, (int) (len / 30));
            for (int k = 0; k < steps; k++) {
                float t = k / (float) steps;
                out.add(new float[] {
                        catmull(track.xs[i0], track.xs[i], track.xs[i2], track.xs[i3], t) * U,
                        -catmull(track.ys[i0], track.ys[i], track.ys[i2], track.ys[i3], t) * U});
            }
        }
        return out.toArray(new float[0][]);
    }

    private static float catmull(float p0, float p1, float p2, float p3, float t) {
        return 0.5f * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t);
    }

    /** Road surface, neon rail walls on both edges, and a soft glow on the ground beside them. */
    private void buildRibbons(com.badlogic.gdx.graphics.g3d.utils.ModelBuilder mb, float[][] path, float hw) {
        int n = path.length;
        float[][] left = new float[n][], right = new float[n][];
        for (int i = 0; i < n; i++) {
            float[] prev = path[(i - 1 + n) % n], cur = path[i], next = path[(i + 1) % n];
            float dx = next[0] - prev[0], dz = next[1] - prev[1];
            float len = (float) Math.hypot(dx, dz);
            float nx = -dz / len, nz = dx / len; // left of the driving direction
            left[i] = new float[] {cur[0] + nx * hw, cur[1] + nz * hw, nx, nz};
            right[i] = new float[] {cur[0] - nx * hw, cur[1] - nz * hw, -nx, -nz};
        }
        // ModelBuilder ends a part when the next one starts: write each part completely in turn
        float h = 0.16f, g = 0.7f;
        var road = Models.part(mb, "road", Models.doubleSided(Models.plain(ASPHALT)));
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float[] l0 = left[i], l1 = left[j], r0 = right[i], r1 = right[j];
            road.rect(l0[0], 0.02f, l0[1], r0[0], 0.02f, r0[1], r1[0], 0.02f, r1[1], l1[0], 0.02f, l1[1], 0, 1, 0);
        }
        var rails = Models.part(mb, "rails", Models.doubleSided(Models.glow(Palette.NEON_CYAN)));
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            for (float[][] e : new float[][][] {{left[i], left[j]}, {right[i], right[j]}}) {
                float[] a0 = e[0], a1 = e[1];
                rails.rect(a0[0], 0.02f, a0[1], a1[0], 0.02f, a1[1], a1[0], h, a1[1], a0[0], h, a0[1], a0[2], 0, a0[3]);
            }
        }
        var glow = Models.part(mb, "glow", Models.doubleSided(Models.translucent(Palette.NEON_CYAN, 0.18f)));
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            for (float[][] e : new float[][][] {{left[i], left[j]}, {right[i], right[j]}}) {
                float[] a0 = e[0], a1 = e[1];
                glow.rect(a0[0], 0.015f, a0[1], a1[0], 0.015f, a1[1], a1[0] + a1[2] * g, 0.015f, a1[1] + a1[3] * g,
                        a0[0] + a0[2] * g, 0.015f, a0[1] + a0[3] * g, 0, 1, 0);
            }
        }
    }

    /** Faint glowing lines every 2 units, like the 2D version's grid. */
    private void buildGrid(float ww, float wh) {
        Model line = models.box("race-grid", 1, 0.01f, 0.03f, Models.translucent(Color.valueOf("2A2148"), 0.6f));
        for (float x = 0; x <= ww; x += 2) {
            ModelInstance l = new ModelInstance(line);
            l.transform.setToTranslation(x, 0.005f, -wh / 2).rotate(Vector3.Y, 90).scale(wh, 1, 1);
            world.add(l);
        }
        for (float z = 0; z <= wh; z += 2) {
            ModelInstance l = new ModelInstance(line);
            l.transform.setToTranslation(ww / 2, 0.005f, -z).scale(ww, 1, 1);
            world.add(l);
        }
    }

    /** Direction (degrees, 3D) of the road segment nearest to a sim point. */
    private float roadDegAt(int px, int py) {
        int n = track.xs.length, best = 0;
        long bestD = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long d = Track.distSqToSegment(px, py, track.xs[i], track.ys[i], track.xs[j], track.ys[j]);
            if (d < bestD) { bestD = d; best = i; }
        }
        int j = (best + 1) % n;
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
    private void buildScenery(float hw) {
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
            for (int i = 0; i < n; i += 2) {
                int j = (i + 1) % n;
                float ax = track.xs[i] * U, az = -track.ys[i] * U, bx = track.xs[j] * U, bz = -track.ys[j] * U;
                float len = (float) Math.hypot(bx - ax, bz - az);
                float nx = -(bz - az) / len, nz = (bx - ax) / len;
                ModelInstance l = new ModelInstance(lamp);
                l.transform.setToTranslation((ax + bx) / 2 + nx * (hw + 1.2f), 0, (az + bz) / 2 + nz * (hw + 1.2f)).scale(3.5f, 3.5f, 3.5f);
                if (clearOfRoad(tmp.set((ax + bx) / 2 + nx * (hw + 1.2f), 0, (az + bz) / 2 + nz * (hw + 1.2f)), hw + 0.6f)) world.add(l);
            }
        }
        Model treeFallback = models.cone("race-tree", 1.4f, 3f, 1.4f, 7, Models.plain(Color.valueOf("1F5A3A")));
        float ww = track.worldW * U, wh = track.worldH * U;
        for (int t = 0, tries = 0; t < TREES && tries < TREES * 20; tries++) {
            float x = r.nextFloat() * ww, z = -r.nextFloat() * wh;
            if (!clearOfRoad(tmp.set(x, 0, z), hw + 2.5f)) continue;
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
            if (!clearOfRoad(tmp2, margin)) return false;
        }
        return true;
    }

    private boolean clearOfRoad(Vector3 p, float margin) {
        int px = (int) (p.x / U), py = (int) (-p.z / U);
        long m = (long) (margin / U);
        int n = track.xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            if (Track.distSqToSegment(px, py, track.xs[i], track.ys[i], track.xs[j], track.ys[j]) < m * m) return false;
        }
        return true;
    }

    // =====================================================================================
    // Cars and camera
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

    /** Places a car: sim pixels and heading in radians (0 = east, counter-clockwise). */
    public void placeCar(int id, int colorIdx, float simX, float simY, float headingRad) {
        ModelInstance c = car(id, colorIdx);
        // the kit's cars face -z; sim heading 0 points along +x
        c.transform.setToTranslation(simX * U, 0, -simY * U).rotate(Vector3.Y, headingRad * MathUtils.radiansToDegrees - 90)
                .scale(CAR_SCALE, CAR_SCALE, CAR_SCALE);
        frame.add(c);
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

    /** Chase camera behind the followed car (sim pixels), smoothed. */
    public void follow(float simX, float simY, float headingRad, float delta) {
        float fx = MathUtils.cos(headingRad), fz = -MathUtils.sin(headingRad);
        tmp.set(simX * U - fx * CHASE_BACK, CHASE_UP, -simY * U - fz * CHASE_BACK);
        tmp2.set(simX * U + fx * LOOK_AHEAD, 0.5f, -simY * U + fz * LOOK_AHEAD);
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

    /** No car of my own: look down on the whole circuit at an angle. */
    public void overview() {
        float ww = track.worldW * U, wh = track.worldH * U;
        camPos.set(ww / 2, Math.max(ww, wh) * 0.75f, wh * 0.35f);
        camLook.set(ww / 2, 0, -wh / 2);
        camPlaced = true;
    }

    public void render(float shakeX, float shakeY) {
        scene.camera.position.set(camPos).add(shakeX * 0.02f, shakeY * 0.02f, 0);
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(camLook);
        scene.camera.update();
        frame.addAll(world);
        scene.render(frame, camLook);
        frame.clear();
    }
}
