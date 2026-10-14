package party.common.game.roulette;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import party.common.net.ByteIO;

/**
 * Buckshot Roulette payloads (docs/games/10 §4). Everything here comes after the gameId byte,
 * which the caller writes and reads. Event encoders write their event code; the receiver reads
 * the code itself to dispatch, then calls the matching decoder.
 *
 * The TURN channel is reliable but UNORDERED, so every public EVENT and TURN_PROMPT carries a
 * game-wide {@code step} counter: receivers replay them in step order. COMMIT / NONCE / REVEAL /
 * PEEK are keyed by load number instead and can be handled whenever they arrive.
 */
public final class RouletteCodec {
    public static final int ACTION_SHOOT = 1;
    public static final int ACTION_ITEM = 2;

    public static final int EV_LOAD = 1;
    public static final int EV_ITEM_USED = 2;
    public static final int EV_SHOT = 3;
    public static final int EV_SKIPPED = 4;
    public static final int EV_GAME_OVER = 5;
    /** Private: the magnifier's answer, sent only to the player who used it. */
    public static final int EV_PEEK = 8;
    /** Private: everything a reconnecting player may know. */
    public static final int EV_STATE_SYNC = 9;

    public static final int NO_PLAYER = 255;
    public static final int COMMIT_BYTES = 32;
    /** Steps are u16 on the wire. */
    public static final int STEP_MASK = 0xFFFF;

    public record Commit(int loadNo, byte[] commit) {}
    public record Nonce(int loadNo, byte[] nonce) {}
    public record Reveal(int loadNo, byte[] seed, byte[][] nonceBySeat) {}

    /** One seat as everyone sees it. health 0 = out. */
    public record SeatState(int playerId, int health, boolean cuffed, List<Integer> items) {}

    /** The whole public table. liveLeft/blankLeft follow from the announced counts and the shells already seen. */
    public record Table(int loadNo, int shellIndex, int shellCount, int liveLeft, int blankLeft, boolean sawActive,
                        List<SeatState> seats) {}

    /** Self-contained: a client that only ever saw the latest prompt still knows the full public state. */
    public record TurnPrompt(int step, int actorId, int timeoutTicks, boolean cuffsUsed, Table table) {}

    /** C->S. promptStep = the step of the TURN_PROMPT this answers (stale answers are ignored). */
    public record TurnAction(int promptStep, int action, int item, int targetId) {}

    public record Dealt(int playerId, List<Integer> items) {}
    public record Load(int step, int loadNo, int live, int blank, List<Dealt> dealt) {}

    /** result: beer -> 1 live / 0 blank (the ejected shell); cigarettes -> health after; others 0. */
    public record ItemUsed(int step, int loadNo, int actorId, int item, int targetId, int shellIndex, int result) {}

    public record Shot(int step, int loadNo, int shooterId, int targetId, int shellIndex, boolean live, int damage,
                       int healthAfter) {}

    public record Skipped(int step, int playerId) {}
    public record GameOver(int step, int winnerId) {}
    public record Peek(int loadNo, int shellIndex, boolean live) {}
    public record Shell(int shellIndex, boolean live) {}

    /**
     * Reconnect: the public table, the current commitment and announced counts, the shells revealed
     * so far in this load (fired or ejected) and the reconnecting player's own peeks. Nothing else.
     * liveTotal = blankTotal = 0 while the load is still being committed.
     */
    public record StateSync(int step, int actorId, int timeoutTicksLeft, boolean cuffsUsed, byte[] commit,
                            int liveTotal, int blankTotal, Table table, List<Shell> revealed, List<Shell> peeks) {}

    private RouletteCodec() {}

    // ---- commit-reveal (layouts fixed by docs/03 §5.1) ----

    public static void encodeCommit(ByteBuffer b, Commit m) {
        ByteIO.putU8(b, m.loadNo());
        b.put(m.commit(), 0, COMMIT_BYTES);
    }

    public static Commit decodeCommit(ByteBuffer b) {
        return new Commit(ByteIO.getU8(b), bytes(b, COMMIT_BYTES));
    }

    public static void encodeNonce(ByteBuffer b, Nonce m) {
        ByteIO.putU8(b, m.loadNo());
        b.put(m.nonce(), 0, RouletteRng.NONCE_BYTES);
    }

    public static Nonce decodeNonce(ByteBuffer b) {
        return new Nonce(ByteIO.getU8(b), bytes(b, RouletteRng.NONCE_BYTES));
    }

