package evogen.client.games.race;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** The surface the cars stand on matches the strips TrackDressing draws, so no tyre is buried in the road. */
class RoadSurfaceTest {
    private static final float EPS = 1e-3f;

    private static RoadSurface surface(Track t, CircuitGeometry g, Terrain terrain, boolean kerbs) {
        boolean[] kerb = new boolean[g.n];
        Arrays.fill(kerb, kerbs);
        return new RoadSurface(g, terrain, kerb);
    }

    @Test
    void onTheAsphaltTheSurfaceIsTheDrawnRoad() {
        Track t = Tracks.MONZA;
        CircuitGeometry g = new CircuitGeometry(t);
        Terrain terrain = new Terrain(t, g);
        RoadSurface s = surface(t, g, terrain, false);
        for (int i = 0; i < g.n; i += 7) {
            float x = g.x[i] + g.nx[i] * g.hw * 0.5f, z = g.z[i] + g.nz[i] * g.hw * 0.5f;
            int seg = s.nearest(-1, x, z);
            // never under the ground, and on the drawn road's own height (its corners' blend) within a few mm
            float h = s.height(seg, x, z);
            assertTrue(h >= terrain.at(x, z) + TrackDressing.Y_ROAD - EPS, "under the ground at " + i);
            assertTrue(h <= terrain.at(x, z) + TrackDressing.Y_ROAD + 0.05f, "far above the ground at " + i);
        }
    }

    @Test
    void aKerbRisesToItsOuterEdge() {
        Track t = Tracks.NEON_LOOP;
        CircuitGeometry g = new CircuitGeometry(t);
        RoadSurface s = surface(t, g, new Terrain(t, g), true);
        int i = g.n / 3, j = i + 1;
        // across the middle of segment i, square to it (a vertex normal is the average of two segments)
        float ex = g.x[j] - g.x[i], ez = g.z[j] - g.z[i], len = (float) Math.hypot(ex, ez);
        float px = -ez / len, pz = ex / len, mx = (g.x[i] + g.x[j]) / 2, mz = (g.z[i] + g.z[j]) / 2;
        float inner = g.hw - TrackDressing.LINE_OUT + 0.01f, outer = g.hw + TrackDressing.KERB_OUT - 0.01f;
        float hIn = s.height(i, mx + px * inner, mz + pz * inner);
        float hOut = s.height(i, mx + px * outer, mz + pz * outer);
        assertTrue(hIn >= TrackDressing.Y_KERB - EPS, "kerb's inner edge " + hIn);
        assertEquals(TrackDressing.Y_KERB + TrackDressing.KERB_RISE, hOut, 0.005f);
    }

    @Test
    void theSearchFollowsACarRoundTheLap() {
        Track t = Tracks.SPA;
        CircuitGeometry g = new CircuitGeometry(t);
        RoadSurface s = surface(t, g, new Terrain(t, g), false);
        int hint = -1;
        for (int i = 0; i < g.n; i++) {
            hint = s.nearest(hint, g.x[i], g.z[i]);
            assertEquals(s.nearest(-1, g.x[i], g.z[i]), hint, "segment " + i);
        }
    }
}
