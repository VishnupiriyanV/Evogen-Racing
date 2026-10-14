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
import party.common.net.Connection;
import party.common.net.MsgType;

/**
 * Russian Roulette (docs/games/10): the server owns the turn and the cylinder. Each cylinder is
 * committed (SHA-256 of a secret seed) before players send nonces, and revealed after the bang,
 * so every client can check the server did not cheat.
 */
public final class RouletteGame implements Minigame {
    public static final int CHAMBERS = RouletteRng.CHAMBERS;
    public static final int SPINS_PER_PLAYER = 1;
    public static final int TURN_TIMEOUT_TICKS = 300;
    public static final int DISCONNECTED_TURN_TICKS = 60;
    public static final int NONCE_TIMEOUT_TICKS = 90;
    public static final int AFTER_CLICK_TICKS = 45;
    public static final int AFTER_BANG_TICKS = 105;
    public static final int MAX_DURATION_TICKS = 5400;

    private enum Phase { COMMITTING, ARMED, AWAIT_ACTION, WAIT, COMPLETE }

    private final ByteBuffer scratch = ByteBuffer.allocate(Connection.MAX_RELIABLE_BODY);
    private GameContext ctx;
    private List<PlayerInfo> seats = List.of();
    private final List<Integer> alive = new ArrayList<>();
    private final List<Integer> eliminated = new ArrayList<>();
    private int[] spinsLeft;
    private Phase phase = Phase.COMMITTING;
    private int phaseStart;
    private int firstPromptTick;
    private int tick;

    private int cylinderNo;
    private byte[] seed;
    private byte[] commit;
    private byte[][] nonceBySeat;
    private boolean[] received = new boolean[RouletteRng.MAX_SEATS];
    private byte[] outcome;
    private int bullet, chamber, spinIndex, shotsSinceSpin;
    private int actor = RouletteCodec.NO_ACTOR;
    private int nextActorAfter = -1;
    private int promptTick;
    private final List<RouletteCodec.Pull> pulls = new ArrayList<>();
    private int waitUntil;
    private Runnable afterWait;

    @Override public MinigameId id() { return MinigameId.ROULETTE; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        tick = ctx.tick();
        spinsLeft = new int[RouletteRng.MAX_SEATS];
        for (int s = 0; s < seats.size(); s++) {
            alive.add(seats.get(s).id());
            spinsLeft[s] = SPINS_PER_PLAYER;
        }
        firstPromptTick = tick + countdownTicks;
        startCylinder();
    }

    // =====================================================================================
    // Cylinder lifecycle
    // =====================================================================================

    private void startCylinder() {
        cylinderNo++;
        seed = new byte[RouletteRng.SEED_BYTES];
        ctx.secureRandom().nextBytes(seed);
        commit = RouletteRng.commitOf(seed);
        nonceBySeat = new byte[RouletteRng.MAX_SEATS][RouletteRng.NONCE_BYTES];
        received = new boolean[RouletteRng.MAX_SEATS];
        pulls.clear();
        setPhase(Phase.COMMITTING);
        broadcast(MsgType.COMMIT, b -> RouletteCodec.encodeCommit(b, new RouletteCodec.Commit(cylinderNo, commit)));
    }

    private boolean allNoncesIn() {
        for (int s = 0; s < seats.size(); s++) {
            if (!received[s] && ctx.isConnected(seats.get(s).id())) return false;
        }
        return true;
    }

    private void arm() {
        outcome = RouletteRng.outcome(seed, cylinderNo, nonceBySeat);
        bullet = RouletteRng.bulletChamber(outcome);
        chamber = 0;
        spinIndex = 0;
        shotsSinceSpin = 0;
        actor = nextActorAfter < 0
                ? alive.get(RouletteRng.firstActorIndex(outcome, alive.size()))
                : nextAlive(nextActorAfter);
        ctx.log("cylinder " + cylinderNo + " armed, " + alive.size() + " alive");
        setPhase(Phase.ARMED);
    }

    @Override
    public void tick(int t) {
        tick = t;
        switch (phase) {
            case COMMITTING -> {
                if (allNoncesIn() || t - phaseStart >= NONCE_TIMEOUT_TICKS) arm();
            }
            case ARMED -> {
                if (t < firstPromptTick) return; // let the start countdown finish
                broadcast(MsgType.EVENT, b -> RouletteCodec.encodeCylinderArmed(b, new RouletteCodec.CylinderArmed(cylinderNo, List.copyOf(alive))));
                sendPrompt();
            }
            case AWAIT_ACTION -> {
                if (t - promptTick >= turnLimit()) resolve(actor, RouletteCodec.ACTION_PULL);
            }
            case WAIT -> {
                if (t >= waitUntil) afterWait.run();
            }
            case COMPLETE -> { }
        }
    }

    private int turnLimit() {
        return ctx.isConnected(actor) ? TURN_TIMEOUT_TICKS : DISCONNECTED_TURN_TICKS;
    }

    private void sendPrompt() {
        promptTick = tick;
        setPhase(Phase.AWAIT_ACTION);
        RouletteCodec.TurnPrompt p = new RouletteCodec.TurnPrompt(cylinderNo, actor, turnLimit(),
                spinsLeft[seatOf(actor)], chamber, shotsSinceSpin);
        broadcast(MsgType.TURN_PROMPT, b -> RouletteCodec.encodeTurnPrompt(b, p));
    }

