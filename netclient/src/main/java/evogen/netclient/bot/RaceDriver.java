package evogen.netclient.bot;

import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.PitLane;
import evogen.common.game.race.Track;

public final class RaceDriver {
    private static final double TWO_PI = 2 * Math.PI;
    private static final double BINARY_TO_RAD = TWO_PI / 65536.0;
    private static final double AIM_BASE = 34, AIM_PER_SPEED = 7;
    private static final double SCAN_MARGIN = 60, SCAN_STEP = 16;
    private static final double CURVE_SPAN = 36;
    private static final double BRAKE_USE = 0.8;
    private static final double SPEED_SLACK = 0.15;
    private static final double BLOCK_AHEAD = 70, BLOCK_SIDE = 18;
    private static final int LANE_HOLD_TICKS = 45;
    private static final double BOX_APPROACH_PX = 24, BOX_CRAWL = 1.0, PIT_MARGIN = 0.2;
    private static final int BOX_SLACK = 4;

    private final Track track;
    /** The line being followed: the centreline, or the pit route (centreline with the pit lane in place of the straight). */
    private int[] pathX, pathY;
    private final int[] mainX, mainY;
    private int[] pitRouteX, pitRouteY;
    /** Pit route indices below this are the pit lane; the main-road part of the straight is cut out. */
    private int pitPoints;
    private int pitSpanFrom = -1, pitSpanTo = -1;
    private double boxAlong;
    private int pitLap = -1, stallIdx;
    private boolean pitting, served;
    private double wearKeep = 1;
    private final double baseLane;
    private final double nerve;
    private double lane;
    private int laneHold;
    private int seg = -1;

    public RaceDriver(Track track, double baseLane, double nerve) {
        this.track = track;
        this.mainX = track.xs;
        this.mainY = track.ys;
        this.pathX = mainX;
        this.pathY = mainY;
        if (track.tyres && track.pitXs.length > 1) buildPitRoute();
        this.baseLane = baseLane;
        this.lane = baseLane;
        this.nerve = nerve;
    }

    /** Pit once, while on lap {@code lap} (0-based; the pit lane is at the line). -1 = never. */
    public void planPitStop(int lap) {
        planPitStop(lap, 0);
    }

    /** As above, stopping in pit stall {@code stall} (so team-mates pitting on the same lap do not queue). */
    public void planPitStop(int lap, int stall) {
        pitLap = pitRouteX == null ? -1 : lap;
        if (pitRouteX != null) {
            stallIdx = Math.floorMod(stall, track.pitStallX.length);
            boxAlong = alongPitRoute(track.pitStallX[stallIdx], track.pitStallY[stallIdx]);
        }
    }

    public boolean pitting() { return pitting; }

    private double lastTarget;

    /** The speed (px/tick) the driver aimed for on the last tick: at or above top speed means a straight ahead. */
    public double lastTargetSpeed() { return lastTarget; }

    public int drive(CarState s, double[] others, int otherCount) {
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double speed = s.speed / 65536.0;
        wearKeep = 1 - (double) s.tyreWear / CarSim.WEAR_MAX * CarSim.WEAR_GRIP_LOSS / 65536.0;
        if (track.wet()) wearKeep *= CarSim.WET_GRIP / 65536.0;
        managePit(s, px, py);
        if (pitting && !served && Math.hypot(px - track.pitStallX[stallIdx], py - track.pitStallY[stallIdx]) <= PitLane.BOX_RADIUS - BOX_SLACK) {
            // brake to a stop in the box (coasting at crawl speed could roll past the stall) and wait for new tyres
            return s.speed > 0 ? Buttons.BRAKE : 0;
        }
        follow(px, py);
        double along = projection(px, py);
        pickLane(px, py, s, others, otherCount, along);

        double[] aim = pointAt(along + AIM_BASE + AIM_PER_SPEED * Math.max(0, speed), lane);
        double want = Math.atan2(aim[1] - py, aim[0] - px);
        double have = s.heading * BINARY_TO_RAD;
        double err = wrap(want - have);

        int b = 0;
        double oneTick = turnPerTick(Math.abs(speed)) * BINARY_TO_RAD;
        if (Math.abs(err) > oneTick * 1.5) b |= err > 0 ? Buttons.LEFT : Buttons.RIGHT;

        double target = safeSpeed(along, Math.max(0, speed));
        lastTarget = target;
        if (speed > target + SPEED_SLACK) b |= Buttons.BRAKE;
        else if (speed < target) b |= Buttons.THROTTLE | Buttons.ACTION;
        return b;
    }

