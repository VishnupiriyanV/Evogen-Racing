package evogen.client.games.race;

import evogen.client.three.Scene3D;
import evogen.common.game.race.Elevation;
import evogen.common.game.race.Track;

/**
 * The height of the circuit's ground in the 3D view (the simulation stays flat). A built-in circuit's
 * {@link Elevation} profile gives a height along the lap; every point of a {@link #CELL} grid takes the height of the
 * nearest centreline point and the grid is blurred {@link #BLUR_PASSES} times, so the grass rises and falls with the
 * road and two sections that run close at different heights meet in a slope, not a cliff. Heights are in world units
 * at the track's own scale (its lap in px over the real lap in metres), times EXAGGERATION.
 * Lookups are bilinear and clamp at the edge of the grid. A track without a profile is flat: every lookup is 0.
 */
final class Terrain {
    static final float CELL = 2f;
    private static final int BLUR_PASSES = 2;
    private static final float MARGIN = 20f;
    private static final float U = Scene3D.UNIT;

    final boolean flat;
    private float x0, z0;
    private int cols, rows;
    private float[] h;
    /** Distance (world units) from each grid point to the centreline, for the verge sink. */
    private float[] dist;
    private float roadHalf;
    /**
     * The grass dips under the road's edge: within VERGE_IN of the edge it is SINK lower, fading to the true ground by
     * VERGE_OUT. Road and grass are both on the ground, but their triangles differ in size, and on a curved slope
     * (round a hairpin on a hill) the grass between road vertices rose through the asphalt.
     */
    /**
     * Under TrackDressing's verge (which reaches the wall plus WALL_T plus VERGE_PAST_WALL, about 3.9 past the road edge)
     * the grid's grass is sunk out of sight; it rises back to the ground over the next few units.
     */
    private static final float SINK = 0.7f, VERGE_IN = 3.0f, VERGE_OUT = 6.5f;
    /**
     * Heights are drawn this many times the real ones. At true scale (a 17 % climb drawn as 17 %) the hills read as
     * gentle from the chase camera, which looks down on them; doubled-and-more they look like the climbs drivers
     * describe. The simulation is flat either way.
     */
    static final float EXAGGERATION = 2.4f;

    Terrain(Track track, CircuitGeometry g) {
        Elevation.Profile profile = Elevation.of(track.name);
        flat = profile == null;
        if (flat) return;
        double rawLap = 0;
        for (int i = 0; i < track.xs.length; i++) {
            int j = (i + 1) % track.xs.length;
            rawLap += Math.hypot(track.xs[j] - track.xs[i], track.ys[j] - track.ys[i]);
        }
        float unitsPerDecimetre = (float) (rawLap / profile.lapMetres() * U / 10.0) * EXAGGERATION;
        float[] vh = new float[g.n];
        for (int i = 0; i < g.n; i++) vh[i] = sample(profile, g.dist[i] / g.length) * unitsPerDecimetre;
        float lowest = Float.MAX_VALUE;
        for (float v : vh) lowest = Math.min(lowest, v);
        for (int i = 0; i < g.n; i++) vh[i] -= lowest;   // the lowest point of the lap sits at the old ground level
        roadHalf = g.hw;
        buildGrid(track, g, vh);
    }

    /** Catmull-Rom through the profile's points (gentler peaks than a cosine ease), at a lap fraction 0..1. */
    static float sample(Elevation.Profile p, float fraction) {
        int[] pm = p.permille(), dm = p.decimetres();
        float f = Math.max(0, Math.min(1000, fraction * 1000f));
        int k = 0;
        while (k + 2 < pm.length && pm[k + 1] < f) k++;
        int last = pm.length - 1;
        float a = dm[Math.max(0, k - 1)], b = dm[k], c = dm[Math.min(last, k + 1)], d = dm[Math.min(last, k + 2)];
        if (k == 0) a = dm[last - 1];                 // the lap is a loop: before the start is the end
        if (k + 2 > last) d = dm[1];
        float u = (f - pm[k]) / Math.max(1, pm[Math.min(last, k + 1)] - pm[k]);
        float v = 0.5f * (2 * b + (-a + c) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (-a + 3 * b - 3 * c + d) * u * u * u);
        float lo = Math.min(b, c), hi = Math.max(b, c);
        return Math.max(lo - (hi - lo) * 0.1f, Math.min(hi + (hi - lo) * 0.1f, v));   // no big overshoot between points
    }

