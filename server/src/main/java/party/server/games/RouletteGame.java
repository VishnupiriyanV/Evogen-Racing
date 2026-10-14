package party.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.RouletteRules;
import party.common.game.roulette.ShellRng;
import party.common.net.Connection;
import party.common.net.MsgType;

/**
 * Buckshot Roulette (docs/games/10): a shotgun loaded with live and blank shells in a secret order.
 * On your turn you may use items, then shoot yourself or an opponent. The server owns the turn,
 * the shells and every item. Each load is committed (SHA-256 of a secret seed) before players send
 * nonces; the shell count, the order and the items dealt all derive from the outcome, and the seed
 * is revealed when the load is spent so every client can replay it.
 *
 * Hidden information: the order only ever leaves the server one shell at a time, as it is fired or
 * ejected (public) or peeked with the magnifier (PRIVATE_EVENT to that player only).
 */
public final class RouletteGame implements Minigame {
    public static final int TURN_TIMEOUT_TICKS = 450;
    public static final int DISCONNECTED_TURN_TICKS = 90;
    public static final int NONCE_TIMEOUT_TICKS = 90;
    /** After LOAD: clients show the shells, shuffle them and load the gun. */
    public static final int LOAD_SHOW_TICKS = 63;
    public static final int AFTER_ITEM_TICKS = 21;
    public static final int AFTER_SHOT_TICKS = 45;
    /** A blank has no hit to show: the next turn comes sooner. */
    public static final int AFTER_BLANK_TICKS = 36;
    public static final int AFTER_SKIP_TICKS = 24;
    public static final int AFTER_GAME_OVER_TICKS = 105;
    public static final int MAX_DURATION_TICKS = 7200;

    /** With only bots at the table nobody watches the animations: every wait is divided by this. */
    public static final int BOTS_ONLY_SPEEDUP = 2;

    private enum Phase { COMMITTING, AWAIT_ACTION, WAIT, COMPLETE }

    private final ByteBuffer scratch = ByteBuffer.allocate(Connection.MAX_RELIABLE_BODY);
    private GameContext ctx;
    private List<PlayerInfo> seats = List.of();
    private int[] health;
    private boolean[] cuffed;
    private List<List<Integer>> items;
    private final List<Integer> eliminated = new ArrayList<>();
    private Phase phase = Phase.COMMITTING;
    private int phaseStart;
    private int firstPromptTick;
    private int tick;
    private int step;

    // the current load
    private int loadNo;
    private byte[] seed;
    private byte[] commit;
    private byte[][] nonceBySeat;
    private boolean[] received = new boolean[RouletteRng.MAX_SEATS];
    private boolean[] shells = new boolean[0];
    private int shellIndex;
    private int liveTotal, blankTotal;
    private boolean loaded;
    private final List<RouletteCodec.Shell> revealed = new ArrayList<>();
    /** [playerId, shellIndex] pairs peeked during this load (for reconnects). */
    private final List<int[]> peeks = new ArrayList<>();
    private boolean sawActive;

    // the turn
    private int actor = RouletteCodec.NO_PLAYER;
    private int turnStart, deadline;
    private boolean cuffsUsed;
    private int promptStep = -1;
    /** Who acts after a reload: resumeActor itself (SAME) or the next one after it. */
    private int resumeActor = -1;
    private boolean resumeSame;

    private int waitUntil;
    private Runnable afterWait;
    private boolean botsOnly;

    @Override public MinigameId id() { return MinigameId.ROULETTE; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        tick = ctx.tick();
        health = new int[seats.size()];
        cuffed = new boolean[seats.size()];
        items = new ArrayList<>();
        for (int s = 0; s < seats.size(); s++) {
            health[s] = RouletteRules.START_HEALTH;
            items.add(new ArrayList<>());
        }
        firstPromptTick = tick + countdownTicks;
        botsOnly = true;
        for (PlayerInfo p : seats) botsOnly &= ctx.isBot(p.id());
        startLoad();
    }

    // =====================================================================================
    // Loads: commit, collect nonces, derive, deal
    // =====================================================================================

