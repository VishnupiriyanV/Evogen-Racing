package evogen.client.games.race;

import evogen.client.three.Scene3D;

/**
 * The height of the drawn track surface under a point, for standing a car on it: the ground ({@link Terrain}) plus
 * the strip on top of it, the asphalt ({@link TrackDressing#Y_ROAD}) or a kerb, which rises across its width. The
 * cars used to stand on the bare ground, 0.02 under the asphalt and up to 0.06 under a kerb, so the bottom of every
 * tyre was buried in the road. Off the road (grass, gravel) the surface is the ground itself.
 * Finding the nearest centreline segment is a local search from the last answer for the same car, as cars move a
 * little each frame; a full search runs only when that answer drifts off the road.
 */
final class RoadSurface {
    /** Segments either side of the last answer searched each time. */
    private static final int WINDOW = 6;
    private final CircuitGeometry g;
    private final Terrain terrain;
    private final boolean[] kerb;
    private final float kerbIn, kerbOut;

    RoadSurface(CircuitGeometry g, Terrain terrain, boolean[] kerb) {
        this.g = g;
        this.terrain = terrain;
        this.kerb = kerb;
        this.kerbIn = g.hw - TrackDressing.LINE_OUT;
        this.kerbOut = g.hw + TrackDressing.KERB_OUT;
        edgeL = new float[g.n];
        edgeR = new float[g.n];
        for (int i = 0; i < g.n; i++) {
            edgeL[i] = terrain.at(g.ox(i, -g.hw), g.oz(i, -g.hw));
            edgeR[i] = terrain.at(g.ox(i, g.hw), g.oz(i, g.hw));
        }
    }

    /**
     * The ground under the road's two edges at every centreline point: the road is drawn as one quad across, so
     * between its corners its height is the blend of these four (the smoothed ground grid under the middle of a quad
     * on a crest can be lower than the drawn road, and the car sank into it).
     */
    private final float[] edgeL, edgeR;

    /** Height of the drawn road (without Y_ROAD) at (x, z) on segment seg. */
    private float roadGround(int seg, float x, float z) {
        int j = (seg + 1) % g.n;
        float ex = g.x[j] - g.x[seg], ez = g.z[j] - g.z[seg];
        float l2 = ex * ex + ez * ez;
        float t = l2 < 1e-9f ? 0 : Math.max(0, Math.min(1, ((x - g.x[seg]) * ex + (z - g.z[seg]) * ez) / l2));
        float px = g.x[seg] + ex * t, pz = g.z[seg] + ez * t;
        float nx = g.nx[seg] + (g.nx[j] - g.nx[seg]) * t, nz = g.nz[seg] + (g.nz[j] - g.nz[seg]) * t;
        float side = (x - px) * nx + (z - pz) * nz;
        float u = Math.max(0, Math.min(1, (side + g.hw) / (2 * g.hw)));
        float a = edgeL[seg] + (edgeR[seg] - edgeL[seg]) * u, b = edgeL[j] + (edgeR[j] - edgeL[j]) * u;
        return a + (b - a) * t;
    }

    /** The segment nearest (x, z), starting from {@code hint} (any value; a bad one costs a full search). */
    int nearest(int hint, float x, float z) {
        if (hint >= 0 && hint < g.n) {
            int best = hint;
            float bestD = Float.MAX_VALUE;
            for (int k = -WINDOW; k <= WINDOW; k++) {
                int i = Math.floorMod(hint + k, g.n);
                float d = distance2(i, x, z);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            if (bestD <= kerbOut * kerbOut * 4) return best;
        }
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < g.n; i++) {
            float d = distance2(i, x, z);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /** Height of the surface at (x, z), whose nearest segment is {@code seg}. */
    float height(int seg, float x, float z) {
        float ground = terrain.at(x, z);
        float d = (float) Math.sqrt(distance2(seg, x, z));
        if (d <= kerbIn) return Math.max(ground, roadGround(seg, x, z)) + TrackDressing.Y_ROAD;
        int next = (seg + 1) % g.n;
        if (d <= kerbOut && (kerb[seg] || kerb[next])) {
            return ground + TrackDressing.Y_KERB + TrackDressing.KERB_RISE * (d - kerbIn) / (kerbOut - kerbIn);
        }
        // the qualifying paddock's floor (RaceScene3D.paddockFloor: on the ground at every vertex)
        if (g.track.inPaddock(Math.round(x / Scene3D.UNIT), Math.round(-z / Scene3D.UNIT))) return ground + RaceScene3D.PADDOCK_TOP;
        return ground;
    }

    private float distance2(int i, float x, float z) {
        int j = (i + 1) % g.n;
        float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
        float l2 = ex * ex + ez * ez;
        float t = l2 < 1e-9f ? 0 : Math.max(0, Math.min(1, ((x - g.x[i]) * ex + (z - g.z[i]) * ez) / l2));
        float px = g.x[i] + ex * t - x, pz = g.z[i] + ez * t - z;
        return px * px + pz * pz;
    }
}
