package party.netclient.bot;

import party.common.game.race.Buttons;
import party.common.game.race.CarSim;
import party.common.game.race.CarState;
import party.common.game.race.Track;

/**
 * The race bot's hands and feet, with no networking in it so it can be tested on a bare CarSim.
 *
 * Steering is pure pursuit: aim at a point a little way along the centreline (further at speed),
 * shifted sideways into this driver's lane. Because the aim point slides along the track instead of
 * being a fixed waypoint, a bot can never "miss" a point and loop back for it.
 *
 * Braking uses the same physics as CarSim: the corner radius ahead gives the fastest speed the grip
 * (or the plain turn rate) allows there, and the bot brakes when it could not slow down to that in the
 * distance left.
 */
public final class RaceDriver {
    private static final double TWO_PI = 2 * Math.PI;
    private static final double BINARY_TO_RAD = TWO_PI / 65536.0;
    /** Aim point distance: base plus a bit per px/tick of speed. */
    private static final double AIM_BASE = 34, AIM_PER_SPEED = 7;
    /** How far ahead to look for bends, beyond the braking distance itself. */
    private static final double SCAN_MARGIN = 60, SCAN_STEP = 16;
    /** Points either side used to measure a bend's radius. */
    private static final double CURVE_SPAN = 36;
    /** Brake a little earlier than the physics allows; bots that brake on the limit overshoot. */
    private static final double BRAKE_USE = 0.8;
    private static final double SPEED_SLACK = 0.15;
    /** Overtaking: a car this close ahead, and roughly in our lane, makes us switch sides. */
    private static final double BLOCK_AHEAD = 70, BLOCK_SIDE = 18;
    private static final int LANE_HOLD_TICKS = 45;

    private final Track track;
    private final double baseLane;   // fraction of the half width, -1 = right edge .. 1 = left edge
    private final double nerve;      // corner speed factor: 0.92 careful .. 1.04 brave
    private double lane;
    private int laneHold;
    private int seg = -1;            // the centreline segment the car is on (tracked locally)

    public RaceDriver(Track track, double baseLane, double nerve) {
        this.track = track;
        this.baseLane = baseLane;
        this.lane = baseLane;
        this.nerve = nerve;
    }

    /**
     * Buttons for this tick. others holds the other cars' positions in px as {x0, y0, x1, y1, ...},
     * count of them in otherCount (pass 0 when unknown).
     */
    public int drive(CarState s, double[] others, int otherCount) {
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double speed = s.speed / 65536.0;
        follow(px, py);
        double along = projection(px, py);
        pickLane(px, py, s, others, otherCount, along);

        double[] aim = pointAt(along + AIM_BASE + AIM_PER_SPEED * Math.max(0, speed), lane);
        double want = Math.atan2(aim[1] - py, aim[0] - px);
        double have = s.heading * BINARY_TO_RAD;
        double err = wrap(want - have);

        int b = 0;
        // only steer if one tick of turning brings us closer than doing nothing: this is what stops the
        // left-right-left chatter a plain dead zone produces
        double oneTick = turnPerTick(Math.abs(speed)) * BINARY_TO_RAD;
        if (Math.abs(err) > oneTick * 1.5) b |= err > 0 ? Buttons.LEFT : Buttons.RIGHT;

        double target = safeSpeed(along, Math.max(0, speed));
        if (speed > target + SPEED_SLACK) b |= Buttons.BRAKE;
        else if (speed < target) b |= Buttons.THROTTLE | Buttons.ACTION;
        return b;
    }

    /** Keeps seg on the segment nearest the car, searching only nearby so crossings cannot confuse it. */
    private void follow(double px, double py) {
        int n = track.xs.length;
        if (seg < 0) {
            seg = track.nearestSegment((int) px, (int) py);
            return;
        }
        int best = seg;
        double bestD = Double.MAX_VALUE;
        for (int k = -2; k <= 6; k++) {
            int i = Math.floorMod(seg + k, n);
            double d = distToSegment(px, py, i);
            if (d < bestD) { bestD = d; best = i; }
        }
        // a big knock can leave us far from where we were; then do the full search once
        if (bestD > track.halfWidth * 3.0) best = track.nearestSegment((int) px, (int) py);
        seg = best;
    }