    private void resolve(int p, int action) {
        boolean spun = false;
        if (action == RouletteCodec.ACTION_SPIN_AND_PULL) {
            spinsLeft[seatOf(p)]--;
            chamber = RouletteRng.spinChamber(outcome, spinIndex++);
            shotsSinceSpin = 0;
            spun = true;
        }
        int fired = chamber;
        boolean bang = fired == bullet;
        pulls.add(new RouletteCodec.Pull(p, spun, fired, bang));
        RouletteCodec.PullResult result = new RouletteCodec.PullResult(cylinderNo, p, spun, fired, bang);
        broadcast(MsgType.EVENT, b -> RouletteCodec.encodePullResult(b, result));
        if (bang) {
            alive.remove(Integer.valueOf(p));
            eliminated.add(p);
            ctx.log("bang: player " + p + " is out");
            byte[] revealed = seed.clone();
            if (ctx.config().tamperRoulette()) revealed[0] ^= 1;
            broadcast(MsgType.REVEAL, b -> RouletteCodec.encodeReveal(b, new RouletteCodec.Reveal(cylinderNo, revealed, nonceBySeat)));
            actor = RouletteCodec.NO_ACTOR;
            if (alive.size() <= 1) {
                int winner = alive.isEmpty() ? p : alive.get(0);
                broadcast(MsgType.EVENT, b -> RouletteCodec.encodeGameOver(b, winner));
                waitThen(AFTER_BANG_TICKS, () -> setPhase(Phase.COMPLETE));
            } else {
                nextActorAfter = p;
                waitThen(AFTER_BANG_TICKS, this::startCylinder);
            }
        } else {
            chamber = (chamber + 1) % CHAMBERS;
            shotsSinceSpin++;
            actor = nextAlive(p);
            waitThen(AFTER_CLICK_TICKS, this::sendPrompt);
        }
    }

    private void waitThen(int ticks, Runnable next) {
        waitUntil = tick + ticks;
        afterWait = next;
        setPhase(Phase.WAIT);
    }

    private void setPhase(Phase p) {
        phase = p;
        phaseStart = tick;
    }

    // =====================================================================================
    // Messages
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
        if (phase != Phase.COMMITTING || n.cylinderNo() != cylinderNo || seat < 0 || received[seat]) return;
        nonceBySeat[seat] = n.nonce();
        received[seat] = true;
    }

    private void onAction(int p, int action) {
        boolean valid = phase == Phase.AWAIT_ACTION && p == actor
                && (action == RouletteCodec.ACTION_PULL
                    || (action == RouletteCodec.ACTION_SPIN_AND_PULL && spinsLeft[seatOf(p)] > 0));
        if (!valid) {
            ctx.log("invalid action " + action + " from " + p + " (actor " + actor + ", phase " + phase + ")");
            return;
        }
        resolve(p, action);
    }

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        if (!connected) return;
        int[] spins = spinsLeft.clone();
        int left = phase == Phase.AWAIT_ACTION ? Math.max(0, turnLimit() - (tick - promptTick)) : 0;
        RouletteCodec.StateSync sync = new RouletteCodec.StateSync(cylinderNo, commit, List.copyOf(alive), spins,
                chamber, shotsSinceSpin, phase == Phase.AWAIT_ACTION ? actor : RouletteCodec.NO_ACTOR, left, List.copyOf(pulls));
        scratch.clear();
        scratch.put((byte) id().code);
        RouletteCodec.encodeStateSync(scratch, sync);
        ctx.sendTo(playerId, Connection.CH_TURN, MsgType.PRIVATE_EVENT, scratch.array(), scratch.position());
    }

    // =====================================================================================
    // Results
    // =====================================================================================

    @Override public boolean isComplete() { return phase == Phase.COMPLETE; }

    /** Winner (or everyone still alive on a force-end) shares 1st; the eliminated follow, last out first. */
    @Override
    public Map<Integer, Integer> placements() {
        Map<Integer, Integer> out = new TreeMap<>();
        for (int id : alive) out.put(id, 1);
        int place = alive.size() + 1;
        for (int i = eliminated.size() - 1; i >= 0; i--) out.put(eliminated.get(i), place++);
        return out;
    }

    @Override public int maxDurationTicks() { return MAX_DURATION_TICKS; }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    private int seatOf(int playerId) {
        for (int s = 0; s < seats.size(); s++) if (seats.get(s).id() == playerId) return s;
        return -1;
    }

    /** The next alive player clockwise (by seat) after p; p itself may already be out. */
    private int nextAlive(int p) {
        int start = seatOf(p);
        for (int i = 1; i <= seats.size(); i++) {
            int id = seats.get((start + i) % seats.size()).id();
            if (alive.contains(id)) return id;
        }
        return p;
    }

    private interface Body { void write(ByteBuffer b); }

    private void broadcast(int type, Body body) {
        scratch.clear();
        scratch.put((byte) id().code);
        body.write(scratch);
        ctx.broadcast(Connection.CH_TURN, type, scratch.array(), scratch.position());
    }

    // visible for tests
    int actor() { return actor; }
    int cylinderNo() { return cylinderNo; }
    int bullet() { return bullet; }
    int chamber() { return chamber; }
    byte[] seed() { return seed; }
    List<Integer> alive() { return alive; }
}