    private void startLoad() {
        loadNo++;
        seed = new byte[RouletteRng.SEED_BYTES];
        ctx.secureRandom().nextBytes(seed);
        commit = RouletteRng.commitOf(seed);
        nonceBySeat = new byte[RouletteRng.MAX_SEATS][RouletteRng.NONCE_BYTES];
        received = new boolean[RouletteRng.MAX_SEATS];
        loaded = false;
        shells = new boolean[0];
        shellIndex = 0;
        liveTotal = blankTotal = 0;
        revealed.clear();
        peeks.clear();
        actor = RouletteCodec.NO_PLAYER;
        setPhase(Phase.COMMITTING);
        broadcast(MsgType.COMMIT, b -> RouletteCodec.encodeCommit(b, new RouletteCodec.Commit(loadNo, commit)));
    }

    private boolean allNoncesIn() {
        for (int s = 0; s < seats.size(); s++) {
            if (!received[s] && ctx.isConnected(seats.get(s).id())) return false;
        }
        return true;
    }

    private void arm() {
        byte[] outcome = RouletteRng.outcome(seed, loadNo, nonceBySeat);
        int total = ShellRng.shellCount(outcome);
        liveTotal = ShellRng.liveCount(outcome, total);
        blankTotal = total - liveTotal;
        shells = ShellRng.order(outcome, liveTotal, total);
        shellIndex = 0;
        loaded = true;
        List<RouletteCodec.Dealt> dealt = new ArrayList<>();
        for (int s = 0; s < seats.size(); s++) {
            if (health[s] <= 0) continue;
            List<Integer> given = new ArrayList<>();
            for (int item : ShellRng.dealtItems(outcome, s)) {
                if (items.get(s).size() >= RouletteRules.MAX_ITEMS) break;
                items.get(s).add(item);
                given.add(item);
            }
            dealt.add(new RouletteCodec.Dealt(seats.get(s).id(), given));
        }
        if (resumeActor < 0) {
            List<Integer> alive = aliveIds();
            resumeActor = alive.get(RouletteRng.firstActorIndex(outcome, alive.size()));
            resumeSame = true;
        }
        ctx.log("load " + loadNo + ": " + liveTotal + " live, " + blankTotal + " blank");
        RouletteCodec.Load load = new RouletteCodec.Load(nextStep(), loadNo, liveTotal, blankTotal, dealt);
        broadcast(MsgType.EVENT, b -> RouletteCodec.encodeLoad(b, load));
        // the start countdown is never shortened, only the animation
        waitRaw(Math.max(paced(LOAD_SHOW_TICKS), firstPromptTick - tick), () -> {
            if (resumeSame) beginTurn(resumeActor);
            else nextTurnAfter(resumeActor);
        });
    }

    /** Publishes the seed (and every nonce) so clients can replay the load. */
    private void reveal() {
        byte[] out = seed.clone();
        if (ctx.config().tamperRoulette()) out[0] ^= 1;
        broadcast(MsgType.REVEAL, b -> RouletteCodec.encodeReveal(b, new RouletteCodec.Reveal(loadNo, out, nonceBySeat)));
    }

    // =====================================================================================
    // Turns
    // =====================================================================================

    @Override
    public void tick(int t) {
        tick = t;
        switch (phase) {
            case COMMITTING -> {
                if (allNoncesIn() || t - phaseStart >= NONCE_TIMEOUT_TICKS) arm();
            }
            case AWAIT_ACTION -> {
                int limit = ctx.isConnected(actor) ? deadline : Math.min(deadline, turnStart + DISCONNECTED_TURN_TICKS);
                if (t >= limit) autoAct();
            }
            case WAIT -> {
                if (t >= waitUntil) afterWait.run();
            }
            case COMPLETE -> { }
        }
    }

    private void beginTurn(int p) {
        actor = p;
        cuffsUsed = false;
        turnStart = tick;
        deadline = tick + TURN_TIMEOUT_TICKS;
        prompt();
    }

    private void prompt() {
        setPhase(Phase.AWAIT_ACTION);
        promptStep = nextStep();
        int left = Math.max(0, deadline - tick);
        if (!ctx.isConnected(actor)) left = Math.min(left, Math.max(0, turnStart + DISCONNECTED_TURN_TICKS - tick));
        RouletteCodec.TurnPrompt p = new RouletteCodec.TurnPrompt(promptStep, actor, left, cuffsUsed, table());
        broadcast(MsgType.TURN_PROMPT, b -> RouletteCodec.encodeTurnPrompt(b, p));
    }