    public static void encodeReveal(ByteBuffer b, Reveal m) {
        ByteIO.putU8(b, m.loadNo());
        b.put(m.seed(), 0, RouletteRng.SEED_BYTES);
        for (int s = 0; s < RouletteRng.MAX_SEATS; s++) b.put(m.nonceBySeat()[s], 0, RouletteRng.NONCE_BYTES);
    }

    public static Reveal decodeReveal(ByteBuffer b) {
        int load = ByteIO.getU8(b);
        byte[] seed = bytes(b, RouletteRng.SEED_BYTES);
        byte[][] nonces = new byte[RouletteRng.MAX_SEATS][];
        for (int s = 0; s < nonces.length; s++) nonces[s] = bytes(b, RouletteRng.NONCE_BYTES);
        return new Reveal(load, seed, nonces);
    }

    // ---- turns ----

    public static void encodeTurnPrompt(ByteBuffer b, TurnPrompt m) {
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU16(b, m.timeoutTicks());
        ByteIO.putU8(b, m.cuffsUsed() ? 1 : 0);
        putTable(b, m.table());
    }

    public static TurnPrompt decodeTurnPrompt(ByteBuffer b) {
        int step = ByteIO.getU16(b);
        int actor = ByteIO.getU8(b);
        int timeout = ByteIO.getU16(b);
        boolean cuffs = ByteIO.getU8(b) != 0;
        return new TurnPrompt(step, actor, timeout, cuffs, getTable(b));
    }

    public static void encodeTurnAction(ByteBuffer b, TurnAction m) {
        ByteIO.putU16(b, m.promptStep());
        ByteIO.putU8(b, m.action());
        ByteIO.putU8(b, m.item());
        ByteIO.putU8(b, m.targetId());
    }

    public static TurnAction decodeTurnAction(ByteBuffer b) {
        return new TurnAction(ByteIO.getU16(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b));
    }

    // ---- public events ----

