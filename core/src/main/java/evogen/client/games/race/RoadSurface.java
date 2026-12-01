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
        if (d <= kerbIn) return ground + TrackDressing.Y_ROAD;
        int next = (seg + 1) % g.n;
        if (d <= kerbOut && (kerb[seg] || kerb[next])) {
            return ground + TrackDressing.Y_KERB + TrackDressing.KERB_RISE * (d - kerbIn) / (kerbOut - kerbIn);
        }
        // the qualifying paddock's tarmac strip (RaceScene3D.buildPaddock: 0.02 thick at PADDOCK_Y 0.012)
        if (g.track.inPaddock(Math.round(x / Scene3D.UNIT), Math.round(-z / Scene3D.UNIT))) return ground + PADDOCK_TOP;
        return ground;
    }

    private static final float PADDOCK_TOP = 0.022f;

    private float distance2(int i, float x, float z) {
        int j = (i + 1) % g.n;
        float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i];
        float l2 = ex * ex + ez * ez;
        float t = l2 < 1e-9f ? 0 : Math.max(0, Math.min(1, ((x - g.x[i]) * ex + (z - g.z[i]) * ez) / l2));
        float px = g.x[i] + ex * t - x, pz = g.z[i] + ez * t - z;
        return px * px + pz * pz;
    }
}