    /**
     * The turn passes clockwise to the next living player. A handcuffed player is skipped once
     * (and freed). If everyone else is cuffed it comes back round to p.
     */
    private void nextTurnAfter(int p) {
        int start = seatOf(p);
        int skips = 0;
        for (int i = 1; i <= 2 * seats.size(); i++) {
            int s = (start + i) % seats.size();
            if (health[s] <= 0) continue;
            int id = seats.get(s).id();
            if (cuffed[s]) {
                cuffed[s] = false;
                skips++;
                RouletteCodec.Skipped sk = new RouletteCodec.Skipped(nextStep(), id);
                broadcast(MsgType.EVENT, b -> RouletteCodec.encodeSkipped(b, sk));
                continue;
            }
            if (skips == 0) beginTurn(id);
            else waitThen(AFTER_SKIP_TICKS * skips, () -> beginTurn(id));
            return;
        }
    }

    /** Timeout: shoot yourself only if you know the shell is blank, otherwise a random opponent. */
    private void autoAct() {
        int seat = seatOf(actor);
        boolean knownBlank = !shells[shellIndex] && (liveLeft() == 0 || peeked(actor, shellIndex));
        int target = actor;
        if (!knownBlank) {
            List<Integer> opponents = new ArrayList<>();
            for (int s = 0; s < seats.size(); s++) if (s != seat && health[s] > 0) opponents.add(seats.get(s).id());
            target = opponents.get(ctx.random().nextInt(opponents.size()));
        }
        ctx.log("turn timeout: player " + actor + " shoots " + target);
        shoot(actor, target);
    }

    // =====================================================================================
    // Actions
    // =====================================================================================

    @Override
    public void onMessage(int playerId, int type, ByteBuffer body) {
        try {
            if (type == MsgType.NONCE) onNonce(playerId, RouletteCodec.decodeNonce(body));
            else if (type == MsgType.TURN_ACTION) onAction(playerId, RouletteCodec.decodeTurnAction(body));
            else ctx.log("unexpected message " + MsgType.name(type) + " from " + playerId);
        } catch (BufferUnderflowException e) {
            ctx.log("short message from " + playerId);
        }
    }

    private void onNonce(int p, RouletteCodec.Nonce n) {
        int seat = seatOf(p);
        if (phase != Phase.COMMITTING || n.loadNo() != loadNo || seat < 0 || received[seat]) return;
        nonceBySeat[seat] = n.nonce();
        received[seat] = true;
    }

    private void onAction(int p, RouletteCodec.TurnAction a) {
        String why = invalidReason(p, a);
        if (why != null) {
            ctx.log("invalid action from " + p + ": " + why + " " + a);
            return;
        }
        if (a.action() == RouletteCodec.ACTION_SHOOT) shoot(p, a.targetId());
        else useItem(p, a.item(), a.targetId());
    }

    /** null if the action is allowed right now. */
    private String invalidReason(int p, RouletteCodec.TurnAction a) {
        if (phase != Phase.AWAIT_ACTION) return "not waiting for an action";
        if (p != actor) return "not your turn";
        if (a.promptStep() != promptStep) return "stale prompt";
        int seat = seatOf(p);
        if (a.action() == RouletteCodec.ACTION_SHOOT) {
            int t = seatOf(a.targetId());
            return t < 0 || health[t] <= 0 ? "bad target" : null;
        }
        if (a.action() != RouletteCodec.ACTION_ITEM) return "unknown action";
        if (!RouletteRules.isItem(a.item()) || !items.get(seat).contains(a.item())) return "item not held";
        return switch (a.item()) {
            case RouletteRules.ITEM_CIGARETTES -> health[seat] >= RouletteRules.MAX_HEALTH ? "health is full" : null;
            case RouletteRules.ITEM_SAW -> sawActive ? "saw already on" : null;
            case RouletteRules.ITEM_CUFFS -> {
                int t = seatOf(a.targetId());
                if (cuffsUsed) yield "cuffs already used this turn";
                if (t < 0 || t == seat || health[t] <= 0) yield "bad cuffs target";
                yield cuffed[t] ? "already cuffed" : null;
            }
            default -> null;
        };
    }

