package party.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import party.client.services.Palette;
import party.client.three.Models;

/**
 * Builds the night circuit's surfaces as one model: grass, textured asphalt, white edge lines,
 * red/white kerbs where the road bends, gravel traps outside the sharp corners, and a low barrier wall
 * with a cyan LED strip (the neon identity) further out. Corners are found from the render path's
 * curvature, so every track gets dressed without hand-placed data.
 */
final class TrackDressing {
    private static final long UV_ATTRS = VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal
            | VertexAttributes.Usage.TextureCoordinates;
    /** World units per texture repeat. */
    private static final float GRASS_TILE = 3f, ASPHALT_TILE = 4f, GRAVEL_TILE = 2f;
    private static final float GROUND_MARGIN = 60f;
    /** Corners tighter than this (world units) get kerbs; tighter than GRAVEL_RADIUS get a gravel trap. */
    private static final float KERB_RADIUS = 14f, GRAVEL_RADIUS = 9f;
    private static final int KERB_DILATE = 2, GRAVEL_DILATE = 4, BARRIER_SMOOTH = 4;
    private static final float LINE_IN = 0.24f, LINE_OUT = 0.12f;
    private static final float KERB_OUT = 0.5f, KERB_BLOCK = 0.9f, KERB_RISE = 0.03f;
    private static final float GRAVEL_W = 3.2f;
    private static final float BARRIER_GAP = 1.6f, BARRIER_PAST_GRAVEL = 0.5f;
    private static final float WALL_H = 0.42f, WALL_T = 0.18f, LED_LO = 0.27f, LED_HI = 0.35f, LED_GLOW_W = 0.7f;
    private static final float Y_ROAD = 0.02f, Y_LINE = 0.026f, Y_KERB = 0.03f, Y_GRAVEL = 0.012f, Y_POOL = 0.07f;
    private static final Color CONCRETE = Color.valueOf("5D6070");
    private static final Color KERB_RED = Color.valueOf("C8202A"), KERB_WHITE = Color.valueOf("E8E8EC");
    private static final Color LINE = Color.valueOf("E6E6EA");
    private static final float PAINT_GLOW = 0.3f;
    private static final float LED_GLOW_ALPHA = 0.16f, POOL_OPACITY = 0.28f;

    private final CircuitGeometry g;
    private final RaceTextures tex;
    private final MeshPartBuilder.VertexInfo v00 = new MeshPartBuilder.VertexInfo(), v10 = new MeshPartBuilder.VertexInfo();
    private final MeshPartBuilder.VertexInfo v11 = new MeshPartBuilder.VertexInfo(), v01 = new MeshPartBuilder.VertexInfo();
    final boolean[] kerb;
    /** Side (+1 / -1) of a gravel trap at each vertex, 0 for none. */
    final int[] gravel;
    /** Barrier offset from the centreline on each side, and whether that side has a wall there. */
    final float[] barrierPos, barrierNeg;
    final boolean[] wallPos, wallNeg;
    private MeshPartBuilder current;
    private int emitted;

    TrackDressing(CircuitGeometry g, RaceTextures tex) {
        this.g = g;
        this.tex = tex;
        int n = g.n;
        kerb = new boolean[n];
        gravel = new int[n];
        for (int i = 0; i < n; i++) {
            if (g.absRadius(i) >= KERB_RADIUS) continue;
            for (int k = -KERB_DILATE; k <= KERB_DILATE; k++) kerb[wrap(i + k)] = true;
        }
        for (int i = 0; i < n; i++) {
            if (g.absRadius(i) >= GRAVEL_RADIUS) continue;
            for (int k = -GRAVEL_DILATE; k <= GRAVEL_DILATE; k++) if (gravel[wrap(i + k)] == 0) gravel[wrap(i + k)] = g.outsideSide(i);
        }
        // a trap is only drawn where it does not reach another stretch of road
        for (int i = 0; i < n; i++) {
            int s = gravel[i];
            if (s != 0 && !g.clearOfRoad(g.ox(i, s * (g.hw + KERB_OUT + GRAVEL_W)), g.oz(i, s * (g.hw + KERB_OUT + GRAVEL_W)), g.hw + 0.4f)) gravel[i] = 0;
        }
        barrierPos = barrierOffsets(1);
        barrierNeg = barrierOffsets(-1);
        wallPos = wallsOn(1, barrierPos);
        wallNeg = wallsOn(-1, barrierNeg);
    }