    /** Distance along the centreline (from point 0) of the car's projection onto seg. */
    private double projection(double px, double py) {
        int j = (seg + 1) % track.xs.length;
        double ax = track.xs[seg], ay = track.ys[seg];
        double dx = track.xs[j] - ax, dy = track.ys[j] - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / len2, 0, 1);
        return startOf(seg) + t * Math.sqrt(len2);
    }

    private void pickLane(double px, double py, CarState s, double[] others, int count, double along) {
        if (laneHold > 0) {
            laneHold--;
            return;
        }
        double hx = Math.cos(s.heading * BINARY_TO_RAD), hy = Math.sin(s.heading * BINARY_TO_RAD);
        for (int i = 0; i < count; i++) {
            double dx = others[2 * i] - px, dy = others[2 * i + 1] - py;
            double ahead = dx * hx + dy * hy, side = -dx * hy + dy * hx;   // side > 0: on our left
            if (ahead > 0 && ahead < BLOCK_AHEAD && Math.abs(side) < BLOCK_SIDE) {
                // pass on the side with more room
                lane = side > 0 ? -0.55 : 0.55;
                laneHold = LANE_HOLD_TICKS;
                return;
            }
        }
        lane += (baseLane - lane) * 0.05;
    }

    /** The fastest speed now from which we can still make every bend in braking range. */
    private double safeSpeed(double along, double speed) {
        double brake = CarSim.BRAKE / 65536.0 * BRAKE_USE;
        double top = CarSim.DRS_MAX_SPEED / 65536.0;
        double reach = speed * speed / (2 * brake) + SCAN_MARGIN;
        double best = top;
        for (double d = 0; d <= reach; d += SCAN_STEP) {
            double v = cornerSpeed(along + d) * nerve;
            // v^2 = u^2 - 2 a d  ->  the speed now that slows to v in d
            best = Math.min(best, Math.sqrt(v * v + 2 * brake * d));
        }
        return best;
    }

    /** Fastest speed (px/tick) that can follow the centreline's curve at that distance. */
    private double cornerSpeed(double at) {
        double[] a = pointAt(at - CURVE_SPAN, 0), m = pointAt(at, 0), c = pointAt(at + CURVE_SPAN, 0);
        double r = circumradius(a, m, c);
        if (Double.isInfinite(r)) return CarSim.DRS_MAX_SPEED / 65536.0;
        // turn rate limit: omega = TURN_RATE (rad/tick) at speeds above TURN_FULL_SPEED, so v <= omega * r
        double v = CarSim.TURN_RATE * BINARY_TO_RAD * r;
        // grip limit: v * omega <= 0.2 px/tick^2 with omega = v / r  ->  v <= sqrt(0.2 r)
        if (track.gripLimited) v = Math.min(v, Math.sqrt(CarSim.GRIP_TURN_K * BINARY_TO_RAD / 65536.0 * r));
        return v;
    }

    private double turnPerTick(double speed) {
        double turn = CarSim.TURN_RATE * Math.min(speed * 65536, CarSim.TURN_FULL_SPEED) / CarSim.TURN_FULL_SPEED;
        if (track.gripLimited && speed > 0) turn = Math.min(turn, CarSim.GRIP_TURN_K / (speed * 65536));
        return turn;
    }

    /** Point at a distance along the centreline, moved sideways by lane * half width (left positive). */
    private double[] pointAt(double dist, double laneFrac) {
        double total = startOf(track.xs.length);
        dist = ((dist % total) + total) % total;
        int n = track.xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double dx = track.xs[j] - track.xs[i], dy = track.ys[j] - track.ys[i];
            double len = Math.hypot(dx, dy);
            if (dist <= len || i == n - 1) {
                double t = len == 0 ? 0 : Math.min(1, dist / len);
                double x = track.xs[i] + dx * t, y = track.ys[i] + dy * t;
                if (len > 0 && laneFrac != 0) {
                    double off = laneFrac * track.halfWidth;
                    x += -dy / len * off;
                    y += dx / len * off;
                }
                return new double[] {x, y};
            }
            dist -= len;
        }
        return new double[] {track.xs[0], track.ys[0]};
    }

    private double[] starts;

    /** Distance along the centreline to point i (i == n gives the lap length). */
    private double startOf(int i) {
        if (starts == null) {
            int n = track.xs.length;
            starts = new double[n + 1];
            for (int k = 0; k < n; k++) {
                int j = (k + 1) % n;
                starts[k + 1] = starts[k] + Math.hypot(track.xs[j] - track.xs[k], track.ys[j] - track.ys[k]);
            }
        }
        return starts[i];
    }

    private double distToSegment(double px, double py, int i) {
        int j = (i + 1) % track.xs.length;
        double ax = track.xs[i], ay = track.ys[i], dx = track.xs[j] - ax, dy = track.ys[j] - ay;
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
