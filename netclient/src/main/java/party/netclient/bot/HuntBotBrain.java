package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntMap;
import party.common.game.hunt.HuntSnapshot;
import party.common.game.hunt.Visibility;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.hunt.HuntNav;
import party.netclient.hunt.HuntPredictor;

/**
 * Shadow Hunt bot. It knows only what its snapshots tell it, exactly like a human client (the
 * server filters per viewer, so a bot cannot cheat either).
 * Hunter: chases the nearest hider it can see, then searches where it last saw one, otherwise
 * patrols the maze and scans when nothing is in its light.
 * Hider: remembers where the hunter was last seen, keeps a wall between itself and that spot, and
 * runs to the best nearby hidden cell the moment the hunter shows up.
 */
public final class HuntBotBrain implements BotBrain {
    private static final int[][] PATROL = {
            {480, 180}, {260, 200}, {80, 120}, {200, 470}, {480, 470}, {760, 470}, {880, 300},
            {760, 200}, {600, 330}, {360, 330}, {60, 330}, {880, 100}};
    private static final int THINK_TICKS = 15;
    private static final int DANGER_TICKS = 90;
    private static final int SEARCH_TICKS = 150;
    private static final int ARRIVED_PX = 24;
    private static final int DIRECT_CHASE_PX = 90;
    private static final int MAX_HIDE_STEPS = 30;
    private static final int MIN_HIDE_DISTANCE = 160;
    private static final int HIDDEN_BONUS = 20;
    private static final int FLEE_THINK_TICKS = 3;
    private static final int SCAN_GRACE_TICKS = 45;
    private static final int MAX_DELAY = 5;
    private static final int UNKNOWN = Integer.MAX_VALUE / 2;

