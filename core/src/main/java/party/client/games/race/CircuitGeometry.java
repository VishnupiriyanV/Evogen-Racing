package party.client.games.race;

import java.util.ArrayList;
import java.util.List;
import party.client.three.Scene3D;
import party.common.game.race.Track;

/**
 * The circuit's drawn centreline in world units (x, z): a Catmull-Rom render path with a unit normal,
 * the distance along the lap and the signed corner radius at every vertex. Everything trackside
 * (kerbs, gravel, barriers, towers, TV cameras) is placed from this, render-only.
 */
final class CircuitGeometry {
    private static final float U = Scene3D.UNIT;
    /** Longest render segment in sim px before the spline subdivides it. */
    private static final float SUBDIVIDE_PX = 30;
    /** Half the arc used to measure a corner's radius, world units: long enough to ignore jitter. */
    private static final float CURVE_WINDOW = 2.5f;

    final Track track;
    final int n;
    /** Vertex positions (x, z), and the normal (nx, nz) pointing to the "positive offset" side. */
    final float[] x, z, nx, nz;
    /** Distance along the lap at each vertex, world units; total = lap length. */
    final float[] dist;
    final float length;
    /** Corner radius (world units) at each vertex; positive when the road bends towards +normal. */
    final float[] radius;
    final float hw;

    CircuitGeometry(Track track) {
        this.track = track;
        this.hw = track.halfWidth * U;
        List<float[]> pts = renderPath(track);
        n = pts.size();
        x = new float[n];
        z = new float[n];
        for (int i = 0; i < n; i++) {
            x[i] = pts.get(i)[0];
            z[i] = pts.get(i)[1];
        }
        nx = new float[n];
        nz = new float[n];
        for (int i = 0; i < n; i++) {
            int p = (i - 1 + n) % n, q = (i + 1) % n;
            float dx = x[q] - x[p], dz = z[q] - z[p];
            float len = (float) Math.hypot(dx, dz);
            nx[i] = -dz / len;
            nz[i] = dx / len;
        }
        dist = new float[n];
        float d = 0;
        for (int i = 0; i < n; i++) {
            dist[i] = d;
            int j = (i + 1) % n;
            d += (float) Math.hypot(x[j] - x[i], z[j] - z[i]);
        }
        length = d;
        radius = new float[n];
        for (int i = 0; i < n; i++) radius[i] = cornerRadius(i);
    }

    private static List<float[]> renderPath(Track t) {
        int n = t.xs.length;
        List<float[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int i0 = (i - 1 + n) % n, i2 = (i + 1) % n, i3 = (i + 2) % n;
            float len = (float) Math.hypot(t.xs[i2] - t.xs[i], t.ys[i2] - t.ys[i]);
            int steps = Math.max(1, (int) (len / SUBDIVIDE_PX));
            for (int k = 0; k < steps; k++) {
                float s = k / (float) steps;
                out.add(new float[] {
                        catmull(t.xs[i0], t.xs[i], t.xs[i2], t.xs[i3], s) * U,
                        -catmull(t.ys[i0], t.ys[i], t.ys[i2], t.ys[i3], s) * U});
            }
        }
        return out;
    }

    private static float catmull(float p0, float p1, float p2, float p3, float t) {
        return 0.5f * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t);
    }

    /** Signed radius from the change of direction over a short window around vertex i. */
    private float cornerRadius(int i) {
        int a = i, b = i;
        float back = 0, ahead = 0;
        while (back < CURVE_WINDOW && a != (i + 1) % n) {
            int p = (a - 1 + n) % n;
            back += (float) Math.hypot(x[a] - x[p], z[a] - z[p]);
            a = p;
        }
        while (ahead < CURVE_WINDOW && b != (i - 1 + n) % n) {
            int q = (b + 1) % n;
            ahead += (float) Math.hypot(x[q] - x[b], z[q] - z[b]);
            b = q;
        }
        float h1 = (float) Math.atan2(z[i] - z[a], x[i] - x[a]);
        float h2 = (float) Math.atan2(z[b] - z[i], x[b] - x[i]);
        float turn = h2 - h1;
        while (turn > Math.PI) turn -= (float) (2 * Math.PI);
        while (turn < -Math.PI) turn += (float) (2 * Math.PI);
        if (Math.abs(turn) < 1e-4f) return Float.POSITIVE_INFINITY;
        return (back + ahead) / turn;
    }

    /**
     * Which side (+1 = +normal, -1 = -normal) is the outside of the corner at vertex i. With
     * normal = (-dz, dx), a turn with positive angle in (x, z) bends towards +normal.
     */
    int outsideSide(int i) {
        return radius[i] > 0 ? -1 : 1;
    }

    float absRadius(int i) {
        return Math.abs(radius[i]);
    }

    /** World x / z of the point offset from vertex i by d along its normal. */
    float ox(int i, float d) { return x[i] + nx[i] * d; }
    float oz(int i, float d) { return z[i] + nz[i] * d; }

    /** True if no part of the simulated road centreline comes within margin (world units). */
    boolean clearOfRoad(float wx, float wz, float margin) {
        int px = (int) (wx / U), py = (int) (-wz / U);
        long m = (long) (margin / U);
        int count = track.xs.length;
        for (int i = 0; i < count; i++) {
            int j = (i + 1) % count;
            if (Track.distSqToSegment(px, py, track.xs[i], track.ys[i], track.xs[j], track.ys[j]) < m * m) return false;
        }
        return true;
    }

    /** Index of the render vertex nearest to a world point. */
    int nearestVertex(float wx, float wz) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            float dx = x[i] - wx, dz = z[i] - wz, d = dx * dx + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }
}
