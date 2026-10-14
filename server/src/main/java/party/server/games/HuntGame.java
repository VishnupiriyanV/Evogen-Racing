package party.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntMap;
import party.common.game.hunt.HuntSim;
import party.common.game.hunt.HuntState;
import party.common.game.hunt.Visibility;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.net.Seq;

/**
 * Shadow Hunt (docs/games/50-shadow-hunt.md): one hunter, up to three hiders, walls. The point is
 * interest management: every viewer's snapshot holds only the players that viewer may see (the
 * hunter: hiders in the light or during a scan; hiders: teammates, and the hunter when it is near
 * with a clear line). A wallhack has nothing to show because the bytes are never sent.
 * {@code --hunt-no-filter} sends everyone to everyone, for the bandwidth comparison.
 */
public final class HuntGame implements Minigame {
    public static final int ROUND_TICKS = 90 * GameConstants.TICK_HZ;
    public static final int SCAN_TICKS = 30, SCAN_COOLDOWN = 300;
    public static final int DONE_TICKS = 60;
    /** Countdown + round + done, with slack; Session force-ends after this. */
    public static final int MAX_DURATION_TICKS = 3000 + ROUND_TICKS;
    private static final int INPUT_CAPACITY = 32;
    private static final int NO_INPUT = 0xFFFF;
    private static final int BUTTON_MASK = 0x1F;
    private static final int MAX = GameConstants.MAX_PLAYERS;
    /** The hunter starts facing north, into the maze. */
    private static final int NORTH = 16384;

    /** Pending inputs of one player: up to 32 (seq, buttons), unordered. */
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