    private final HuntPredictor predictor = new HuntPredictor();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private HuntNav nav;
    private HuntSnapshot latest;
    private int lastTick = Integer.MIN_VALUE;
    private int[] delayLine;
    private int delayPos;
    private int goalCell = -1, fieldCell = -1;
    private int think;
    private int runningTicks;
    private int patrolIdx = -1;
    /** Hunter: where a hider was last seen. Hider: where the hunter was last seen. */
    private int seenX, seenY, seenAge = UNKNOWN;
    private int chaseId = -1;
    private int noScanUntil;
    private int[] mine, theirs;

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        // the hunter always starts at its spawn: hiders flee from there first
        seenX = HuntMap.HUNTER_SPAWN[0];
        seenY = HuntMap.HUNTER_SPAWN[1];
        seenAge = DANGER_TICKS / 2;
    }

    @Override
    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type != MsgType.SNAPSHOT) return;
        HuntSnapshot s = HuntCodec.read(body);
        if (s.serverTick <= lastTick) return;
        lastTick = s.serverTick;
        latest = s;
        predictor.setRole(s.role == HuntCodec.ROLE_HUNTER);
        predictor.reconcile(s.own, s.lastProcessed, s.phase == HuntCodec.PHASE_RUNNING);
    }

    @Override
    public void onTick(BotActions act) {
        if (latest == null) return;
        if (nav == null) {
            nav = new HuntNav();
            delayLine = new int[1 + act.random().nextInt(MAX_DELAY)];
            patrolIdx = act.random().nextInt(PATROL.length);
            noScanUntil = SCAN_GRACE_TICKS + act.random().nextInt(60);
        }
        boolean running = latest.phase == HuntCodec.PHASE_RUNNING;
        int wanted = 0;
        if (running) {
            runningTicks++;
            if (latest.role == HuntCodec.ROLE_HUNTER) wanted = hunter(act);
            else if (latest.own.ghost) wanted = ghost(act);
            else wanted = hider(act);
        }
        // decide now, act a few ticks later (reaction time)
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        predictor.predict(b, running);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) MinigameId.SHADOW_HUNT.code);
        RaceCodec.writeInput(out, seqs, buttons, n);
        act.sendInput(out.array(), out.position());
    }

    private int myX() { return predictor.predicted.px(); }
    private int myY() { return predictor.predicted.py(); }

    // =====================================================================================
    // Hunter
    // =====================================================================================

    private int hunter(BotActions act) {
        int best = -1;
        long bestD = Long.MAX_VALUE;
        for (int i = 0; i < latest.count; i++) {
            if ((latest.flags[i] & (HuntCodec.F_GHOST | HuntCodec.F_HUNTER)) != 0) continue;
            long dx = latest.qx[i] / HuntCodec.POS_SCALE - myX(), dy = latest.qy[i] / HuntCodec.POS_SCALE - myY();
            long d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; best = i; }
        }
        if (best >= 0) {
            chaseId = latest.ids[best];
            seenX = latest.qx[best] / HuntCodec.POS_SCALE;
            seenY = latest.qy[best] / HuntCodec.POS_SCALE;
            seenAge = 0;
            if (bestD < (long) DIRECT_CHASE_PX * DIRECT_CHASE_PX && Visibility.clear(myX(), myY(), seenX, seenY, HuntMap.WALLS)) {
                return HuntNav.steer(myX(), myY(), seenX, seenY);
            }
            return goTo(seenX, seenY);
        }
        seenAge++;
        int b = 0;
        if (latest.scanCooldown == 0 && runningTicks > noScanUntil && seenAge > 20) b |= Buttons.ACTION;
        if (seenAge < SEARCH_TICKS && !near(seenX, seenY)) return b | goTo(seenX, seenY);
        if (near(PATROL[patrolIdx][0], PATROL[patrolIdx][1])) patrolIdx = act.random().nextInt(PATROL.length);
        return b | goTo(PATROL[patrolIdx][0], PATROL[patrolIdx][1]);
    }

    // =====================================================================================
    // Hider
    // =====================================================================================

    private int hider(BotActions act) {
        boolean sees = false;
        for (int i = 0; i < latest.count; i++) {
            if ((latest.flags[i] & HuntCodec.F_HUNTER) == 0) continue;
            seenX = latest.qx[i] / HuntCodec.POS_SCALE;
            seenY = latest.qy[i] / HuntCodec.POS_SCALE;
            seenAge = 0;
            sees = true;
        }
        if (!sees && seenAge < UNKNOWN) seenAge++;
        // a scan just showed me to the hunter: it is coming to where I am, so move
        if (latest.scanTicks > 0 && seenAge > DANGER_TICKS / 2) seenAge = DANGER_TICKS / 2;
        if (--think <= 0 || (sees && goalCell < 0)) {
            think = sees ? FLEE_THINK_TICKS : THINK_TICKS;
            int here = nav.nearestFree(myX(), myY());
            boolean exposed = seenAge < UNKNOWN && !HuntNav.hiddenFrom(here, seenX, seenY);
            if (seenAge < DANGER_TICKS || exposed) {
                goalCell = hidingCell(act);
            } else if (goalCell >= 0 && near(HuntNav.cx(goalCell), HuntNav.cy(goalCell))) {
                goalCell = -1; // safe: stay put and listen
            }
        }
        if (goalCell < 0) return 0;
        return goTo(HuntNav.cx(goalCell), HuntNav.cy(goalCell));
    }

    /**
     * Where to run: a cell I reach well before the hunter could (by path length through the maze),
     * preferably out of its line of sight. Avoids dead ends the hunter is already closer to.
     */
    private int hidingCell(BotActions act) {
        if (mine == null) {
            mine = new int[nav.cellCount()];
            theirs = new int[nav.cellCount()];
        }
        nav.distancesFrom(myX(), myY(), mine);
        nav.distancesFrom(seenX, seenY, theirs);
        int best = -1;
        double bestScore = -Double.MAX_VALUE;
        for (int c = 0; c < mine.length; c++) {
            int d = mine[c];
            if (d < 0 || d > MAX_HIDE_STEPS) continue;
            int h = theirs[c] < 0 ? MAX_HIDE_STEPS * 4 : theirs[c];
            double score = h - d * 1.2;
            if (h * HuntNav.CELL < MIN_HIDE_DISTANCE) score -= 40;
            if (HuntNav.hiddenFrom(c, seenX, seenY)) score += HIDDEN_BONUS;
            score += act.random().nextDouble() * 2;
            if (score > bestScore) { bestScore = score; best = c; }
        }
        return best;
    }

    /** Tagged: float around the map as a spectator. */
    private int ghost(BotActions act) {
        if (goalCell < 0 || near(HuntNav.cx(goalCell), HuntNav.cy(goalCell))) {
            goalCell = HuntNav.cellOf(20 + act.random().nextInt(HuntMap.WIDTH - 40), 20 + act.random().nextInt(HuntMap.HEIGHT - 40));
        }
        return HuntNav.steer(myX(), myY(), HuntNav.cx(goalCell), HuntNav.cy(goalCell));
    }

    // =====================================================================================
    // Movement
    // =====================================================================================

    private boolean near(int x, int y) {
        long dx = x - myX(), dy = y - myY();
        return dx * dx + dy * dy < (long) ARRIVED_PX * ARRIVED_PX;
    }

    private int goTo(int x, int y) {
        int goal = nav.nearestFree(x, y);
        if (goal < 0) return 0;
        if (goal != fieldCell) {
            nav.computeFrom(HuntNav.cx(goal), HuntNav.cy(goal));
            fieldCell = goal;
        }
        int wp = nav.nextWaypoint(myX(), myY());
        if (wp < 0) return HuntNav.steer(myX(), myY(), x, y);
        if (wp == goal) return HuntNav.steer(myX(), myY(), x, y);
        return HuntNav.steer(myX(), myY(), HuntNav.cx(wp), HuntNav.cy(wp));
    }
}
