package evogen.common.game.race;

import java.util.SplittableRandom;
import evogen.common.math.FixedTrig;

/**
 * Kart mode (E-GAME-7): item boxes, the item draw and oil slicks. Run once per tick after the cars
 * have stepped and collided, by the server ({@code ItemBoxes}) and by {@link ReplaySim} with the
 * same seed, so a replay re-draws exactly the same items. Using an item is part of {@link CarSim}
 * (ACTION with an item in hand), so the driver's own client predicts it; picking one up and
 * hitting oil are decided here and reach the client in the next snapshot. Only tick differences
 * are used (respawn, slick age), so the server's absolute tick and a replay's tick from 0 agree.
 *
 * <p>Hidden information: only the server (and a replay) knows what a box gave. The item is part of
 * the driver's own-car snapshot block and of a private ITEM_GOT event; other drivers learn it only
 * from the public ITEM_USED event when it is used.
 */
public final class KartItems {
    public static final int NONE = 0, BOOST = 1, OIL = 2, SHIELD = 3;
    public static final String[] NAMES = {"", "BOOST", "OIL", "SHIELD"};

    /** Three rows of three boxes across the road, at these fractions of the lap (per mille) after the line. */
    static final int[] ROW_AT_PERMILLE = {300, 600, 850};
    static final int BOXES_PER_ROW = 3;
    /** Lateral box positions as per mille of the road half-width. */
    static final int[] ACROSS_PERMILLE = {-600, 0, 600};
    public static final int BOX_RADIUS = 16, RESPAWN_TICKS = 90;
    public static final int OIL_RADIUS = 14, OIL_LIFETIME_TICKS = 20 * 30, OIL_BEHIND_PX = 26, OIL_OWNER_GRACE_TICKS = 30;
    public static final int MAX_SLICKS = 16;
    /** Item odds (percent) for the leader and for the last car; positions in between are interpolated. */
    static final int BOOST_FIRST = 10, BOOST_LAST = 70, OIL_FIRST = 40, OIL_LAST = 20;
    /** An oil hit keeps a third of the speed and throws the car sideways by half of its old speed. */
    static final int OIL_KEEP_DIV = 3, OIL_SPIN_DIV = 2;

    /** What happened this tick, for the server to send (and tests to check). */
    public interface Listener {
        void got(int id, int item);
        void used(int id, int item, int x, int y);
        void oilHit(int id, int x, int y);
        void boxTaken(int box, int respawnTicks);
    }

    public final int[] boxX, boxY;
    private final int[] respawnAt;
    private final int[] oilX = new int[MAX_SLICKS], oilY = new int[MAX_SLICKS], oilBorn = new int[MAX_SLICKS], oilOwner = new int[MAX_SLICKS];
    private int slicks;
    private final SplittableRandom random;
    private final Track track;
    private final long[] rankKey = new long[RaceCodec.MAX_PLAYERS];

    /** The item draw's seed for one part: from the server seed, the part and the track (a replay has all three). */
    public static long seedFor(long seed, int part, int trackId) {
        return seed * 1_000_003L + part * 257L + trackId;
    }

    public KartItems(Track t, long seed) {
        this.track = t;
        this.random = new SplittableRandom(seed);
        int[][] boxes = boxPositions(t);
        boxX = boxes[0];
        boxY = boxes[1];
        respawnAt = new int[boxX.length];
    }

    /** Box centres for a track: deterministic from the centreline (integer only), the same on every machine. */
    public static int[][] boxPositions(Track t) {
        int n = t.xs.length;
        long[] start = new long[n + 1];
        for (int i = 0; i < n; i++) {
            long dx = t.xs[(i + 1) % n] - t.xs[i], dy = t.ys[(i + 1) % n] - t.ys[i];
            start[i + 1] = start[i] + CarCollisions.isqrt(dx * dx + dy * dy);
        }
        long lap = Math.max(1, start[n]);
        int line = t.nearestSegment(t.cpX[0], t.cpY[0]);
        int count = ROW_AT_PERMILLE.length * BOXES_PER_ROW;
        int[] bx = new int[count], by = new int[count];
        for (int r = 0; r < ROW_AT_PERMILLE.length; r++) {
            long at = Math.floorMod(start[line] + lap * ROW_AT_PERMILLE[r] / 1000, lap);
            int seg = 0;
            while (seg < n - 1 && start[seg + 1] <= at) seg++;
            long sx = t.xs[(seg + 1) % n] - t.xs[seg], sy = t.ys[(seg + 1) % n] - t.ys[seg];
            long len = Math.max(1, start[seg + 1] - start[seg]), pos = at - start[seg];
            for (int k = 0; k < BOXES_PER_ROW; k++) {
                long side = (long) t.halfWidth * ACROSS_PERMILLE[k] / 1000;
                bx[r * BOXES_PER_ROW + k] = (int) (t.xs[seg] + sx * pos / len - sy * side / len);
                by[r * BOXES_PER_ROW + k] = (int) (t.ys[seg] + sy * pos / len + sx * side / len);
            }
        }
        return new int[][] {bx, by};
    }

