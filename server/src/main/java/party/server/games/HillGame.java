package party.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.hill.ArenaSim;
import party.common.game.hill.DiscState;
import party.common.game.hill.HillCodec;
import party.common.game.race.RaceCodec;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.net.Seq;
import party.server.replay.WorldHistory;

/**
 * King of the Hill (docs/games/40-king-of-the-hill.md): the authoritative arena. Discs step with
 * the shared ArenaSim, collide here only, and a dash shove is judged against the world the shover
 * saw (WorldHistory rewound by its RTT plus the client's interpolation delay).
 */
public final class HillGame implements Minigame {
    public static final int DONE_TICKS = 60;
    /** The client draws other discs this many ticks in the past (NeonRaceView/HillView default). */
    public static final int INTERP_DELAY_TICKS = 3;
    public static final int INPUT_CAPACITY = 32;
    private static final int NO_INPUT = 0xFFFF;
    private static final int BUTTON_MASK = 0x1F;
    private static final int SPAWN_ANGLES = 256;
    private static final int MAX = GameConstants.MAX_PLAYERS;

    /** Pending inputs of one disc: up to 32 (seq, buttons), unordered. */
    private static final class InputBuffer {
        final int[] seq = new int[INPUT_CAPACITY];
        final int[] buttons = new int[INPUT_CAPACITY];
        int count;

        boolean contains(int s) { return indexOf(s) >= 0; }

        void add(int s, int b) {
            if (count == INPUT_CAPACITY) removeAt(oldestIndex());
            seq[count] = s;
            buttons[count] = b;
            count++;
        }

        int indexOf(int s) {
            for (int i = 0; i < count; i++) if (seq[i] == s) return i;
            return -1;
        }

        int oldestIndex() {
            int best = 0;
            for (int i = 1; i < count; i++) if (Seq.isMoreRecent(seq[best], seq[i])) best = i;
            return best;
        }

        void removeAt(int i) {
            count--;
            seq[i] = seq[count];
            buttons[i] = buttons[count];
        }
    }

    private GameContext ctx;
    private List<PlayerInfo> seats = List.of();
    private final DiscState[] discs = new DiscState[MAX];
    private final DiscState[] colliding = new DiscState[MAX];
    private final InputBuffer[] inputs = new InputBuffer[MAX];
    private final int[] lastProcessed = new int[MAX];
    private final int[] lastButtons = new int[MAX];
    private final int[] dashRewind = new int[MAX];
    /** Victims already shoved by each player's current dash (one shove per victim per dash). */
    private final int[] shovedMask = new int[MAX];
    private final WorldHistory history = new WorldHistory(MAX);
    private final int[] inSeq = new int[RaceCodec.MAX_INPUTS], inButtons = new int[RaceCodec.MAX_INPUTS];
    private final ByteBuffer scratch = ByteBuffer.allocate(32);
    private final DiscState spectator = new DiscState();
    private int phase = HillCodec.PHASE_COUNTDOWN;
    private int phaseTick;
    private int countdownTicks = 90;
    private int tick;
    private int zoneRadius = ArenaSim.zoneRadius(0);

    /** Report figures: shoves judged, rewind depth statistics, invalid messages. */
    public int shoves, rewindSum, rewindMax, invalid, falls;
    public long skipped, starved;

    @Override public MinigameId id() { return MinigameId.KING_OF_THE_HILL; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        this.countdownTicks = countdownTicks;
        tick = ctx.tick();
        phaseTick = tick;
        for (int s = 0; s < seats.size(); s++) {
            int id = seats.get(s).id();
            if (id < 0 || id >= MAX) continue;
            discs[id] = new DiscState();
            ArenaSim.reset(discs[id], s);
            inputs[id] = new InputBuffer();
            lastProcessed[id] = NO_INPUT;
        }
        history.record(tick, discs);
    }

    // =====================================================================================
    // Inputs
    // =====================================================================================

