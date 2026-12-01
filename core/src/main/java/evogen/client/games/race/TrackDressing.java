package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.utils.FloatArray;
import evogen.client.services.Palette;
import evogen.client.three.Models;
import evogen.client.three.Scene3D;
import evogen.common.game.race.Track;

final class TrackDressing {
    private static final long UV_ATTRS = VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal
            | VertexAttributes.Usage.TextureCoordinates;
    private static final float GRASS_TILE = 3f, ASPHALT_TILE = 4f, GRAVEL_TILE = 2f;
    /** Photo textures are real-world scans of a few metres; tile them tighter so the grain reads at car scale. */
    private static final float PHOTO_GRASS_TILE = 2.2f, PHOTO_ASPHALT_TILE = 1.6f, PHOTO_GRAVEL_TILE = 1.2f;
    private static final float GROUND_MARGIN = 150f; // reaches past the fog distance so the ground never ends in view
    private static final float GROUND_CELL = 16f, GROUND_CELL_HILLS = 4f;
    /** Grass cell size: finer on a circuit with hills, so the ground can follow the slopes. */
    private float groundCell = GROUND_CELL;

    /** Called before {@link #build} on a circuit with hills. */
    void fineGround() {
        groundCell = GROUND_CELL_HILLS;
        hilly = true;
    }

    /** On a hilly circuit the grass dips under the road's edge (Terrain.verge); banks of earth close the gap. */
    private boolean hilly;

    private static final float KERB_RADIUS = 14f, GRAVEL_RADIUS = 9f;
    private static final int KERB_DILATE = 2, GRAVEL_DILATE = 4;
    /**
     * The white track-limit line, LINE_IN..LINE_OUT inside the road edge: 0.07 wide (about 0.3 m, a little over the
     * real width so it still reads from the chase camera). It was 0.12 and with the paint glow it was a bright bar
     * through the middle of the onboard view.
     */
    static final float LINE_IN = 0.19f, LINE_OUT = 0.12f;
    static final float KERB_OUT = 0.5f, KERB_BLOCK = 0.9f, KERB_RISE = 0.03f;
    /** Gravel fits between the kerb and the barriers (Track.BARRIER_GAP_PX = 2.2 units past the road edge). */
    private static final float GRAVEL_W = 1.5f;
    private static final float WALL_H = 0.42f, WALL_T = 0.18f, LED_LO = 0.27f, LED_HI = 0.35f, LED_GLOW_W = 0.7f;
    static final float Y_ROAD = 0.02f, Y_LINE = 0.026f, Y_KERB = 0.03f, Y_GRAVEL = 0.012f, Y_POOL = 0.07f;
    /** Crowd terraces beyond the wall near the start and half-lap. */
    private static final float CROWD_LEN = 48f, BANK_W = 3.4f, BANK_TOP = 1.9f, CROWD_TILE = 6f;
    private static final Color CONCRETE = Color.valueOf("5D6070");
    private static final Color KERB_RED = Color.valueOf("C8202A"), KERB_WHITE = Color.valueOf("E8E8EC");
    private static final Color LINE = Color.valueOf("CFCFD4");
    private static final float PAINT_GLOW = 0.3f;
    private static final float LED_GLOW_ALPHA = 0.08f, POOL_OPACITY = 0.28f;
    /** The LED wash on the ground sat 0.004 above the gravel and z-fought with it at a distance. */
    private static final float LED_GLOW_LIFT = 0.02f;

    private final CircuitGeometry g;
    private final RaceTextures tex;
    private final MeshPartBuilder.VertexInfo v00 = new MeshPartBuilder.VertexInfo(), v10 = new MeshPartBuilder.VertexInfo();
    private final MeshPartBuilder.VertexInfo v11 = new MeshPartBuilder.VertexInfo(), v01 = new MeshPartBuilder.VertexInfo();
    final boolean[] kerb;
    final int[] gravel;
    final float[] barrierPos, barrierNeg;
    final boolean[] wallPos, wallNeg;
    private MeshPartBuilder current;
    private int emitted;

    private final float grassTile, asphaltTile, gravelTile;

    /** Emissive lift on the crowd terraces, so they read under floodlights; lower by day. */
    private final float crowdGlow;