    private void managePit(CarState s, double px, double py) {
        if (pitRouteX == null) return;
        if (!pitting && !served && s.lap == pitLap && !onStraight(px, py)) {
            usePath(pitRouteX, pitRouteY);
            pitting = true;
        }
        if (pitting && !served && s.tyreWear == 0 && s.pitTicks == 0 && s.speed == 0
                && Math.hypot(px - track.pitStallX[stallIdx], py - track.pitStallY[stallIdx]) <= PitLane.BOX_RADIUS) {
            served = true;
        }
        if (pitting && served && seg >= pitPoints) {
            usePath(mainX, mainY);
            pitting = false;
        }
    }

    /** Near the start/finish straight the pit route and the road overlap: only switch away from it. */
    private boolean onStraight(double px, double py) {
        int i = nearest(mainX, mainY, px, py);
        int n = mainX.length, span = Math.floorMod(pitSpanTo - pitSpanFrom, n);
        return Math.floorMod(i - pitSpanFrom, n) <= span + 1 || Math.floorMod(pitSpanFrom - i, n) <= 2;
    }

    private void usePath(int[] xs, int[] ys) {
        pathX = xs;
        pathY = ys;
        starts = null;
        seg = -1;
    }

    private void buildPitRoute() {
        int n = mainX.length, m = track.pitXs.length;
        int from = track.nearestSegment(track.pitXs[0], track.pitYs[0]);
        int to = (track.nearestSegment(track.pitXs[m - 1], track.pitYs[m - 1]) + 1) % n;
        int keep = Math.floorMod(from - to, n) + 1;
        pitRouteX = new int[m + keep];
        pitRouteY = new int[m + keep];
        for (int k = 0; k < m; k++) {
            pitRouteX[k] = track.pitXs[k];
            pitRouteY[k] = track.pitYs[k];
        }
        for (int k = 0; k < keep; k++) {
            pitRouteX[m + k] = mainX[(to + k) % n];
            pitRouteY[m + k] = mainY[(to + k) % n];
        }
        pitPoints = m;
        pitSpanFrom = from;
        pitSpanTo = to;
        boxAlong = alongPitRoute(track.pitBoxX, track.pitBoxY);
    }

    private double alongPitRoute(int x, int y) {
        int i = nearest(pitRouteX, pitRouteY, x, y);
        double along = 0;
        for (int k = 0; k < i; k++) along += Math.hypot(pitRouteX[k + 1] - pitRouteX[k], pitRouteY[k + 1] - pitRouteY[k]);
        double dx = pitRouteX[i + 1] - pitRouteX[i], dy = pitRouteY[i + 1] - pitRouteY[i], len = Math.hypot(dx, dy);
        return along + (len == 0 ? 0 : Math.max(0, ((x - pitRouteX[i]) * dx + (y - pitRouteY[i]) * dy) / len));
    }