    public static void encodeLoad(ByteBuffer b, Load m) {
        ByteIO.putU8(b, EV_LOAD);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.loadNo());
        ByteIO.putU8(b, m.live());
        ByteIO.putU8(b, m.blank());
        ByteIO.putU8(b, m.dealt().size());
        for (Dealt d : m.dealt()) {
            ByteIO.putU8(b, d.playerId());
            putList(b, d.items());
        }
    }

    public static Load decodeLoad(ByteBuffer b) {
        int step = ByteIO.getU16(b);
        int load = ByteIO.getU8(b);
        int live = ByteIO.getU8(b);
        int blank = ByteIO.getU8(b);
        int n = ByteIO.getU8(b);
        List<Dealt> dealt = new ArrayList<>(n);
        for (int i = 0; i < n; i++) dealt.add(new Dealt(ByteIO.getU8(b), getList(b)));
        return new Load(step, load, live, blank, dealt);
    }

    public static void encodeItemUsed(ByteBuffer b, ItemUsed m) {
        ByteIO.putU8(b, EV_ITEM_USED);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.loadNo());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU8(b, m.item());
        ByteIO.putU8(b, m.targetId());
        ByteIO.putU8(b, m.shellIndex());
        ByteIO.putU8(b, m.result());
    }

    public static ItemUsed decodeItemUsed(ByteBuffer b) {
        return new ItemUsed(ByteIO.getU16(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b),
                ByteIO.getU8(b), ByteIO.getU8(b));
    }

    public static void encodeShot(ByteBuffer b, Shot m) {
        ByteIO.putU8(b, EV_SHOT);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.loadNo());
        ByteIO.putU8(b, m.shooterId());
        ByteIO.putU8(b, m.targetId());
        ByteIO.putU8(b, m.shellIndex());
        ByteIO.putU8(b, m.live() ? 1 : 0);
        ByteIO.putU8(b, m.damage());
        ByteIO.putU8(b, m.healthAfter());
    }

    public static Shot decodeShot(ByteBuffer b) {
        return new Shot(ByteIO.getU16(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b),
                ByteIO.getU8(b) != 0, ByteIO.getU8(b), ByteIO.getU8(b));
    }

    public static void encodeSkipped(ByteBuffer b, Skipped m) {
        ByteIO.putU8(b, EV_SKIPPED);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.playerId());
    }

    public static Skipped decodeSkipped(ByteBuffer b) {
        return new Skipped(ByteIO.getU16(b), ByteIO.getU8(b));
    }

    public static void encodeGameOver(ByteBuffer b, GameOver m) {
        ByteIO.putU8(b, EV_GAME_OVER);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.winnerId());
    }

    public static GameOver decodeGameOver(ByteBuffer b) {
        return new GameOver(ByteIO.getU16(b), ByteIO.getU8(b));
    }

    // ---- private events ----

    public static void encodePeek(ByteBuffer b, Peek m) {
        ByteIO.putU8(b, EV_PEEK);
        ByteIO.putU8(b, m.loadNo());
        ByteIO.putU8(b, m.shellIndex());
        ByteIO.putU8(b, m.live() ? 1 : 0);
    }

    public static Peek decodePeek(ByteBuffer b) {
        return new Peek(ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b) != 0);
    }

    public static void encodeStateSync(ByteBuffer b, StateSync m) {
        ByteIO.putU8(b, EV_STATE_SYNC);
        ByteIO.putU16(b, m.step());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU16(b, m.timeoutTicksLeft());
        ByteIO.putU8(b, m.cuffsUsed() ? 1 : 0);
        b.put(m.commit(), 0, COMMIT_BYTES);
        ByteIO.putU8(b, m.liveTotal());
        ByteIO.putU8(b, m.blankTotal());
        putTable(b, m.table());
        putShells(b, m.revealed());
        putShells(b, m.peeks());
    }

    public static StateSync decodeStateSync(ByteBuffer b) {
        int step = ByteIO.getU16(b);
        int actor = ByteIO.getU8(b);
        int timeout = ByteIO.getU16(b);
        boolean cuffs = ByteIO.getU8(b) != 0;
        byte[] commit = bytes(b, COMMIT_BYTES);
        int live = ByteIO.getU8(b);
        int blank = ByteIO.getU8(b);
        Table table = getTable(b);
        List<Shell> revealed = getShells(b);
        List<Shell> peeks = getShells(b);
        return new StateSync(step, actor, timeout, cuffs, commit, live, blank, table, revealed, peeks);
    }

    // ---- shared pieces ----

    private static void putTable(ByteBuffer b, Table t) {
        ByteIO.putU8(b, t.loadNo());
        ByteIO.putU8(b, t.shellIndex());
        ByteIO.putU8(b, t.shellCount());
        ByteIO.putU8(b, t.liveLeft());
        ByteIO.putU8(b, t.blankLeft());
        ByteIO.putU8(b, t.sawActive() ? 1 : 0);
        ByteIO.putU8(b, t.seats().size());
        for (SeatState s : t.seats()) {
            ByteIO.putU8(b, s.playerId());
            ByteIO.putU8(b, s.health());
            ByteIO.putU8(b, s.cuffed() ? 1 : 0);
            putList(b, s.items());
        }
    }

    private static Table getTable(ByteBuffer b) {
        int load = ByteIO.getU8(b);
        int index = ByteIO.getU8(b);
        int count = ByteIO.getU8(b);
        int live = ByteIO.getU8(b);
        int blank = ByteIO.getU8(b);
        boolean saw = ByteIO.getU8(b) != 0;
        int n = ByteIO.getU8(b);
        List<SeatState> seats = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = ByteIO.getU8(b);
            int health = ByteIO.getU8(b);
            boolean cuffed = ByteIO.getU8(b) != 0;
            seats.add(new SeatState(id, health, cuffed, getList(b)));
        }
        return new Table(load, index, count, live, blank, saw, seats);
    }

    private static void putShells(ByteBuffer b, List<Shell> shells) {
        ByteIO.putU8(b, shells.size());
        for (Shell s : shells) {
            ByteIO.putU8(b, s.shellIndex());
            ByteIO.putU8(b, s.live() ? 1 : 0);
        }
    }

    private static List<Shell> getShells(ByteBuffer b) {
        int n = ByteIO.getU8(b);
        List<Shell> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(new Shell(ByteIO.getU8(b), ByteIO.getU8(b) != 0));
        return out;
    }

    private static void putList(ByteBuffer b, List<Integer> values) {
        ByteIO.putU8(b, values.size());
        for (int v : values) ByteIO.putU8(b, v);
    }

    private static List<Integer> getList(ByteBuffer b) {
        int n = ByteIO.getU8(b);
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(ByteIO.getU8(b));
        return out;
    }

    private static byte[] bytes(ByteBuffer b, int n) {
        byte[] out = new byte[n];
        b.get(out);
        return out;
    }
}
