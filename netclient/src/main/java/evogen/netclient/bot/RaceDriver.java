package evogen.netclient.bot;

import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.Tyres;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.Track;

public final class RaceDriver {
    private static final double TWO_PI = 2 * Math.PI;
    private static final double BINARY_TO_RAD = TWO_PI / 65536.0;
    /** Real scale: distances along the road that the driver judges by speed are their old values times this. */
    private static final double SCALE = CarSim.SCALE_NUM / (double) CarSim.SCALE_DEN;
    private static final double AIM_BASE = 34 * SCALE, AIM_PER_SPEED = 7;
    private static final double SCAN_MARGIN = 60 * SCALE, SCAN_STEP = 16;
    private static final double CURVE_SPAN = 36 * SCALE;
    private static final double BRAKE_USE = 0.8;
    /** Brake level (of Buttons.PEDAL_FULL) while turning. */
    private static final int TRAIL_BRAKE = 8;
    private static final double SPEED_SLACK = 0.15 * SCALE;
    private static final double LOOK_AHEAD = 160 * SCALE, LOOK_SIDE = 70;
    /** Following: keep this gap (centre to centre, a car is 30 px long) and close or open it by this much of the error per tick. */
    private static final double SAFE_GAP = 46 * SCALE, FOLLOW_GAIN = 0.1, CORRIDOR = 17;
    private static final double BLOCK_BASE = 40 * SCALE, BLOCK_PER_SPEED = 9, PASS_CLEARANCE = 22;
    /** A car this near along my length is alongside: never steer into it; keep SEPARATION px between centres. */
    private static final double ALONGSIDE = 36, SEPARATION = 26;
    private static final double MAX_LANE_FRAC = 0.75, LANE_RATE = 0.03;
    private static final int LANE_HOLD_TICKS = 30;

    private final Track track;
    /** The line being followed: the centreline. */
    private final int[] pathX, pathY;
    /** Grip left for cornering: 1, or the wet multiplier. */
    private final double gripKeep;
    /** The tyre rule: the grip the current set has left (Tyres.factor), so corners are taken slower on worn tyres. */
    private double tyreKeep = 1;
    private final double baseLane;
    private final double nerve;
    private double lane;
    private int laneHold;
    private int seg = -1;

    public RaceDriver(Track track, double baseLane, double nerve) {
        this.track = track;
        this.pathX = track.xs;
        this.pathY = track.ys;
        this.gripKeep = track.wet() ? CarSim.WET_GRIP / 65536.0 : 1;
        this.baseLane = baseLane;
        this.lane = baseLane;
        this.nerve = nerve;
    }

    /** A car near mine, in my frame: ahead along my heading, side to my left, and its speed along my heading. */
    private final double[] nearAhead = new double[RaceCodec.MAX_PLAYERS], nearSide = new double[RaceCodec.MAX_PLAYERS],
            nearSpeed = new double[RaceCodec.MAX_PLAYERS];
    private int near;
    private double passLane;
    private int steer;
    /** Ticks between this driver deciding and the car acting (the bot's reaction delay), and its last decisions (+1 left, -1 right). */
    private int delay = 1;
    private final int[] sent = new int[8];
    private int sentPos;
    /**
     * One steering tick turns the nose 4 degrees, so every correction is a visible twitch. Start turning when the
     * projected error passes 2 steps and stop at 1: measured offline, that is 3 steering changes a second instead of
     * 5-7, for about 1 % of lap time.
     */
    private static final double STEER_START = 2.0, STEER_STOP = 1.0;

    public void setDelay(int ticks) { delay = Math.max(1, Math.min(sent.length - 1, ticks)); }