    TrackDressing(CircuitGeometry g, RaceTextures tex, float crowdGlow) {
        this.crowdGlow = crowdGlow;
        this.g = g;
        this.tex = tex;
        boolean photo = tex.photographic();
        grassTile = photo ? PHOTO_GRASS_TILE : GRASS_TILE;
        asphaltTile = photo ? PHOTO_ASPHALT_TILE : ASPHALT_TILE;
        gravelTile = photo ? PHOTO_GRAVEL_TILE : GRAVEL_TILE;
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

    /** The walls stand exactly where CarSim holds the cars: Track.barrierDistance() from the centreline. */
    private float[] barrierOffsets(int side) {
        float[] out = new float[g.n];
        java.util.Arrays.fill(out, g.hw + Track.BARRIER_GAP_PX * Scene3D.UNIT);
        return out;
    }

    private boolean[] wallsOn(int side, float[] off) {
        boolean[] on = new boolean[g.n];
        for (int i = 0; i < g.n; i++) {
            boolean inside = g.outsideSide(i) != side;
            boolean folds = inside && g.absRadius(i) < off[i] * 1.3f;
            float wx = g.ox(i, side * off[i]), wz = g.oz(i, side * off[i]);
            // open along the qualifying paddock: the garages stand there instead
            boolean paddock = g.track.inPaddock(Math.round(wx / Scene3D.UNIT), Math.round(-wz / Scene3D.UNIT));
            on[i] = !folds && !paddock && g.clearOfRoad(wx, wz, g.hw + 0.7f);
        }
        return on;
    }

    Model build(float worldW, float worldH, float[] pools) {
        ModelBuilder mb = new ModelBuilder();
        mb.begin();
        buildGround(mb, worldW, worldH);
        buildRoad(mb);
        buildLines(mb);
        buildKerbs(mb, KERB_RED, 0);
        buildKerbs(mb, KERB_WHITE, 1);
        buildGravel(mb);
        if (hilly) buildVerge(mb);
        buildWalls(mb);
        buildLeds(mb);
        buildCrowd(mb);
        buildPools(mb, pools);
        finishPart();
        return mb.end();
    }

    private MeshPartBuilder part(ModelBuilder mb, String id, int primitive, long attrs, Material m) {
        finishPart();
        current = mb.part(id, primitive, attrs, m);
        partFirst = current;
        emitted = 0;
        partMb = mb;
        partId = id;
        partPrimitive = primitive;
        partAttrs = attrs;
        partMaterial = m;
        partChunk = 0;
        return current;
    }

    /**
     * A part holds at most this many quads; past it the same surface continues in a new part. libGDX meshes use 16-bit
     * indices (65 535 vertices), and at real scale the grass of a big circuit has more quads than that.
     */
    private static final int MAX_QUADS_PER_PART = 12000;
    private ModelBuilder partMb;
    private MeshPartBuilder partFirst;
    private String partId;
    private int partPrimitive, partChunk;
    private long partAttrs;
    private Material partMaterial;

    private void finishPart() {
        if (current == null || emitted > 0) return;
        v00.setPos(0, -5, 0).setNor(0, 1, 0).setUV(0, 0);
        v10.setPos(0.01f, -5, 0).setNor(0, 1, 0).setUV(0, 0);
        v11.setPos(0.01f, -5, -0.01f).setNor(0, 1, 0).setUV(0, 0);
        v01.setPos(0, -5, -0.01f).setNor(0, 1, 0).setUV(0, 0);
        rect(current);
    }

    private void rect(MeshPartBuilder p) {
        // callers keep the builder part() gave them; after a split their quads go to the newest chunk
        if (p == partFirst) {
            if (emitted >= MAX_QUADS_PER_PART * (partChunk + 1)) {
                partChunk++;
                current = partMb.part(partId + "-" + partChunk, partPrimitive, partAttrs, partMaterial);
            }
            p = current;
        }
        p.rect(v00, v10, v11, v01);
        emitted++;
    }

    private static Material painted(Color c) {
        Material m = Models.plain(c);
        m.set(ColorAttribute.createEmissive(c.r * PAINT_GLOW, c.g * PAINT_GLOW, c.b * PAINT_GLOW, 1f));
        return m;
    }

    private static Material textured(com.badlogic.gdx.graphics.Texture t) {
        return new Material(TextureAttribute.createDiffuse(t), ColorAttribute.createSpecular(0.05f, 0.05f, 0.06f, 1f),
                IntAttribute.createCullFace(GL20.GL_NONE));
    }

    /**
     * The grass, in cells of GROUND_CELL: the default shader fogs per vertex, so one quad with its corners
     * past the fog distance would be fog-coloured all over.
     */
    private void buildGround(ModelBuilder mb, float ww, float wh) {
        MeshPartBuilder p = part(mb, "grass", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.grass));
        float x0 = -GROUND_MARGIN, x1 = ww + GROUND_MARGIN, z0 = GROUND_MARGIN, z1 = -wh - GROUND_MARGIN;
        for (float xa = x0; xa < x1; xa += groundCell) {
            float xb = Math.min(x1, xa + groundCell);
            for (float za = z0; za > z1; za -= groundCell) {
                float zb = Math.max(z1, za - groundCell);
                v00.setPos(xa, 0, za).setNor(0, 1, 0).setUV(xa / grassTile, za / grassTile);
                v10.setPos(xb, 0, za).setNor(0, 1, 0).setUV(xb / grassTile, za / grassTile);
                v11.setPos(xb, 0, zb).setNor(0, 1, 0).setUV(xb / grassTile, zb / grassTile);
                v01.setPos(xa, 0, zb).setNor(0, 1, 0).setUV(xa / grassTile, zb / grassTile);
                rect(p);
            }
        }
    }