    private int wrap(int i) {
        return Math.floorMod(i, g.n);
    }

    /** Walls sit a fixed gap off the road, or just past a gravel trap, smoothed so they flow. */
    private float[] barrierOffsets(int side) {
        int n = g.n;
        float[] want = new float[n];
        for (int i = 0; i < n; i++) {
            want[i] = g.hw + (gravel[i] == side ? KERB_OUT + GRAVEL_W + BARRIER_PAST_GRAVEL : BARRIER_GAP);
        }
        float[] dilated = new float[n], out = new float[n];
        for (int i = 0; i < n; i++) {
            float m = 0;
            for (int k = -BARRIER_SMOOTH; k <= BARRIER_SMOOTH; k++) m = Math.max(m, want[wrap(i + k)]);
            dilated[i] = m;
        }
        for (int i = 0; i < n; i++) {
            float s = 0;
            for (int k = -BARRIER_SMOOTH; k <= BARRIER_SMOOTH; k++) s += dilated[wrap(i + k)];
            out[i] = s / (2 * BARRIER_SMOOTH + 1);
        }
        return out;
    }

    /** No wall where it would cut across other road, or fold over itself inside a tight bend. */
    private boolean[] wallsOn(int side, float[] off) {
        boolean[] on = new boolean[g.n];
        for (int i = 0; i < g.n; i++) {
            boolean inside = g.outsideSide(i) != side;
            boolean folds = inside && g.absRadius(i) < off[i] * 1.3f;
            on[i] = !folds && g.clearOfRoad(g.ox(i, side * off[i]), g.oz(i, side * off[i]), g.hw + 0.7f);
        }
        return on;
    }

    // =====================================================================================
    // Building
    // =====================================================================================

    /** Pools: (x, z, radius) triples of floodlight spots on the ground. */
    Model build(float worldW, float worldH, float[] pools) {
        ModelBuilder mb = new ModelBuilder();
        mb.begin();
        // ModelBuilder ends a part when the next one starts: write each part completely in turn
        buildGround(mb, worldW, worldH);
        buildRoad(mb);
        buildLines(mb);
        buildKerbs(mb, KERB_RED, 0);
        buildKerbs(mb, KERB_WHITE, 1);
        buildGravel(mb);
        buildWalls(mb);
        buildLeds(mb);
        buildPools(mb, pools);
        finishPart();
        return mb.end();
    }

    /** Starts a part, first giving the previous one a primitive if it got none (Neon Loop has no gravel). */
    private MeshPartBuilder part(ModelBuilder mb, String id, int primitive, long attrs, Material m) {
        finishPart();
        current = mb.part(id, primitive, attrs, m);
        emitted = 0;
        return current;
    }

    private void finishPart() {
        if (current == null || emitted > 0) return;
        // an invisible speck below the ground, so no part has an empty mesh
        v00.setPos(0, -5, 0).setNor(0, 1, 0).setUV(0, 0);
        v10.setPos(0.01f, -5, 0).setNor(0, 1, 0).setUV(0, 0);
        v11.setPos(0.01f, -5, -0.01f).setNor(0, 1, 0).setUV(0, 0);
        v01.setPos(0, -5, -0.01f).setNor(0, 1, 0).setUV(0, 0);
        rect(current);
    }

    private void rect(MeshPartBuilder p) {
        p.rect(v00, v10, v11, v01);
        emitted++;
    }