    public boolean boxLive(int box, int tick) { return tick >= respawnAt[box]; }
    public int slickCount() { return slicks; }
    public int slickX(int i) { return oilX[i]; }
    public int slickY(int i) { return oilY[i]; }

    /**
     * One tick. {@code cars[id]} is a car still racing (null for empty seats, finished or eliminated
     * cars); ids are visited in order so the random draws are the same on every run.
     */
    public void tick(int tick, CarState[] cars, Listener l) {
        for (int id = 0; id < cars.length; id++) {
            CarState c = cars[id];
            if (c == null || c.usedItem == NONE) continue;
            int x = c.x >> 16, y = c.y >> 16;
            if (c.usedItem == OIL) {
                x -= (FixedTrig.cos(c.heading) * OIL_BEHIND_PX) >> 16;
                y -= (FixedTrig.sin(c.heading) * OIL_BEHIND_PX) >> 16;
                addSlick(x, y, tick, id);
            }
            l.used(id, c.usedItem, x, y);
            c.usedItem = NONE;
        }
        for (int i = 0; i < slicks; ) {
            if (tick - oilBorn[i] >= OIL_LIFETIME_TICKS) { removeSlick(i); continue; }
            int hit = -1;
            for (int id = 0; id < cars.length && hit < 0; id++) {
                CarState c = cars[id];
                if (c == null || (id == oilOwner[i] && tick - oilBorn[i] < OIL_OWNER_GRACE_TICKS)) continue;
                long dx = (c.x >> 16) - oilX[i], dy = (c.y >> 16) - oilY[i];
                if (dx * dx + dy * dy <= (long) OIL_RADIUS * OIL_RADIUS) hit = id;
            }
            if (hit < 0) { i++; continue; }
            CarState c = cars[hit];
            if (c.shieldTicks > 0) {
                c.shieldTicks = 0; // the shield soaks it up
            } else {
                int v = c.speed;
                c.speed = v / OIL_KEEP_DIV;
                // thrown away from the slick: to the right when it lies to the car's left (state only, no clock)
                long cross = (long) FixedTrig.cos(c.heading) * (oilY[i] - (c.y >> 16)) - (long) FixedTrig.sin(c.heading) * (oilX[i] - (c.x >> 16));
                c.lat += cross >= 0 ? -v / OIL_SPIN_DIV : v / OIL_SPIN_DIV;
            }
            l.oilHit(hit, oilX[i], oilY[i]);
            removeSlick(i);
        }
        int racing = 0;
        for (int id = 0; id < cars.length; id++) if (cars[id] != null) rankKey[racing++] = progress(cars[id]);
        for (int id = 0; id < cars.length; id++) {
            CarState c = cars[id];
            if (c == null || c.item != NONE) continue;
            for (int b = 0; b < boxX.length; b++) {
                if (tick < respawnAt[b]) continue;
                long dx = (c.x >> 16) - boxX[b], dy = (c.y >> 16) - boxY[b];
                if (dx * dx + dy * dy > (long) BOX_RADIUS * BOX_RADIUS) continue;
                respawnAt[b] = tick + RESPAWN_TICKS;
                c.item = draw(rank(progress(c), racing), racing);
                l.got(id, c.item);
                l.boxTaken(b, RESPAWN_TICKS);
                break;
            }
        }
    }

    /** 0 = leading. */
    private int rank(long key, int racing) {
        int ahead = 0;
        for (int i = 0; i < racing; i++) if (rankKey[i] > key) ahead++;
        return ahead;
    }

    /** Leaders mostly get defence (shield, oil), the back of the field mostly boosts. */
    int draw(int rank, int racing) {
        int f = racing <= 1 ? 500 : rank * 1000 / (racing - 1);
        int boost = BOOST_FIRST + (BOOST_LAST - BOOST_FIRST) * f / 1000;
        int oil = OIL_FIRST + (OIL_LAST - OIL_FIRST) * f / 1000;
        int r = random.nextInt(100);
        return r < boost ? BOOST : r < boost + oil ? OIL : SHIELD;
    }

    private long progress(CarState c) {
        int n = track.checkpointCount();
        long passed = (long) c.lap * n + Math.floorMod(c.nextCp - 1, n);
        long dx = (c.x >> 16) - track.cpX[c.nextCp], dy = (c.y >> 16) - track.cpY[c.nextCp];
        long dist = Math.min(CarCollisions.isqrt(dx * dx + dy * dy), (1L << 20) - 1);
        return (passed << 20) - dist;
    }

    private void addSlick(int x, int y, int tick, int owner) {
        if (slicks == MAX_SLICKS) removeSlick(0);
        oilX[slicks] = x;
        oilY[slicks] = y;
        oilBorn[slicks] = tick;
        oilOwner[slicks] = owner;
        slicks++;
    }

    private void removeSlick(int i) {
        for (int k = i + 1; k < slicks; k++) {
            oilX[k - 1] = oilX[k];
            oilY[k - 1] = oilY[k];
            oilBorn[k - 1] = oilBorn[k];
            oilOwner[k - 1] = oilOwner[k];
        }
        slicks--;
    }
}