    /**
     * others: x, y (px), heading (rad), speed (px/tick) per car, as the newest snapshot has them; leadTicks is how far
     * my car is ahead of that snapshot (the inputs still in flight), so the cars are moved on by that much first.
     */
    public int drive(CarState s, double[] others, int otherCount, int leadTicks) {
        tyreKeep = track.tyres ? Tyres.factor(s.compound, s.wear) / 65536.0 : 1;
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double speed = s.speed / 65536.0;
        double have = s.heading * BINARY_TO_RAD;
        follow(px, py);
        double along = projection(px, py);
        double lat = lateral(px, py);
        locate(px, py, have, others, otherCount, leadTicks);
        double goLat = pickLane(lat, Math.max(0, speed));

        double[] aim = pointAt(along + AIM_BASE + AIM_PER_SPEED * Math.max(0, speed), lane);
        double want = Math.atan2(aim[1] - py, aim[0] - px);
        double err = wrap(want - have);

        int b = 0;
        double oneTick = turnPerTick(Math.abs(speed)) * BINARY_TO_RAD;
        // my last decisions are still in flight (the reaction delay): the nose will have turned by them before this one
        // acts, so judge the error from where it will be, not where it is (steering on the stale error overshoots and flips)
        double ahead = 0;
        for (int k = 0; k < delay; k++) ahead += sent[Math.floorMod(sentPos - 1 - k, sent.length)];
        double projected = wrap(err - ahead * oneTick);
        // a dead band with memory: start turning at START ticks of error, stop at STOP, so the wheel is held, not flicked
        double limit = steer != 0 && (projected > 0) == (steer > 0) ? oneTick * STEER_STOP : oneTick * STEER_START;
        steer = Math.abs(projected) > limit ? (projected > 0 ? 1 : -1) : 0;
        sent[sentPos] = steer;
        sentPos = (sentPos + 1) % sent.length;
        if (steer != 0) b |= steer > 0 ? Buttons.LEFT : Buttons.RIGHT;

        double target = Math.min(safeSpeed(along, Math.max(0, speed)), followSpeed(goLat));
        if (speed > target + SPEED_SLACK) {
            // trail braking: with the wheel turned, a lighter brake keeps grip for the corner (CarSim.combined)
            if (steer != 0) return Buttons.analog(0, TRAIL_BRAKE, steer * Buttons.STEER_FULL, false) | boxCall(s);
            b |= Buttons.BRAKE;
        }
        else if (speed < target) {
            // ACTION opens DRS where allowed; with the tyre rule it also spends ERS, so only on a straight
            boolean deploy = !track.tyres || s.speed > CarSim.MAX_SPEED * 85L / 100;
            b |= Buttons.THROTTLE | (deploy ? Buttons.ACTION : 0);
        }
        return b | boxCall(s);
    }

    /** Below this share of a tyre's life used, a bot never boxes (it would throw a good set away). */
    private static final double BOX_AT_WORN = 0.70;

    /**
     * The tyre rule: box when this set will not last to the flag and is well used. The distance left is the laps to
     * go times the lap; the set lasts its compound's life less what it has used.
     */
    private int boxCall(CarState s) {
        if (!track.tyres || (s.pitFlags & (CarState.PIT_REQUESTED | CarState.PIT_SERVED)) != 0) return 0;
        double used = (double) s.wear / Tyres.LIFE;
        double left = (1 - used) * Tyres.LIFE_PX[s.compound];
        double toGo = (double) (track.laps - s.lap) * track.lapPx();
        return used >= BOX_AT_WORN && left < toGo ? Buttons.PIT : 0;
    }

    /** Puts every other car in my frame, moved on by the lead ticks it lags behind my own car. */
    private void locate(double px, double py, double have, double[] others, int count, int lead) {
        double hx = Math.cos(have), hy = Math.sin(have);
        near = 0;
        for (int i = 0; i < count; i++) {
            double h = others[4 * i + 2], v = others[4 * i + 3];
            double dx = others[4 * i] + Math.cos(h) * v * lead - px, dy = others[4 * i + 1] + Math.sin(h) * v * lead - py;
            double ahead = dx * hx + dy * hy, side = -dx * hy + dy * hx;
            if (Math.abs(ahead) > LOOK_AHEAD || Math.abs(side) > LOOK_SIDE) continue;
            nearAhead[near] = ahead;
            nearSide[near] = side;
            nearSpeed[near++] = v * Math.cos(h - have);
        }
    }