    /** Track paint catches the floodlights: a little self-lit so it still reads at night. */
    private static Material painted(Color c) {
        Material m = Models.plain(c);
        m.set(ColorAttribute.createEmissive(c.r * PAINT_GLOW, c.g * PAINT_GLOW, c.b * PAINT_GLOW, 1f));
        return m;
    }

    private static Material textured(com.badlogic.gdx.graphics.Texture t) {
        return new Material(TextureAttribute.createDiffuse(t), ColorAttribute.createSpecular(0.05f, 0.05f, 0.06f, 1f),
                IntAttribute.createCullFace(GL20.GL_NONE));
    }

    private void buildGround(ModelBuilder mb, float ww, float wh) {
        MeshPartBuilder p = part(mb, "grass", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.grass));
        float x0 = -GROUND_MARGIN, x1 = ww + GROUND_MARGIN, z0 = GROUND_MARGIN, z1 = -wh - GROUND_MARGIN;
        v00.setPos(x0, 0, z0).setNor(0, 1, 0).setUV(x0 / GRASS_TILE, z0 / GRASS_TILE);
        v10.setPos(x1, 0, z0).setNor(0, 1, 0).setUV(x1 / GRASS_TILE, z0 / GRASS_TILE);
        v11.setPos(x1, 0, z1).setNor(0, 1, 0).setUV(x1 / GRASS_TILE, z1 / GRASS_TILE);
        v01.setPos(x0, 0, z1).setNor(0, 1, 0).setUV(x0 / GRASS_TILE, z1 / GRASS_TILE);
        rect(p);
    }

    private void buildRoad(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "road", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.asphalt));
        for (int i = 0; i < g.n; i++) strip(p, i, 0, 1, -g.hw, g.hw, Y_ROAD, Y_ROAD, ASPHALT_TILE);
    }

    private void buildLines(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "lines", GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(painted(LINE)));
        for (int i = 0; i < g.n; i++) {
            strip(p, i, 0, 1, g.hw - LINE_IN, g.hw - LINE_OUT, Y_LINE, Y_LINE, 1);
            strip(p, i, 0, 1, -g.hw + LINE_OUT, -g.hw + LINE_IN, Y_LINE, Y_LINE, 1);
        }
    }

    /** Alternating blocks by distance along the lap: parity 0 draws the red ones, 1 the white. */
    private void buildKerbs(ModelBuilder mb, Color c, int parity) {
        MeshPartBuilder p = part(mb, "kerb" + parity, GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(painted(c)));
        for (int i = 0; i < g.n; i++) {
            if (!kerb[i] || !kerb[wrap(i + 1)]) continue;
            float d0 = g.dist[i], d1 = i + 1 < g.n ? g.dist[i + 1] : g.length;
            float len = d1 - d0;
            for (float d = d0; d < d1; ) {
                int block = (int) Math.floor(d / KERB_BLOCK);
                float end = Math.min(d1, (block + 1) * KERB_BLOCK);
                if ((block & 1) == parity && len > 1e-4f) {
                    float t0 = (d - d0) / len, t1 = (end - d0) / len;
                    strip(p, i, t0, t1, g.hw - LINE_OUT, g.hw + KERB_OUT, Y_KERB, Y_KERB + KERB_RISE, 1);
                    strip(p, i, t0, t1, -g.hw - KERB_OUT, -g.hw + LINE_OUT, Y_KERB + KERB_RISE, Y_KERB, 1);
                }
                d = end + 1e-5f;
            }
        }
    }

    private void buildGravel(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "gravel", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.gravel));
        for (int i = 0; i < g.n; i++) {
            int s = gravel[i];
            if (s == 0 || gravel[wrap(i + 1)] != s) continue;
            float a = g.hw + KERB_OUT * 0.6f, b = g.hw + KERB_OUT + GRAVEL_W;
            if (s > 0) strip(p, i, 0, 1, a, b, Y_GRAVEL, Y_GRAVEL, GRAVEL_TILE);
            else strip(p, i, 0, 1, -b, -a, Y_GRAVEL, Y_GRAVEL, GRAVEL_TILE);
        }
    }

    private void buildWalls(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "walls", GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(Models.plain(CONCRETE)));
        for (int i = 0; i < g.n; i++) {
            int j = wrap(i + 1);
            if (wallPos[i] && wallPos[j]) wall(p, i, j, 1, barrierPos);
            if (wallNeg[i] && wallNeg[j]) wall(p, i, j, -1, barrierNeg);
        }
    }

    private void wall(MeshPartBuilder p, int i, int j, int side, float[] off) {
        float ai = side * off[i], aj = side * off[j], bi = side * (off[i] + WALL_T), bj = side * (off[j] + WALL_T);
        // inner face (towards the road), top, outer face
        vertical(p, i, j, ai, aj, 0, WALL_H, -side);
        quad(p, g.ox(i, ai), WALL_H, g.oz(i, ai), g.ox(i, bi), WALL_H, g.oz(i, bi),
                g.ox(j, bj), WALL_H, g.oz(j, bj), g.ox(j, aj), WALL_H, g.oz(j, aj), 0, 1, 0);
        vertical(p, i, j, bi, bj, 0, WALL_H, side);
    }

    private void buildLeds(ModelBuilder mb) {
        MeshPartBuilder led = part(mb, "led", GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(Models.glow(Palette.NEON_CYAN)));
        for (int i = 0; i < g.n; i++) {
            int j = wrap(i + 1);
            if (wallPos[i] && wallPos[j]) vertical(led, i, j, barrierPos[i] - 0.01f, barrierPos[j] - 0.01f, LED_LO, LED_HI, -1);
            if (wallNeg[i] && wallNeg[j]) vertical(led, i, j, -barrierNeg[i] + 0.01f, -barrierNeg[j] + 0.01f, LED_LO, LED_HI, 1);
        }
        MeshPartBuilder glow = part(mb, "led-glow", GL20.GL_TRIANGLES, UV_ATTRS,
                Models.doubleSided(Models.translucent(Palette.NEON_CYAN, LED_GLOW_ALPHA)));
        for (int i = 0; i < g.n; i++) {
            int j = wrap(i + 1);
            if (wallPos[i] && wallPos[j]) {
                quad(glow, g.ox(i, barrierPos[i] - LED_GLOW_W), Y_GRAVEL + 0.004f, g.oz(i, barrierPos[i] - LED_GLOW_W),
                        g.ox(i, barrierPos[i]), Y_GRAVEL + 0.004f, g.oz(i, barrierPos[i]),
                        g.ox(j, barrierPos[j]), Y_GRAVEL + 0.004f, g.oz(j, barrierPos[j]),
                        g.ox(j, barrierPos[j] - LED_GLOW_W), Y_GRAVEL + 0.004f, g.oz(j, barrierPos[j] - LED_GLOW_W), 0, 1, 0);
            }
            if (wallNeg[i] && wallNeg[j]) {
                quad(glow, g.ox(i, -barrierNeg[i]), Y_GRAVEL + 0.004f, g.oz(i, -barrierNeg[i]),
                        g.ox(i, -barrierNeg[i] + LED_GLOW_W), Y_GRAVEL + 0.004f, g.oz(i, -barrierNeg[i] + LED_GLOW_W),
                        g.ox(j, -barrierNeg[j] + LED_GLOW_W), Y_GRAVEL + 0.004f, g.oz(j, -barrierNeg[j] + LED_GLOW_W),
                        g.ox(j, -barrierNeg[j]), Y_GRAVEL + 0.004f, g.oz(j, -barrierNeg[j]), 0, 1, 0);
            }
        }
    }

    /** Soft additive discs of floodlight on the ground. */
    private void buildPools(ModelBuilder mb, float[] pools) {
        Material m = new Material(TextureAttribute.createDiffuse(tex.lightPool), ColorAttribute.createDiffuse(Color.WHITE),
                new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE, POOL_OPACITY), IntAttribute.createCullFace(GL20.GL_NONE));
        MeshPartBuilder p = part(mb, "pools", GL20.GL_TRIANGLES, UV_ATTRS, m);
        for (int k = 0; k + 2 < pools.length; k += 3) {
            float x = pools[k], z = pools[k + 1], r = pools[k + 2];
            v00.setPos(x - r, Y_POOL, z + r).setNor(0, 1, 0).setUV(0, 1);
            v10.setPos(x + r, Y_POOL, z + r).setNor(0, 1, 0).setUV(1, 1);
            v11.setPos(x + r, Y_POOL, z - r).setNor(0, 1, 0).setUV(1, 0);
            v01.setPos(x - r, Y_POOL, z - r).setNor(0, 1, 0).setUV(0, 0);
            rect(p);
        }
    }

    // =====================================================================================
    // Quads
    // =====================================================================================

    /**
     * A flat band between offsets da..db (across the road), from t0 to t1 of segment i -> i+1.
     * Heights ya at da and yb at db (kerbs tilt up away from the road). UVs in world units / tile.
     */
    private void strip(MeshPartBuilder p, int i, float t0, float t1, float da, float db, float ya, float yb, float tile) {
        int j = wrap(i + 1);
        float d0 = g.dist[i], d1 = i + 1 < g.n ? g.dist[i + 1] : g.length;
        float s0 = (d0 + (d1 - d0) * t0) / tile, s1 = (d0 + (d1 - d0) * t1) / tile;
        float ua = da / tile, ub = db / tile;
        v00.setPos(lx(i, j, t0, da), ya, lz(i, j, t0, da)).setNor(0, 1, 0).setUV(ua, s0);
        v10.setPos(lx(i, j, t0, db), yb, lz(i, j, t0, db)).setNor(0, 1, 0).setUV(ub, s0);
        v11.setPos(lx(i, j, t1, db), yb, lz(i, j, t1, db)).setNor(0, 1, 0).setUV(ub, s1);
        v01.setPos(lx(i, j, t1, da), ya, lz(i, j, t1, da)).setNor(0, 1, 0).setUV(ua, s1);
        rect(p);
    }

    private float lx(int i, int j, float t, float d) { return g.ox(i, d) + (g.ox(j, d) - g.ox(i, d)) * t; }
    private float lz(int i, int j, float t, float d) { return g.oz(i, d) + (g.oz(j, d) - g.oz(i, d)) * t; }

    /** A vertical face along offsets di (at i) .. dj (at j), facing normal side `face`. */
    private void vertical(MeshPartBuilder p, int i, int j, float di, float dj, float y0, float y1, int face) {
        float fx = g.nx[i] * face, fz = g.nz[i] * face;
        quad(p, g.ox(i, di), y0, g.oz(i, di), g.ox(j, dj), y0, g.oz(j, dj),
                g.ox(j, dj), y1, g.oz(j, dj), g.ox(i, di), y1, g.oz(i, di), fx, 0, fz);
    }

    private void quad(MeshPartBuilder p, float x0, float y0, float z0, float x1, float y1, float z1,
                      float x2, float y2, float z2, float x3, float y3, float z3, float nx, float ny, float nz) {
        v00.setPos(x0, y0, z0).setNor(nx, ny, nz).setUV(0, 0);
        v10.setPos(x1, y1, z1).setNor(nx, ny, nz).setUV(1, 0);
        v11.setPos(x2, y2, z2).setNor(nx, ny, nz).setUV(1, 1);
        v01.setPos(x3, y3, z3).setNor(nx, ny, nz).setUV(0, 1);
        rect(p);
    }
}