    @Override
    public void onMessage(int playerId, int type, ByteBuffer body) {
        if (type != MsgType.INPUT_CMD || playerId < 0 || playerId >= MAX || discs[playerId] == null) {
            invalid++;
            ctx.log("hill: unexpected " + MsgType.name(type) + " from " + playerId);
            return;
        }
        try {
            int n = RaceCodec.readInput(body, inSeq, inButtons);
            if (n == 0) {
                invalid++;
                return;
            }
            InputBuffer buf = inputs[playerId];
            for (int i = 0; i < n; i++) {
                int s = inSeq[i];
                boolean fresh = lastProcessed[playerId] == NO_INPUT || Seq.isMoreRecent(s, lastProcessed[playerId]);
                if (fresh && !buf.contains(s)) buf.add(s, inButtons[i] & BUTTON_MASK);
            }
        } catch (BufferUnderflowException e) {
            invalid++;
            ctx.log("hill: short input from " + playerId);
        }
    }

    /** One input per disc per tick: the next in sequence, else the oldest buffered, else repeat. */
    private int consume(int id) {
        InputBuffer buf = inputs[id];
        int want = Seq.next(lastProcessed[id]);
        int i = buf.indexOf(want);
        int b;
        if (i >= 0) {
            b = buf.buttons[i];
            buf.removeAt(i);
            lastProcessed[id] = want;
        } else if (buf.count > 0) {
            int o = buf.oldestIndex();
            b = buf.buttons[o];
            lastProcessed[id] = buf.seq[o];
            buf.removeAt(o);
            skipped++;
        } else {
            b = lastButtons[id];
            starved++;
        }
        if (!ctx.isConnected(id)) b = 0;
        lastButtons[id] = b;
        return b;
    }

    // =====================================================================================
    // Simulation
    // =====================================================================================