    private static int nearest(int[] xs, int[] ys, double px, double py) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < xs.length; i++) {
            int j = (i + 1) % xs.length;
            double d = segDist(px, py, xs[i], ys[i], xs[j], ys[j]);
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    private static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / len2, 0, 1);
        return Math.hypot(px - ax - t * dx, py - ay - t * dy);
    }

    private void follow(double px, double py) {
        int n = pathX.length;
        if (seg < 0) {
            seg = nearest(pathX, pathY, px, py);
            return;
        }
        int best = seg;
        double bestD = Double.MAX_VALUE;
        for (int k = -2; k <= 6; k++) {
            int i = Math.floorMod(seg + k, n);
            double d = distToSegment(px, py, i);
            if (d < bestD) { bestD = d; best = i; }
        }
        if (bestD > track.halfWidth * 3.0) best = nearest(pathX, pathY, px, py);
        seg = best;
    }

    private double projection(double px, double py) {
        int j = (seg + 1) % pathX.length;
        double ax = pathX[seg], ay = pathY[seg];
        double dx = pathX[j] - ax, dy = pathY[j] - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / len2, 0, 1);
        return startOf(seg) + t * Math.sqrt(len2);
    }

    private void pickLane(double px, double py, CarState s, double[] others, int count, double along) {
        if (pitting) {
            lane = 0; // the pit lane is narrow: stay on its centre line
            laneHold = 0;
            return;
        }
        if (laneHold > 0) {
            laneHold--;
            return;
        }
        double hx = Math.cos(s.heading * BINARY_TO_RAD), hy = Math.sin(s.heading * BINARY_TO_RAD);
        for (int i = 0; i < count; i++) {
            double dx = others[2 * i] - px, dy = others[2 * i + 1] - py;
            double ahead = dx * hx + dy * hy, side = -dx * hy + dy * hx;
            if (ahead > 0 && ahead < BLOCK_AHEAD && Math.abs(side) < BLOCK_SIDE) {
                lane = side > 0 ? -0.55 : 0.55;
                laneHold = LANE_HOLD_TICKS;
                return;
            }
        }
        lane += (baseLane - lane) * 0.05;
    }

    private double safeSpeed(double along, double speed) {
        double brake = CarSim.BRAKE / 65536.0 * BRAKE_USE;
        double top = CarSim.DRS_MAX_SPEED / 65536.0;
        double reach = speed * speed / (2 * brake) + SCAN_MARGIN;
        double best = top;
        for (double d = 0; d <= reach; d += SCAN_STEP) {
            double v = Math.min(cornerSpeed(along + d) * nerve, pitLimit(along + d));
            // v^2 = u^2 - 2 a d  ->  the speed now that slows to v in d
            best = Math.min(best, Math.sqrt(v * v + 2 * brake * d));
        }
        return best;
    }

    /** On the pit route: the pit speed limit in the lane, and a crawl into the box until the stop is served. */
    private double pitLimit(double at) {
        if (!pitting) return Double.MAX_VALUE;
        double total = startOf(pathX.length);
        double d = ((at % total) + total) % total;
        double laneEnd = startOf(pitPoints - 1);
        if (!served && Math.abs(d - boxAlong) < BOX_APPROACH_PX) return BOX_CRAWL;
        if (d <= laneEnd) return CarSim.PIT_MAX_SPEED / 65536.0 - PIT_MARGIN;
        return Double.MAX_VALUE;
    }

    private double cornerSpeed(double at) {
        double[] a = pointAt(at - CURVE_SPAN, 0), m = pointAt(at, 0), c = pointAt(at + CURVE_SPAN, 0);
        double r = circumradius(a, m, c);
        if (Double.isInfinite(r)) return CarSim.DRS_MAX_SPEED / 65536.0;
        // turn rate limit: omega = TURN_RATE (rad/tick) at speeds above TURN_FULL_SPEED, so v <= omega * r
        double v = CarSim.TURN_RATE * BINARY_TO_RAD * r;
        // grip limit: v * omega <= 0.2 px/tick^2 with omega = v / r  ->  v <= sqrt(0.2 r)
        if (track.gripLimited) v = Math.min(v, Math.sqrt(CarSim.GRIP_TURN_K * BINARY_TO_RAD / 65536.0 * r * wearKeep));
        return v;
    }

    private double turnPerTick(double speed) {
        // the nose always turns at the full rate; grip only limits where the car goes (it slides)
        return CarSim.TURN_RATE * Math.min(speed * 65536, CarSim.TURN_FULL_SPEED) / CarSim.TURN_FULL_SPEED;
    }

    private double[] pointAt(double dist, double laneFrac) {
        double total = startOf(pathX.length);
        dist = ((dist % total) + total) % total;
        int n = pathX.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double dx = pathX[j] - pathX[i], dy = pathY[j] - pathY[i];
            double len = Math.hypot(dx, dy);
            if (dist <= len || i == n - 1) {
                double t = len == 0 ? 0 : Math.min(1, dist / len);
                double x = pathX[i] + dx * t, y = pathY[i] + dy * t;
                if (len > 0 && laneFrac != 0) {
                    double off = laneFrac * track.halfWidth;
                    x += -dy / len * off;
                    y += dx / len * off;
                }
                return new double[] {x, y};
            }
            dist -= len;
        }
        return new double[] {pathX[0], pathY[0]};
    }

    private double[] starts;

    private double startOf(int i) {
        if (starts == null) {
            int n = pathX.length;
            starts = new double[n + 1];
            for (int k = 0; k < n; k++) {
                int j = (k + 1) % n;
                starts[k + 1] = starts[k] + Math.hypot(pathX[j] - pathX[k], pathY[j] - pathY[k]);
            }
        }
        return starts[i];
    }

    private double distToSegment(double px, double py, int i) {
        int j = (i + 1) % pathX.length;
        double ax = pathX[i], ay = pathY[i], dx = pathX[j] - ax, dy = pathY[j] - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / len2, 0, 1);
        return Math.hypot(px - ax - t * dx, py - ay - t * dy);
    }

    private static double circumradius(double[] a, double[] b, double[] c) {
        double ab = Math.hypot(b[0] - a[0], b[1] - a[1]);
        double bc = Math.hypot(c[0] - b[0], c[1] - b[1]);
        double ca = Math.hypot(a[0] - c[0], a[1] - c[1]);
        double cross = Math.abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]));
        return cross < 1e-6 ? Double.POSITIVE_INFINITY : ab * bc * ca / (2 * cross);
    }

    private static double wrap(double a) {
        return Math.atan2(Math.sin(a), Math.cos(a));
    }
}