    /** A wet road is the same asphalt, cooler, darker and shinier, so it catches the light as one surface. */
    private static final Color WET_ROAD = Color.valueOf("9AA6B8");
    private static final float WET_SPECULAR = 0.35f, WET_SHININESS = 28f;

    private void buildRoad(ModelBuilder mb) {
        Material road = textured(tex.asphalt);
        if (g.track.wet()) {
            road.set(ColorAttribute.createDiffuse(WET_ROAD), ColorAttribute.createSpecular(WET_SPECULAR, WET_SPECULAR, WET_SPECULAR, 1f),
                    com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute.createShininess(WET_SHININESS));
        }
        MeshPartBuilder p = part(mb, "road", GL20.GL_TRIANGLES, UV_ATTRS, road);
        for (int i = 0; i < g.n; i++) strip(p, i, 0, 1, -g.hw, g.hw, Y_ROAD, Y_ROAD, asphaltTile);
    }


    private void buildLines(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "lines", GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(Models.plain(LINE)));
        for (int i = 0; i < g.n; i++) {
            strip(p, i, 0, 1, g.hw - LINE_IN, g.hw - LINE_OUT, Y_LINE, Y_LINE, 1);
            strip(p, i, 0, 1, -g.hw + LINE_OUT, -g.hw + LINE_IN, Y_LINE, Y_LINE, 1);
        }
    }

    private void buildKerbs(ModelBuilder mb, Color c, int parity) {
        MeshPartBuilder p = part(mb, "kerb" + parity, GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(painted(c)));
        for (int i = 0; i < g.n; i++) {
            if (!kerb[i] || !kerb[wrap(i + 1)]) continue;
            float d0 = g.dist[i], d1 = i + 1 < g.n ? g.dist[i + 1] : g.length;
            int seg = i;
            forEachKerbBlock(d0, d1, parity, KERB_BLOCK, (t0, t1) -> {
                strip(p, seg, t0, t1, g.hw - LINE_OUT, g.hw + KERB_OUT, Y_KERB, Y_KERB + KERB_RISE, 1);
                strip(p, seg, t0, t1, -g.hw - KERB_OUT, -g.hw + LINE_OUT, Y_KERB + KERB_RISE, Y_KERB, 1);
            });
        }
    }

    interface KerbSink { void block(float t0, float t1); }

    /**
     * Calls {@code sink} with the segment fractions [t0, t1] of every kerb block of this parity that
     * overlaps [d0, d1]. Steps by integer block index: a float "d = end + epsilon" loop stalls forever
     * once the ulp of d exceeds epsilon (it froze the client building long circuits).
     */
    static void forEachKerbBlock(float d0, float d1, int parity, float blockLen, KerbSink sink) {
        float len = d1 - d0;
        if (len <= 1e-4f) return;
        int first = (int) Math.floor(d0 / blockLen), last = (int) Math.floor(d1 / blockLen);
        for (int block = first; block <= last; block++) {
            if ((block & 1) != parity) continue;
            float start = Math.max(d0, block * blockLen), end = Math.min(d1, (block + 1) * blockLen);
            if (end - start <= 1e-4f) continue;
            sink.block((start - d0) / len, (end - d0) / len);
        }
    }

    private void buildGravel(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "gravel", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.gravel));
        for (int i = 0; i < g.n; i++) {
            int s = gravel[i];
            if (s == 0 || gravel[wrap(i + 1)] != s) continue;
            float a = g.hw + KERB_OUT * 0.6f, b = g.hw + KERB_OUT + GRAVEL_W;
            if (s > 0) strip(p, i, 0, 1, a, b, Y_GRAVEL, Y_GRAVEL, gravelTile);
            else strip(p, i, 0, 1, -b, -a, Y_GRAVEL, Y_GRAVEL, gravelTile);
        }
    }

    /** The verge reaches this far past the outside of the wall, and its outer edge dips this far to tuck under the grass. */
    static final float VERGE_PAST_WALL = 1.5f, VERGE_TUCK = 0.7f;
    private static final float Y_VERGE = 0.006f;

    /**
     * On a hilly circuit: a grass verge from each road edge out past the wall, built on the same columns as the kerbs,
     * the gravel and the wall (road edge, gravel start, kerb edge, gravel edge, wall, wall back, outer edge), so its
     * vertices are displaced exactly as theirs are and nothing between them can separate. Under it the coarse grass grid
     * is sunk out of sight (Terrain.verge). It replaces the earth banks, which showed as dark walls under the kerbs,
     * and the grass that rose through the road between the grid's vertices on the steeper hills.
     * Where another part of the lap runs close the verge stops short of it.
     */
    private void buildVerge(ModelBuilder mb) {
        MeshPartBuilder p = part(mb, "verge", GL20.GL_TRIANGLES, UV_ATTRS, textured(tex.grass));
        float[] cols = new float[7];
        float[] limit = new float[g.n];
        for (int side = -1; side <= 1; side += 2) {
            float[] wallOff = side > 0 ? barrierPos : barrierNeg;
            for (int i = 0; i < g.n; i++) {
                float off = wallOff[i] + WALL_T + VERGE_PAST_WALL;
                // not across another part of the lap: shorten the verge until its edge is clear of other road
                while (off > g.hw + KERB_OUT && !g.clearOfRoad(g.ox(i, side * off), g.oz(i, side * off), g.hw + 0.3f)) off -= 0.25f;
                limit[i] = off;
            }
            for (int i = 0; i < g.n; i++) {
                int j = wrap(i + 1);
                float lim = Math.min(limit[i], limit[j]);
                float w = wallOff[i];
                cols[0] = g.hw;
                cols[1] = g.hw + KERB_OUT * 0.6f;
                cols[2] = g.hw + KERB_OUT;
                cols[3] = g.hw + KERB_OUT + GRAVEL_W;
                cols[4] = w;
                cols[5] = w + WALL_T;
                cols[6] = w + WALL_T + VERGE_PAST_WALL;
                for (int k = 0; k + 1 < cols.length; k++) {
                    float a = Math.min(cols[k], lim), b = Math.min(cols[k + 1], lim);
                    if (b - a < 1e-3f) continue;
                    float ya = Y_VERGE, yb = k + 1 == cols.length - 1 || b < cols[k + 1] ? Y_VERGE - VERGE_TUCK : Y_VERGE;
                    vergeQuad(p, i, j, side * a, side * b, ya, yb);
                }
            }
        }
    }

    /** One verge quad between offsets da and db (signed), texture in world space so it matches the grass beyond. */
    private void vergeQuad(MeshPartBuilder p, int i, int j, float da, float db, float ya, float yb) {
        ensureOffsets();
        float x0 = lx(i, j, 0, da), z0 = lz(i, j, 0, da), x1 = lx(i, j, 0, db), z1 = lz(i, j, 0, db);
        float x2 = lx(i, j, 1, db), z2 = lz(i, j, 1, db), x3 = lx(i, j, 1, da), z3 = lz(i, j, 1, da);
        v00.setPos(x0, ya, z0).setNor(0, 1, 0).setUV(x0 / grassTile, z0 / grassTile);
        v10.setPos(x1, yb, z1).setNor(0, 1, 0).setUV(x1 / grassTile, z1 / grassTile);
        v11.setPos(x2, yb, z2).setNor(0, 1, 0).setUV(x2 / grassTile, z2 / grassTile);
        v01.setPos(x3, ya, z3).setNor(0, 1, 0).setUV(x3 / grassTile, z3 / grassTile);
        rect(p);
    }

    private void buildWalls(ModelBuilder mb) {
        Material wallMat = tex.concrete != null ? textured(tex.concrete) : Models.doubleSided(Models.plain(CONCRETE));
        MeshPartBuilder p = part(mb, "walls", GL20.GL_TRIANGLES, UV_ATTRS, wallMat);
        for (int i = 0; i < g.n; i++) {
            int j = wrap(i + 1);
            if (wallPos[i] && wallPos[j]) wall(p, i, j, 1, barrierPos);
            if (wallNeg[i] && wallNeg[j]) wall(p, i, j, -1, barrierNeg);
        }
    }

    private void wall(MeshPartBuilder p, int i, int j, int side, float[] off) {
        float ai = side * off[i], aj = side * off[j], bi = side * (off[i] + WALL_T), bj = side * (off[j] + WALL_T);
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
                quad(glow, g.ox(i, barrierPos[i] - LED_GLOW_W), Y_GRAVEL + LED_GLOW_LIFT, g.oz(i, barrierPos[i] - LED_GLOW_W),
                        g.ox(i, barrierPos[i]), Y_GRAVEL + LED_GLOW_LIFT, g.oz(i, barrierPos[i]),
                        g.ox(j, barrierPos[j]), Y_GRAVEL + LED_GLOW_LIFT, g.oz(j, barrierPos[j]),
                        g.ox(j, barrierPos[j] - LED_GLOW_W), Y_GRAVEL + LED_GLOW_LIFT, g.oz(j, barrierPos[j] - LED_GLOW_W), 0, 1, 0);
            }
            if (wallNeg[i] && wallNeg[j]) {
                quad(glow, g.ox(i, -barrierNeg[i]), Y_GRAVEL + LED_GLOW_LIFT, g.oz(i, -barrierNeg[i]),
                        g.ox(i, -barrierNeg[i] + LED_GLOW_W), Y_GRAVEL + LED_GLOW_LIFT, g.oz(i, -barrierNeg[i] + LED_GLOW_W),
                        g.ox(j, -barrierNeg[j] + LED_GLOW_W), Y_GRAVEL + LED_GLOW_LIFT, g.oz(j, -barrierNeg[j] + LED_GLOW_W),
                        g.ox(j, -barrierNeg[j]), Y_GRAVEL + LED_GLOW_LIFT, g.oz(j, -barrierNeg[j]), 0, 1, 0);
            }
        }
    }

    private void buildPools(ModelBuilder mb, float[] pools) {
        Material m = new Material(TextureAttribute.createDiffuse(tex.lightPool), ColorAttribute.createDiffuse(Color.WHITE),
                new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE, POOL_OPACITY), IntAttribute.createCullFace(GL20.GL_NONE),
                // overlapping pools lie in one plane: with depth writes on, whether the second one added its light
                // depended on per-pixel depth rounding, so the overlaps sparkled as the camera moved
                new DepthTestAttribute(GL20.GL_LEQUAL, false));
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

    /**
     * Ground strips (road, lines, kerbs) are offset from the centreline with mitred normals and a per-vertex limit.
     * Plain unit normals fall short on the outside of a sharp corner (the strips left a notch) and on the inside of a
     * corner tighter than the offset an edge turns back on itself and its quad folds into a bowtie (kerbs at chicanes
     * showed red triangles crossing the white blocks). The limit is shared by both segments at a vertex, so strips
     * stay joined: on the inside of a hairpin the kerb narrows to a point instead of folding.
     */
    private static final float FOLD_KEEP = 0.2f, MITER_MAX = 2.5f;
    private float[] miterX, miterZ, posLimit, negLimit;

    private void ensureOffsets() {
        if (miterX != null) return;
        int n = g.n;
        miterX = new float[n];
        miterZ = new float[n];
        for (int i = 0; i < n; i++) {
            int j = wrap(i + 1);
            float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
            float len = (float) Math.hypot(ex, ez);
            float cos = len < 1e-6f ? 1f : (g.nx[i] * -ez + g.nz[i] * ex) / len;   // vertex normal against the segment's
            float m = 1f / Math.max(1f / MITER_MAX, Math.abs(cos));
            miterX[i] = g.nx[i] * m;
            miterZ[i] = g.nz[i] * m;
        }
        posLimit = new float[n];
        negLimit = new float[n];
        for (int i = 0; i < n; i++) {
            int h = wrap(i - 1 + n), j = wrap(i + 1);
            posLimit[i] = Math.min(segmentLimit(h, i, 1f), segmentLimit(i, j, 1f));
            negLimit[i] = Math.min(segmentLimit(h, i, -1f), segmentLimit(i, j, -1f));
        }
    }

    /** The largest offset on one side (sign) at which segment i -> j keeps FOLD_KEEP of its length. */
    private float segmentLimit(int i, int j, float sign) {
        float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
        float k = ((miterX[j] - miterX[i]) * ex + (miterZ[j] - miterZ[i]) * ez) * sign;
        if (k >= 0) return Float.MAX_VALUE;
        return (1f - FOLD_KEEP) * (ex * ex + ez * ez) / -k;
    }

    private float clampAt(int i, float d) { return Math.max(-negLimit[i], Math.min(posLimit[i], d)); }

    private void strip(MeshPartBuilder p, int i, float t0, float t1, float da, float db, float ya, float yb, float tile) {
        int j = wrap(i + 1);
        ensureOffsets();
        float d0 = g.dist[i], d1 = i + 1 < g.n ? g.dist[i + 1] : g.length;
        float s0 = (d0 + (d1 - d0) * t0) / tile, s1 = (d0 + (d1 - d0) * t1) / tile;
        float ua = da / tile, ub = db / tile;
        v00.setPos(lx(i, j, t0, da), ya, lz(i, j, t0, da)).setNor(0, 1, 0).setUV(ua, s0);
        v10.setPos(lx(i, j, t0, db), yb, lz(i, j, t0, db)).setNor(0, 1, 0).setUV(ub, s0);
        v11.setPos(lx(i, j, t1, db), yb, lz(i, j, t1, db)).setNor(0, 1, 0).setUV(ub, s1);
        v01.setPos(lx(i, j, t1, da), ya, lz(i, j, t1, da)).setNor(0, 1, 0).setUV(ua, s1);
        rect(p);
    }

    private float sx(int i, float d) { return g.x[i] + miterX[i] * clampAt(i, d); }
    private float sz(int i, float d) { return g.z[i] + miterZ[i] * clampAt(i, d); }
    private float lx(int i, int j, float t, float d) { return sx(i, d) + (sx(j, d) - sx(i, d)) * t; }
    private float lz(int i, int j, float t, float d) { return sz(i, d) + (sz(j, d) - sz(i, d)) * t; }

    private void vertical(MeshPartBuilder p, int i, int j, float di, float dj, float y0, float y1, int face) {
        float fx = g.nx[i] * face, fz = g.nz[i] * face;
        quad(p, g.ox(i, di), y0, g.oz(i, di), g.ox(j, dj), y0, g.oz(j, dj),
                g.ox(j, dj), y1, g.oz(j, dj), g.ox(i, di), y1, g.oz(i, di), fx, 0, fz);
    }

    private static Material lit(com.badlogic.gdx.graphics.Texture t, float glow) {
        Material m = textured(t);
        m.set(ColorAttribute.createEmissive(glow, glow, glow, 1f));
        return m;
    }

    /** Length of the segment from vertex i to the next (the last one wraps, where dist[] restarts at 0). */
    private float segLen(int i, int j) {
        return (float) Math.hypot(g.x[j] - g.x[i], g.z[j] - g.z[i]);
    }

    private void quadUV(MeshPartBuilder p, float x0, float y0, float z0, float x1, float y1, float z1,
                        float x2, float y2, float z2, float x3, float y3, float z3, float nx, float ny, float nz,
                        float u0, float u1, float vBottom, float vTop) {
        v00.setPos(x0, y0, z0).setNor(nx, ny, nz).setUV(u0, vBottom);
        v10.setPos(x1, y1, z1).setNor(nx, ny, nz).setUV(u1, vBottom);
        v11.setPos(x2, y2, z2).setNor(nx, ny, nz).setUV(u1, vTop);
        v01.setPos(x3, y3, z3).setNor(nx, ny, nz).setUV(u0, vTop);
        rect(p);
    }

    /** Distance along the lap between two points, either way round. */
    private float lapGap(float a, float b) {
        float d = Math.abs(a - b);
        return Math.min(d, g.length - d);
    }

    /** Terraces: STEPS risers (crowd texture) with dark treads, so the bank has depth instead of being one slope. */
    private static final int STEPS = 6;
    private static final Color TREAD = Color.valueOf("171923");

    /**
     * With a terrace model ({@link #useStandModels}) the banks are rows of 3D terrace modules placed by RaceScene3D at
     * {@link #standSlots}; without one they are the textured risers below.
     */
    private boolean standModels;
    /** x, z of each terrace module's front middle and its yaw in degrees (model +z turned to point away from the track). */
    final FloatArray standSlots = new FloatArray();
    /** A terrace module is this wide along the wall (the model's one unit at TERRACE_SCALE). */
    static final float TERRACE_SCALE = BANK_W;

    void useStandModels() {
        standModels = true;
    }

    private void buildCrowd(ModelBuilder mb) {
        if (standModels) {
            standSlots(0f);
            standSlots(g.length / 2f);
            return;
        }
        MeshPartBuilder p = part(mb, "crowd", GL20.GL_TRIANGLES, UV_ATTRS, lit(tex.crowd, crowdGlow));
        crowdStretch(p, 0f, false);
        crowdStretch(p, g.length / 2f, false);
        MeshPartBuilder t = part(mb, "crowd-treads", GL20.GL_TRIANGLES, UV_ATTRS, Models.doubleSided(Models.plain(TREAD)));
        crowdStretch(t, 0f, true);
        crowdStretch(t, g.length / 2f, true);
    }

    /** x, z pairs along the middle of every terrace segment, so scenery can keep out of the stands. */
    private final FloatArray crowdMid = new FloatArray();

    /** True when (x, z) is within {@code margin} of a crowd terrace (valid after {@link #build}). */
    boolean nearCrowd(float x, float z, float margin) {
        float r = BANK_W / 2 + margin;
        for (int k = 0; k + 1 < crowdMid.size; k += 2) {
            float dx = crowdMid.get(k) - x, dz = crowdMid.get(k + 1) - z;
            if (dx * dx + dz * dz < r * r) return true;
        }
        return false;
    }

    /** Terrace modules along the same stretch of wall the textured bank would use, one every TERRACE_SCALE. */
    private void standSlots(float centre) {
        int n = g.n, mid = 0;
        for (int i = 1; i < n; i++) if (lapGap(g.dist[i], centre) < lapGap(g.dist[mid], centre)) mid = i;
        int side = g.outsideSide(mid);
        boolean[] wall = side > 0 ? wallPos : wallNeg;
        float[] off = side > 0 ? barrierPos : barrierNeg;
        float next = TERRACE_SCALE / 2, run = 0;
        boolean open = false;
        for (int k = 0; k < n; k++) {
            int i = (mid + n / 2 + k) % n, j = (i + 1) % n;   // walk from the far side of the lap so a bank is one run
            boolean ok = wall[i] && wall[j] && lapGap(g.dist[i], centre) <= CROWD_LEN && lapGap(g.dist[j], centre) <= CROWD_LEN;
            float outI = side * (off[i] + WALL_T + BANK_W), outJ = side * (off[j] + WALL_T + BANK_W);
            ok = ok && g.clearOfRoad(g.ox(i, outI), g.oz(i, outI), g.hw + 0.7f) && g.clearOfRoad(g.ox(j, outJ), g.oz(j, outJ), g.hw + 0.7f);
            if (!ok) {
                open = false;
                continue;
            }
            if (!open) {   // a new run starts half a module in
                open = true;
                run = 0;
                next = TERRACE_SCALE / 2;
            }
            float dI = side * (off[i] + WALL_T + 0.05f), dJ = side * (off[j] + WALL_T + 0.05f);
            float ax = g.ox(i, dI), az = g.oz(i, dI), bx = g.ox(j, dJ), bz = g.oz(j, dJ);
            float len = (float) Math.hypot(bx - ax, bz - az);
            while (next <= run + len) {
                float t = (next - run) / Math.max(1e-4f, len);
                float x = ax + (bx - ax) * t, z = az + (bz - az) * t;
                float nx = g.nx[i] * side, nz = g.nz[i] * side;
                standSlots.add(x, z, (float) Math.toDegrees(Math.atan2(nx, nz)));
                crowdMid.add(x + nx * BANK_W / 2, z + nz * BANK_W / 2);
                next += TERRACE_SCALE;
            }
            run += len;
        }
    }

    private void crowdStretch(MeshPartBuilder p, float centre, boolean treads) {
        int n = g.n, mid = 0;
        for (int i = 1; i < n; i++) if (lapGap(g.dist[i], centre) < lapGap(g.dist[mid], centre)) mid = i;
        int side = g.outsideSide(mid);
        boolean[] wall = side > 0 ? wallPos : wallNeg;
        float[] off = side > 0 ? barrierPos : barrierNeg;
        float stepD = BANK_W / STEPS, stepH = (BANK_TOP - WALL_H) / STEPS;
        float vSpan = stepH / (CROWD_TILE * 0.5f); // the texture is twice as wide as tall
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            if (!wall[i] || !wall[j] || lapGap(g.dist[i], centre) > CROWD_LEN || lapGap(g.dist[j], centre) > CROWD_LEN) continue;
            float outI = side * (off[i] + WALL_T + BANK_W), outJ = side * (off[j] + WALL_T + BANK_W);
            // never climb over another part of the circuit that runs close to the wall
            if (!g.clearOfRoad(g.ox(i, outI), g.oz(i, outI), g.hw + 0.7f) || !g.clearOfRoad(g.ox(j, outJ), g.oz(j, outJ), g.hw + 0.7f)) continue;
            if (!treads) {
                float midI = side * (off[i] + WALL_T + BANK_W / 2), midJ = side * (off[j] + WALL_T + BANK_W / 2);
                crowdMid.add(g.ox(i, midI), g.oz(i, midI));
                crowdMid.add((g.ox(i, midI) + g.ox(j, midJ)) / 2, (g.oz(i, midI) + g.oz(j, midJ)) / 2);
            }
            float u0 = g.dist[i] / CROWD_TILE, u1 = u0 + segLen(i, j) / CROWD_TILE;
            float fx = g.nx[i] * -side, fz = g.nz[i] * -side;
            for (int k = 0; k < STEPS; k++) {
                float dI = side * (off[i] + WALL_T + 0.02f + k * stepD), dJ = side * (off[j] + WALL_T + 0.02f + k * stepD);
                float nI = dI + side * stepD, nJ = dJ + side * stepD;
                float y0 = WALL_H + k * stepH, y1 = y0 + stepH;
                if (treads) {
                    quad(p, g.ox(i, dI), y1, g.oz(i, dI), g.ox(j, dJ), y1, g.oz(j, dJ),
                            g.ox(j, nJ), y1, g.oz(j, nJ), g.ox(i, nI), y1, g.oz(i, nI), 0, 1, 0);
                } else {
                    float v0 = (k * 0.37f) % 1f, shift = k * 0.41f; // rows and columns must not line up from tier to tier
                    quadUV(p, g.ox(i, dI), y0, g.oz(i, dI), g.ox(j, dJ), y0, g.oz(j, dJ),
                            g.ox(j, dJ), y1, g.oz(j, dJ), g.ox(i, dI), y1, g.oz(i, dI), fx, 0, fz,
                            u0 + shift, u1 + shift, v0 + vSpan, v0);
                }
            }
        }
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