    @Override
    public void tick(int t) {
        tick = t;
        boolean running = phase == HillCodec.PHASE_RUNNING;
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id < 0 || id >= MAX) continue;
            DiscState d = discs[id];
            int res = ArenaSim.stepPlayer(d, consume(id), !running);
            if ((res & ArenaSim.STEP_FELL) != 0) {
                d.score -= ArenaSim.FALL_PENALTY;
                d.spawnAngle = ctx.random().nextInt(SPAWN_ANGLES);
                falls++;
            }
            if ((res & ArenaSim.STEP_DASHED) != 0) {
                dashRewind[id] = WorldHistory.rewindTicks(ctx.rttMicros(id), INTERP_DELAY_TICKS);
                shovedMask[id] = 0;
            }
        }
        if (running) {
            lagCompensatedShoves(t);
            for (int id = 0; id < MAX; id++) colliding[id] = discs[id];
            ArenaSim.resolveCollisions(colliding);
            zoneRadius = ArenaSim.zoneRadius(t - phaseTick);
            score();
        }
        switch (phase) {
            case HillCodec.PHASE_COUNTDOWN -> { if (t - phaseTick >= countdownTicks) setPhase(HillCodec.PHASE_RUNNING); }
            case HillCodec.PHASE_RUNNING -> {
                if (t - phaseTick >= ArenaSim.ROUND_TICKS) {
                    setPhase(HillCodec.PHASE_DONE);
                    ctx.log(String.format("hill: round over, %d shoves (rewind avg %.1f max %d ticks), %d falls, scores %s",
                            shoves, shoves == 0 ? 0.0 : rewindSum / (double) shoves, rewindMax, falls, scores()));
                }
            }
            default -> { }
        }
        history.record(t, discs);
    }

    /**
     * A dashing disc is tested against every other disc where the shover saw it: rewind ticks ago
     * (rewind 0 = now). The victim can be shoved from a spot it already left: that is the price of
     * making a hit on your screen a hit on the server.
     */
    private void lagCompensatedShoves(int t) {
        for (PlayerInfo sp : seats) {
            int s = sp.id();
            if (s < 0 || s >= MAX) continue;
            DiscState shover = discs[s];
            if (!shover.dashing() || shover.respawning()) continue;
            int rewind = dashRewind[s];
            int ht = t - rewind;
            if (rewind > 0 && !history.has(ht)) {
                rewind = 0; // older than the ring (cannot happen with the clamp, kept for safety)
                ht = t;
            }
            for (PlayerInfo vp : seats) {
                int v = vp.id();
                if (v == s || v < 0 || v >= MAX || (shovedMask[s] & (1 << v)) != 0) continue;
                DiscState victim = discs[v];
                if (victim.respawning()) continue;
                int hx, hy;
                if (rewind == 0) {
                    hx = victim.x;
                    hy = victim.y;
                } else {
                    if (!history.active(ht, v)) continue;
                    hx = history.x(ht, v);
                    hy = history.y(ht, v);
                }
                if (!ArenaSim.overlaps(shover.x, shover.y, hx, hy)) continue;
                ArenaSim.applyShove(victim, shover.x, shover.y, hx, hy);
                shovedMask[s] |= 1 << v;
                shoves++;
                rewindSum += rewind;
                rewindMax = Math.max(rewindMax, rewind);
                ctx.log("hill: shove " + s + " -> " + v + " rewind " + rewind + " ticks (rtt " + ctx.rttMicros(s) / 1000 + " ms)");
                scratch.clear();
                scratch.put((byte) id().code);
                HillCodec.writeShove(scratch, s, v, rewind, hx, hy);
                ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
            }
        }
    }

    /** One point per tick to a player who is alone in the zone. */
    private void score() {
        int inside = -1, count = 0;
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id < 0 || id >= MAX) continue;
            if (ArenaSim.inZone(discs[id], zoneRadius)) {
                inside = id;
                count++;
            }
        }
        if (count == 1) discs[inside].score++;
    }

    private void setPhase(int p) {
        phase = p;
        phaseTick = tick;
    }

    private String scores() {
        StringBuilder sb = new StringBuilder();
        for (PlayerInfo p : seats) if (p.id() >= 0 && p.id() < MAX) sb.append(p.id()).append('=').append(discs[p.id()].score).append(' ');
        return sb.toString().trim();
    }

    // =====================================================================================
    // Snapshots
    // =====================================================================================

    @Override public boolean wantsSnapshots() { return true; }

    @Override
    public void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {
        DiscState own = viewerId >= 0 && viewerId < MAX && discs[viewerId] != null ? discs[viewerId] : spectator;
        HillCodec.writeSnapshot(out, phase, ticksLeft(), viewerId >= 0 && viewerId < MAX ? lastProcessed[viewerId] : NO_INPUT,
                zoneRadius, own, viewerId, discs);
    }

    private int ticksLeft() {
        return switch (phase) {
            case HillCodec.PHASE_COUNTDOWN -> Math.max(0, countdownTicks - (tick - phaseTick));
            case HillCodec.PHASE_RUNNING -> Math.max(0, ArenaSim.ROUND_TICKS - (tick - phaseTick));
            default -> 0;
        };
    }

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        // snapshots are always full, so a returning player is caught up by the next one
        ctx.log("hill: player " + playerId + (connected ? " back" : " lost") + ", disc " + (connected ? "under control" : "idles"));
    }

    // =====================================================================================
    // Results
    // =====================================================================================

    @Override
    public boolean isComplete() {
        return phase == HillCodec.PHASE_DONE && tick - phaseTick >= DONE_TICKS;
    }

    /** By points, highest first; equal points share a placement. */
    @Override
    public Map<Integer, Integer> placements() {
        Map<Integer, Integer> out = new TreeMap<>();
        for (PlayerInfo p : seats) {
            if (p.id() < 0 || p.id() >= MAX) continue;
            int better = 0;
            for (PlayerInfo o : seats) if (o.id() >= 0 && o.id() < MAX && discs[o.id()].score > discs[p.id()].score) better++;
            out.put(p.id(), better + 1);
        }
        return out;
    }

    @Override
    public int maxDurationTicks() {
        return countdownTicks + ArenaSim.ROUND_TICKS + DONE_TICKS + GameConstants.TICK_HZ;
    }

    // visible for tests
    DiscState disc(int id) { return discs[id]; }
    int phase() { return phase; }
    int zoneRadius() { return zoneRadius; }
    int lastProcessed(int id) { return lastProcessed[id]; }
    WorldHistory history() { return history; }
}