    private void useItem(int p, int item, int target) {
        int seat = seatOf(p);
        items.get(seat).remove(Integer.valueOf(item));
        int index = shellIndex;
        int result = 0;
        int shownTarget = RouletteCodec.NO_PLAYER;
        boolean emptied = false;
        switch (item) {
            case RouletteRules.ITEM_MAGNIFIER -> {
                peeks.add(new int[] {p, index});
                RouletteCodec.Peek peek = new RouletteCodec.Peek(loadNo, index, shells[index]);
                sendPrivate(p, b -> RouletteCodec.encodePeek(b, peek));
            }
            case RouletteRules.ITEM_CIGARETTES -> {
                health[seat]++;
                result = health[seat];
            }
            case RouletteRules.ITEM_BEER -> {
                result = shells[index] ? 1 : 0;
                revealed.add(new RouletteCodec.Shell(index, shells[index]));
                shellIndex++;
                emptied = shellIndex >= shells.length;
            }
            case RouletteRules.ITEM_SAW -> sawActive = true;
            case RouletteRules.ITEM_CUFFS -> {
                cuffed[seatOf(target)] = true;
                cuffsUsed = true;
                shownTarget = target;
            }
            default -> { }
        }
        RouletteCodec.ItemUsed ev = new RouletteCodec.ItemUsed(nextStep(), loadNo, p, item, shownTarget, index, result);
        broadcast(MsgType.EVENT, b -> RouletteCodec.encodeItemUsed(b, ev));
        // the item animation does not eat into the player's thinking time
        deadline += paced(AFTER_ITEM_TICKS);
        if (emptied) {
            reveal();
            resumeActor = p;
            resumeSame = true;
            waitThen(AFTER_ITEM_TICKS, this::startLoad);
        } else {
            waitThen(AFTER_ITEM_TICKS, this::prompt);
        }
    }

    private void shoot(int shooter, int target) {
        int t = seatOf(target);
        int index = shellIndex;
        boolean live = shells[index];
        int damage = live ? (sawActive ? RouletteRules.SAW_DAMAGE : 1) : 0;
        sawActive = false;
        health[t] = Math.max(0, health[t] - damage);
        revealed.add(new RouletteCodec.Shell(index, live));
        shellIndex++;
        RouletteCodec.Shot ev = new RouletteCodec.Shot(nextStep(), loadNo, shooter, target, index, live, damage, health[t]);
        broadcast(MsgType.EVENT, b -> RouletteCodec.encodeShot(b, ev));
        if (health[t] == 0) {
            eliminated.add(target);
            cuffed[t] = false;
            items.get(t).clear();
            ctx.log("player " + target + " is out (shot by " + shooter + ")");
        }
        actor = RouletteCodec.NO_PLAYER;
        // a blank at yourself keeps the turn; anything else passes it
        boolean keep = !live && shooter == target;
        int after = live ? AFTER_SHOT_TICKS : AFTER_BLANK_TICKS;
        List<Integer> alive = aliveIds();
        if (alive.size() <= 1) {
            reveal();
            int winner = alive.isEmpty() ? shooter : alive.get(0);
            RouletteCodec.GameOver over = new RouletteCodec.GameOver(nextStep(), winner);
            broadcast(MsgType.EVENT, b -> RouletteCodec.encodeGameOver(b, over));
            waitThen(AFTER_GAME_OVER_TICKS, () -> setPhase(Phase.COMPLETE));
        } else if (shellIndex >= shells.length) {
            reveal();
            resumeActor = shooter;
            resumeSame = keep;
            waitThen(after, this::startLoad);
        } else if (keep) {
            waitThen(after, () -> beginTurn(shooter));
        } else {
            waitThen(after, () -> nextTurnAfter(shooter));
        }
    }

    /** Animation gaps; the rules (turn timer, nonce timeout) never change. */
    private void waitThen(int ticks, Runnable next) {
        waitRaw(paced(ticks), next);
    }

    private int paced(int ticks) {
        return botsOnly ? ticks / BOTS_ONLY_SPEEDUP : ticks;
    }

    private void waitRaw(int ticks, Runnable next) {
        waitUntil = tick + ticks;
        afterWait = next;
        setPhase(Phase.WAIT);
    }

    private void setPhase(Phase p) {
        phase = p;
        phaseStart = tick;
    }