    /** Signed distance from the centreline at my segment, positive to the left of the direction of travel. */
    private double lateral(double px, double py) {
        int j = (seg + 1) % pathX.length;
        double dx = pathX[j] - pathX[seg], dy = pathY[j] - pathY[seg], len = Math.hypot(dx, dy);
        return len == 0 ? 0 : ((px - pathX[seg]) * -dy + (py - pathY[seg]) * dx) / len;
    }

    /** Speed that keeps a gap to the car ahead in my way; unlimited when nobody is. */
    private double followSpeed(double goLat) {
        double cap = Double.MAX_VALUE;
        for (int i = 0; i < near; i++) {
            double gap = nearAhead[i];
            if (gap <= 0 || Math.abs(nearSide[i] - goLat) > CORRIDOR) continue;
            double v = Math.max(0, nearSpeed[i]);
            cap = Math.min(cap, Math.max(0, v + (gap - SAFE_GAP) * FOLLOW_GAIN));
        }
        return cap;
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

    /**
     * Chooses the lane to aim at and eases toward it. Returns the sideways move (px, to my left) that lane means from
     * where the car is now, for the following check. A blocker in my way makes me try the freer side; a car alongside
     * limits how far I may move toward it; with nobody near I drift back to my own line.
     */
    private double pickLane(double lat, double speed) {
        double hw = track.halfWidth;
        if (laneHold > 0) laneHold--;
        if (laneHold == 0) {
            passLane = baseLane;
            double blockAhead = BLOCK_BASE + BLOCK_PER_SPEED * speed;
            for (int i = 0; i < near; i++) {
                double v = nearSpeed[i];
                if (nearAhead[i] <= 0 || nearAhead[i] > blockAhead || Math.abs(nearSide[i] - (lane * hw - lat)) > CORRIDOR || v > speed + 0.3) continue;
                double left = clearance(0.55 * hw - lat, blockAhead), right = clearance(-0.55 * hw - lat, blockAhead);
                if (Math.max(left, right) >= PASS_CLEARANCE) {
                    passLane = left >= right ? 0.55 : -0.55;
                    laneHold = LANE_HOLD_TICKS;
                }
                break;
            }
        }
        double lo = -Double.MAX_VALUE, hi = Double.MAX_VALUE;
        for (int i = 0; i < near; i++) {
            if (Math.abs(nearAhead[i]) > ALONGSIDE) continue;
            if (nearSide[i] > 0) hi = Math.min(hi, nearSide[i] - SEPARATION);
            else lo = Math.max(lo, nearSide[i] + SEPARATION);
        }
        double wantPx = Math.max(lat + lo, Math.min(lat + hi, passLane * hw));
        double wantLane = Math.max(-MAX_LANE_FRAC, Math.min(MAX_LANE_FRAC, wantPx / hw));
        lane += Math.max(-LANE_RATE, Math.min(LANE_RATE, wantLane - lane));
        return lane * hw - lat;
    }

    /** Smallest sideways distance between a car moved by {@code move} px and every car within the look-ahead. */
    private double clearance(double move, double blockAhead) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < near; i++) {
            if (nearAhead[i] < -ALONGSIDE || nearAhead[i] > blockAhead) continue;
            best = Math.min(best, Math.abs(nearSide[i] - move));
        }
        return best;
    }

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

    private double cornerSpeed(double at) {
        double[] a = pointAt(at - CURVE_SPAN, 0), m = pointAt(at, 0), c = pointAt(at + CURVE_SPAN, 0);
        double r = circumradius(a, m, c);
        if (Double.isInfinite(r)) return CarSim.DRS_MAX_SPEED / 65536.0;
        // turn rate limit: omega = TURN_RATE (rad/tick) at speeds above TURN_FULL_SPEED, so v <= omega * r
        double v = CarSim.TURN_RATE * BINARY_TO_RAD * r;
        // grip limit: v * omega <= 0.2 px/tick^2 with omega = v / r  ->  v <= sqrt(0.2 r)
        if (track.gripLimited) v = Math.min(v, Math.sqrt(CarSim.GRIP_TURN_K * BINARY_TO_RAD / 65536.0 * r * gripKeep * tyreKeep));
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