    private void buildGrid(Track track, CircuitGeometry g, float[] vh) {
        float ww = track.worldW * U, wh = track.worldH * U;
        x0 = -MARGIN;
        z0 = MARGIN;
        cols = (int) Math.ceil((ww + 2 * MARGIN) / CELL) + 1;
        rows = (int) Math.ceil((wh + 2 * MARGIN) / CELL) + 1;
        h = new float[cols * rows];
        dist = new float[cols * rows];
        float[] out = new float[2];
        for (int r = 0; r < rows; r++) {
            float z = z0 - r * CELL;
            for (int c = 0; c < cols; c++) {
                nearest(g, vh, x0 + c * CELL, z, out);
                h[r * cols + c] = out[0];
                dist[r * cols + c] = out[1];
            }
        }
        float[] tmp = new float[h.length];
        for (int pass = 0; pass < BLUR_PASSES; pass++) {
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    float sum = 0;
                    int n = 0;
                    for (int dr = -1; dr <= 1; dr++) {
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = r + dr, cc = c + dc;
                            if (rr < 0 || cc < 0 || rr >= rows || cc >= cols) continue;
                            sum += h[rr * cols + cc];
                            n++;
                        }
                    }
                    tmp[r * cols + c] = sum / n;
                }
            }
            float[] swap = h;
            h = tmp;
            tmp = swap;
        }
    }

    /** Two parts of the lap this far apart along the lap are different roads (the two legs of a hairpin). */
    private static final float OTHER_ROAD_LAP = 40f;
    /** A different road farther than this does not bend the ground. */
    private static final float OTHER_ROAD_REACH = 30f;

    /**
     * out[0] = the ground height at (x, z), out[1] = distance to the nearest centreline point. The height is the
     * nearest road's, blended with the nearest *other* road's (another part of the lap, like a hairpin's other leg) by
     * distance: on a road it is that road's own height, halfway between two roads the average, so the ground between
     * them is a smooth bank. Taking the nearest road's height alone made a cliff along the midline between the two
     * legs of La Source once the hills were drawn steeper.
     */
    private static void nearest(CircuitGeometry g, float[] vh, float x, float z, float[] out) {
        float best = Float.MAX_VALUE, height = 0, along = 0;
        for (int i = 0; i < g.n; i++) {
            int j = (i + 1) % g.n;
            float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
            float l2 = ex * ex + ez * ez;
            float t = l2 < 1e-9f ? 0 : Math.max(0, Math.min(1, ((x - g.x[i]) * ex + (z - g.z[i]) * ez) / l2));
            float px = g.x[i] + ex * t - x, pz = g.z[i] + ez * t - z;
            float d2 = px * px + pz * pz;
            if (d2 < best) {
                best = d2;
                height = vh[i] + (vh[j] - vh[i]) * t;
                along = g.dist[i];
            }
        }
        float other = Float.MAX_VALUE, otherHeight = height;
        for (int i = 0; i < g.n; i++) {
            float gap = Math.abs(g.dist[i] - along);
            if (Math.min(gap, g.length - gap) < OTHER_ROAD_LAP) continue;
            int j = (i + 1) % g.n;
            float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
            float l2 = ex * ex + ez * ez;
            float t = l2 < 1e-9f ? 0 : Math.max(0, Math.min(1, ((x - g.x[i]) * ex + (z - g.z[i]) * ez) / l2));
            float px = g.x[i] + ex * t - x, pz = g.z[i] + ez * t - z;
            float d2 = px * px + pz * pz;
            if (d2 < other) {
                other = d2;
                otherHeight = vh[i] + (vh[j] - vh[i]) * t;
            }
        }
        float d1 = (float) Math.sqrt(best), d2 = (float) Math.sqrt(other);
        if (d2 < OTHER_ROAD_REACH) {
            // inverse-square weights, faded out as the other road gets farther than OTHER_ROAD_REACH
            float w = d1 * d1 / (d1 * d1 + d2 * d2) * (1f - d2 / OTHER_ROAD_REACH);
            height += (otherHeight - height) * w;
        }
        out[0] = height;
        out[1] = d1;
    }

    /** How far the grass sits under the true ground at (x, z): SINK at the road's edge, 0 away from it. */
    float verge(float x, float z) {
        if (flat) return 0;
        float d = lerpGrid(dist, x, z) - roadHalf;
        float k = Math.max(0, Math.min(1, (VERGE_OUT - d) / (VERGE_OUT - VERGE_IN)));
        return SINK * k * k * (3 - 2 * k);
    }

    /** Ground height (world units) at world (x, z). */
    float at(float x, float z) {
        if (flat) return 0;
        return lerpGrid(h, x, z);
    }

    private float lerpGrid(float[] grid, float x, float z) {
        float fc = Math.max(0, Math.min(cols - 1.001f, (x - x0) / CELL));
        float fr = Math.max(0, Math.min(rows - 1.001f, (z0 - z) / CELL));
        int c = (int) fc, r = (int) fr;
        float u = fc - c, v = fr - r;
        float a = grid[r * cols + c], b = grid[r * cols + c + 1], d = grid[(r + 1) * cols + c], e = grid[(r + 1) * cols + c + 1];
        return (a + (b - a) * u) * (1 - v) + (d + (e - d) * u) * v;
    }

    /** Ground height under a simulation position (px). */
    float atSim(float simX, float simY) { return at(simX * U, -simY * U); }

    /** Rise per unit run along the direction (dx, dz) (unit vector) at (x, z): the slope a car on it pitches by. */
    float grade(float x, float z, float dx, float dz) {
        if (flat) return 0;
        float e = CELL;
        return (at(x + dx * e, z + dz * e) - at(x - dx * e, z - dz * e)) / (2 * e);
    }
}