    // =====================================================================================
    // Reconnect
    // =====================================================================================

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        if (!connected || seatOf(playerId) < 0) return;
        List<RouletteCodec.Shell> mine = new ArrayList<>();
        for (int[] pk : peeks) if (pk[0] == playerId) mine.add(new RouletteCodec.Shell(pk[1], shells[pk[1]]));
        boolean turn = phase == Phase.AWAIT_ACTION;
        RouletteCodec.StateSync sync = new RouletteCodec.StateSync(step, turn ? actor : RouletteCodec.NO_PLAYER,
                turn ? Math.max(0, deadline - tick) : 0, cuffsUsed, commit, liveTotal, blankTotal, table(),
                List.copyOf(revealed), mine);
        sendPrivate(playerId, b -> RouletteCodec.encodeStateSync(b, sync));
    }

    // =====================================================================================
    // Results
    // =====================================================================================

    @Override public boolean isComplete() { return phase == Phase.COMPLETE; }

    /**
     * The living rank by health (ties share: the last one standing is simply 1st); the eliminated
     * follow, last out first. Also used on a force-end at the time cap.
     */
    @Override
    public Map<Integer, Integer> placements() {
        Map<Integer, Integer> out = new TreeMap<>();
        int aliveCount = 0;
        for (int s = 0; s < seats.size(); s++) {
            if (health[s] <= 0) continue;
            aliveCount++;
            int better = 0;
            for (int o = 0; o < seats.size(); o++) if (health[o] > health[s]) better++;
            out.put(seats.get(s).id(), 1 + better);
        }
        int place = aliveCount + 1;
        for (int i = eliminated.size() - 1; i >= 0; i--) out.put(eliminated.get(i), place++);
        return out;
    }

    @Override public int maxDurationTicks() { return MAX_DURATION_TICKS; }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    private RouletteCodec.Table table() {
        List<RouletteCodec.SeatState> list = new ArrayList<>();
        for (int s = 0; s < seats.size(); s++) {
            list.add(new RouletteCodec.SeatState(seats.get(s).id(), health[s], cuffed[s], List.copyOf(items.get(s))));
        }
        return new RouletteCodec.Table(loadNo, shellIndex, shells.length, liveLeft(), blankLeft(), sawActive, list);
    }

    private int liveLeft() {
        int n = 0;
        for (int i = shellIndex; i < shells.length; i++) if (shells[i]) n++;
        return n;
    }

    private int blankLeft() {
        return shells.length - shellIndex - liveLeft();
    }

    private boolean peeked(int p, int index) {
        for (int[] pk : peeks) if (pk[0] == p && pk[1] == index) return true;
        return false;
    }

    private List<Integer> aliveIds() {
        List<Integer> out = new ArrayList<>();
        for (int s = 0; s < seats.size(); s++) if (health[s] > 0) out.add(seats.get(s).id());
        return out;
    }

    private int seatOf(int playerId) {
        for (int s = 0; s < seats.size(); s++) if (seats.get(s).id() == playerId) return s;
        return -1;
    }

    private int nextStep() {
        step = (step + 1) & RouletteCodec.STEP_MASK;
        return step;
    }

    private interface Body { void write(ByteBuffer b); }

    private void broadcast(int type, Body body) {
        scratch.clear();
        scratch.put((byte) id().code);
        body.write(scratch);
        ctx.broadcast(Connection.CH_TURN, type, scratch.array(), scratch.position());
    }

    private void sendPrivate(int playerId, Body body) {
        scratch.clear();
        scratch.put((byte) id().code);
        body.write(scratch);
        ctx.sendTo(playerId, Connection.CH_TURN, MsgType.PRIVATE_EVENT, scratch.array(), scratch.position());
    }

    // visible for tests
    int actor() { return actor; }
    int loadNo() { return loadNo; }
    int promptStep() { return promptStep; }
    boolean[] shells() { return shells; }
    int shellIndex() { return shellIndex; }
    int health(int playerId) { return health[seatOf(playerId)]; }
    List<Integer> items(int playerId) { return items.get(seatOf(playerId)); }
    boolean loaded() { return loaded; }
    void giveItem(int playerId, int item) { items.get(seatOf(playerId)).add(item); }
    List<Integer> alive() { return aliveIds(); }
}