        void clear() { count = 0; }
    }

    private GameContext ctx;
    private List<PlayerInfo> seats = List.of();
    private final HuntState[] players = new HuntState[MAX];
    private final boolean[] seated = new boolean[MAX];
    private final InputBuffer[] inputs = new InputBuffer[MAX];
    private final int[] lastProcessed = new int[MAX];
    private final int[] lastButtons = new int[MAX];
    /** Tick a hider was tagged, -1 while it is still in the game. */
    private final int[] taggedAt = new int[MAX];
    private final int[] inSeq = new int[RaceCodec.MAX_INPUTS], inButtons = new int[RaceCodec.MAX_INPUTS];
    private final ByteBuffer scratch = ByteBuffer.allocate(16);
    private int hunterId = -1;
    private int scanTicks, scanCooldown;
    private int phase = HuntCodec.PHASE_COUNTDOWN;
    private int phaseTick;
    private int countdownTicks;
    private int tick;
    private boolean noFilter;

    /** Counters for tests and the log. */
    long invalidMessages, entitiesSent, snapshotsSent;

    @Override public MinigameId id() { return MinigameId.SHADOW_HUNT; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        this.countdownTicks = countdownTicks;
        noFilter = ctx.config().huntNoFilter();
        tick = ctx.tick();
        phaseTick = tick;
        hunterId = seats.isEmpty() ? -1 : seats.get(ctx.random().nextInt(seats.size())).id();
        int hider = 0;
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id < 0 || id >= MAX) continue;
            seated[id] = true;
            inputs[id] = new InputBuffer();
            lastProcessed[id] = NO_INPUT;
            taggedAt[id] = -1;
            if (id == hunterId) {
                players[id] = new HuntState().set(HuntMap.HUNTER_SPAWN[0], HuntMap.HUNTER_SPAWN[1], NORTH);
            } else {
                int[] sp = HuntMap.HIDER_SPAWNS[hider++ % HuntMap.HIDER_SPAWNS.length];
                players[id] = new HuntState().set(sp[0], sp[1], NORTH);
            }
        }
        ctx.log("hunter is player " + hunterId + (noFilter ? " (no-filter mode: everyone sees everyone)" : ""));
    }

    // =====================================================================================
    // Inputs
    // =====================================================================================

    @Override
    public void onMessage(int playerId, int type, ByteBuffer body) {
        if (type != MsgType.INPUT_CMD || playerId < 0 || playerId >= MAX || !seated[playerId]) {
            invalidMessages++;
            ctx.log("unexpected " + MsgType.name(type) + " from " + playerId);
            return;
        }
        try {
            int n = RaceCodec.readInput(body, inSeq, inButtons);
            if (n == 0) {
                invalidMessages++;
                return;
            }
            InputBuffer buf = inputs[playerId];
            for (int i = 0; i < n; i++) {
                int s = inSeq[i];
                boolean fresh = lastProcessed[playerId] == NO_INPUT || Seq.isMoreRecent(s, lastProcessed[playerId]);
                if (fresh && !buf.contains(s)) buf.add(s, inButtons[i] & BUTTON_MASK);
            }
        } catch (BufferUnderflowException e) {
            invalidMessages++;
            ctx.log("short input from " + playerId);
        }
    }

    /** One input per player per tick: the next in sequence, else the oldest buffered, else repeat. */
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
        } else {
            b = lastButtons[id];
        }
        if (!ctx.isConnected(id)) b = 0; // a lost seat stands still
        lastButtons[id] = b;
        return b;
    }

    // =====================================================================================
    // Simulation
    // =====================================================================================

    @Override
    public void tick(int t) {
        tick = t;
        boolean frozen = phase != HuntCodec.PHASE_RUNNING;
        int hunterButtons = 0;
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (!seated[id]) continue;
            int b = consume(id);
            if (id == hunterId) hunterButtons = b;
            HuntSim.step(players[id], b, id == hunterId, frozen);
        }
        if (phase == HuntCodec.PHASE_RUNNING) {
            if (scanTicks > 0) scanTicks--;
            if (scanCooldown > 0) scanCooldown--;
            if ((hunterButtons & Buttons.ACTION) != 0 && scanCooldown == 0) {
                scanTicks = SCAN_TICKS;
                scanCooldown = SCAN_COOLDOWN;
            }
            tagHiders();
        }
        switch (phase) {
            case HuntCodec.PHASE_COUNTDOWN -> { if (t - phaseTick >= countdownTicks) setPhase(HuntCodec.PHASE_RUNNING); }
            case HuntCodec.PHASE_RUNNING -> {
                if (hidersLeft() == 0 || t - phaseTick >= ROUND_TICKS) {
                    ctx.log(hidersLeft() == 0 ? "all hiders tagged" : "time up, " + hidersLeft() + " hider(s) survive");
                    setPhase(HuntCodec.PHASE_DONE);
                }
            }
            default -> { }
        }
    }

    private void tagHiders() {
        if (hunterId < 0) return;
        HuntState h = players[hunterId];
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id == hunterId || taggedAt[id] >= 0) continue;
            if (!HuntSim.inTagRange(h, players[id])) continue;
            taggedAt[id] = tick;
            players[id].ghost = true;
            scratch.clear();
            scratch.put((byte) id().code);
            HuntCodec.writeTagged(scratch, hunterId, id);
            ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
            ctx.log("hunter " + hunterId + " tagged " + id + " at tick " + tick);
        }
    }

    private int hidersLeft() {
        int n = 0;
        for (PlayerInfo p : seats) if (p.id() != hunterId && taggedAt[p.id()] < 0) n++;
        return n;
    }

    private int aliveMask() {
        int m = 0;
        for (PlayerInfo p : seats) if (taggedAt[p.id()] < 0) m |= 1 << p.id();
        return m;
    }

    private void setPhase(int p) {
        phase = p;
        phaseTick = tick;
    }

    // =====================================================================================
    // Per-viewer snapshots
    // =====================================================================================

    @Override public boolean wantsSnapshots() { return true; }

    /** May viewer know where target is right now? The whole of interest management is this method. */
    boolean visibleTo(int viewer, int target) {
        if (noFilter) return true;
        HuntState v = players[viewer], t = players[target];
        if (viewer == hunterId) {
            if (scanTicks > 0) return true;
            return Visibility.hunterSees(v.px(), v.py(), v.heading, t.px(), t.py(), HuntMap.WALLS);
        }
        if (target != hunterId) return true; // teammates (and ghosts) always see each other
        return Visibility.hiderSees(v.px(), v.py(), t.px(), t.py(), HuntMap.WALLS);
    }

    @Override
    public void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {
        if (viewerId < 0 || viewerId >= MAX || !seated[viewerId]) {
            HuntCodec.writeHeader(out, phase, ticksLeft(), NO_INPUT, HuntCodec.ROLE_HIDER, Math.max(0, hunterId), 0, 0,
                    aliveMask(), new HuntState(), 0);
            return;
        }
        int count = 0;
        for (PlayerInfo p : seats) if (p.id() != viewerId && visibleTo(viewerId, p.id())) count++;
        boolean hunter = viewerId == hunterId;
        // hiders learn the cooldown too: it is shown on the hunter's light, so it is no secret
        HuntCodec.writeHeader(out, phase, ticksLeft(), lastProcessed[viewerId],
                hunter ? HuntCodec.ROLE_HUNTER : HuntCodec.ROLE_HIDER, hunterId, scanCooldown, scanTicks, aliveMask(),
                players[viewerId], count);
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id == viewerId || !visibleTo(viewerId, id)) continue;
            int flags = (id == hunterId ? HuntCodec.F_HUNTER : 0) | (players[id].ghost ? HuntCodec.F_GHOST : 0);
            if (hunter && scanTicks > 0 && !noFilter) flags |= HuntCodec.F_SCANNED;
            HuntCodec.writeEntity(out, id, players[id], flags);
        }
        entitiesSent += count;
        snapshotsSent++;
    }

    private int ticksLeft() {
        return switch (phase) {
            case HuntCodec.PHASE_COUNTDOWN -> Math.max(0, countdownTicks - (tick - phaseTick));
            case HuntCodec.PHASE_RUNNING -> Math.max(0, ROUND_TICKS - (tick - phaseTick));
            default -> 0;
        };
    }

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        // snapshots are always full, so a returning player is caught up by the very next one;
        // stale inputs from before the drop are discarded so it does not replay old keys
        if (playerId >= 0 && playerId < MAX && seated[playerId]) {
            inputs[playerId].clear();
            lastButtons[playerId] = 0;
            if (connected) lastProcessed[playerId] = NO_INPUT;
        }
    }

    // =====================================================================================
    // Results
    // =====================================================================================

    @Override
    public boolean isComplete() {
        return phase == HuntCodec.PHASE_DONE && tick - phaseTick >= DONE_TICKS;
    }

    /**
     * All hiders tagged: the hunter is 1st. Otherwise surviving hiders share 1st and the hunter is
     * next. Tagged hiders follow in reverse tag order (lasting longer is better; same tick ties).
     */
    @Override
    public Map<Integer, Integer> placements() {
        Map<Integer, Integer> out = new TreeMap<>();
        int survivors = hidersLeft();
        int next;
        if (survivors == 0) {
            if (hunterId >= 0) out.put(hunterId, 1);
            next = 2;
        } else {
            for (PlayerInfo p : seats) if (p.id() != hunterId && taggedAt[p.id()] < 0) out.put(p.id(), 1);
            if (hunterId >= 0) out.put(hunterId, 2);
            next = 3;
        }
        for (PlayerInfo p : seats) {
            int id = p.id();
            if (id == hunterId || taggedAt[id] < 0) continue;
            int later = 0;
            for (PlayerInfo o : seats) if (o.id() != hunterId && taggedAt[o.id()] > taggedAt[id]) later++;
            out.put(id, next + later);
        }
        return out;
    }

    @Override public int maxDurationTicks() { return MAX_DURATION_TICKS; }

    // visible for tests
    HuntState player(int id) { return players[id]; }
    int hunterId() { return hunterId; }
    int phase() { return phase; }
    int scanCooldown() { return scanCooldown; }
    boolean isTagged(int id) { return taggedAt[id] >= 0; }
}
