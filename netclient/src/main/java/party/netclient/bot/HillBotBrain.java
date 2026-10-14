package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.hill.ArenaSim;
import party.common.game.hill.HillCodec;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.hill.DiscPredictor;

/**
 * King of the Hill bot (docs/games/40 §6): heads for the zone, dashes at a nearby rival who is in
 * (or next to) the zone, and turns back from the edge. It drives through the same predictor a
 * human client uses. Each bot gets a personality: where in the zone it likes to sit, how far it
 * will dash from, and a reaction delay.
 */
public final class HillBotBrain implements BotBrain {
    private static final double EDGE_MARGIN = 55;     // px from the rim where it turns back
    private static final double ARRIVE_PX = 6;
    private static final double AXIS_SHARE = 0.38;    // how diagonal a direction must be to press both keys
    private static final double DASH_TRAVEL = 60;     // px a dash covers
    private static final double DASH_SAFETY = 30;     // px it keeps from the rim after a dash
    private static final int MAX_DELAY = 5;

    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private int myId;
    private int seat;
    private DiscPredictor predictor;
    private HillCodec.RemoteDisc[] remotes = new HillCodec.RemoteDisc[HillCodec.MAX_PLAYERS];
    private int phase = HillCodec.PHASE_COUNTDOWN;
    private int zoneRadius = ArenaSim.zoneRadius(0);
    private int lastTick = Integer.MIN_VALUE;
    private double sitX, sitY;       // preferred spot, as a fraction of the zone radius
    private double dashRange;
    private int[] delayLine;
    private int delayPos;

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        myId = myPlayerId;
        for (int i = 0; i < seatPlayerIds.length; i++) if (seatPlayerIds[i] == myPlayerId) seat = i;
        predictor = new DiscPredictor(seat);
    }

    @Override
    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type != MsgType.SNAPSHOT || predictor == null) return;
        if (delayLine == null) {
            sitX = act.random().nextDouble(-0.4, 0.4);
            sitY = act.random().nextDouble(-0.4, 0.4);
            dashRange = act.random().nextDouble(55, 100);
            delayLine = new int[1 + act.random().nextInt(MAX_DELAY)];
        }
        HillCodec.Snapshot s = HillCodec.read(body);
        if (s.serverTick() <= lastTick) return;
        lastTick = s.serverTick();
        phase = s.phase();
        zoneRadius = s.zoneRadius();
        remotes = s.remotes();
        predictor.reconcile(s.own(), s.lastProcessed());
    }

    @Override
    public void onTick(BotActions act) {
        if (predictor == null || delayLine == null) return;
        int wanted = decide(act);
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        predictor.predict(b, phase == HillCodec.PHASE_RUNNING);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) MinigameId.KING_OF_THE_HILL.code);
        RaceCodec.writeInput(out, seqs, buttons, n);
        act.sendInput(out.array(), out.position());
    }

    private int decide(BotActions act) {
        var me = predictor.predicted;
        if (me.respawning()) return 0;
        double mx = me.x / 65536.0, my = me.y / 65536.0;
        double cx = ArenaSim.ARENA_X, cy = ArenaSim.ARENA_Y;
        double zr = zoneRadius / 65536.0;
        double fromCentre = Math.hypot(mx - cx, my - cy);
        // near the rim: straight back to the middle, nothing else matters
        if (fromCentre > ArenaSim.ARENA_RADIUS - EDGE_MARGIN) return toward(cx - mx, cy - my, false);
        if (me.dashCooldown == 0) {
            int victim = dashTarget(mx, my, cx, cy, zr);
            if (victim >= 0) {
                HillCodec.RemoteDisc r = remotes[victim];
                return toward(r.qx() / 8.0 - mx, r.qy() / 8.0 - my, true);
            }
        }
        double tx = cx + sitX * zr, ty = cy + sitY * zr;
        double dist = Math.hypot(tx - mx, ty - my);
        // friction alone carries a disc speed / FRICTION px: coast in instead of overshooting
        double coast = Math.hypot(me.vx, me.vy) / ArenaSim.FRICTION;
        if (dist < ARRIVE_PX || coast > dist) return 0;
        return toward(tx - mx, ty - my, false);
    }

    /** The nearest rival in dash range who is in or close to the zone, if the dash keeps me on the arena. */
    private int dashTarget(double mx, double my, double cx, double cy, double zr) {
        int best = -1;
        double bestD = dashRange;
        for (int id = 0; id < remotes.length; id++) {
            HillCodec.RemoteDisc r = remotes[id];
            if (id == myId || r == null || r.respawning()) continue;
            double rx = r.qx() / 8.0, ry = r.qy() / 8.0;
            double d = Math.hypot(rx - mx, ry - my);
            if (d >= bestD || Math.hypot(rx - cx, ry - cy) > zr + 2 * ArenaSim.DISC_RADIUS) continue;
            double ex = mx + (rx - mx) / d * DASH_TRAVEL, ey = my + (ry - my) / d * DASH_TRAVEL;
            if (Math.hypot(ex - cx, ey - cy) > ArenaSim.ARENA_RADIUS - DASH_SAFETY) continue;
            best = id;
            bestD = d;
        }
        return best;
    }

    /** 8-direction keys for a wanted direction. */
    private static int toward(double dx, double dy, boolean dash) {
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) return 0;
        int b = 0;
        if (dx > AXIS_SHARE * len) b |= Buttons.RIGHT;
        else if (dx < -AXIS_SHARE * len) b |= Buttons.LEFT;
        if (dy > AXIS_SHARE * len) b |= Buttons.THROTTLE;
        else if (dy < -AXIS_SHARE * len) b |= Buttons.BRAKE;
        if (dash) b |= Buttons.ACTION;
        return b;
    }
}
