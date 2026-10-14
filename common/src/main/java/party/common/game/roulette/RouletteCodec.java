package party.common.game.roulette;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import party.common.net.ByteIO;

/**
 * Russian Roulette payloads (docs/games/10 §4). Everything here comes after the gameId byte,
 * which the caller writes and reads.
 */
public final class RouletteCodec {
    public static final int ACTION_PULL = 1;
    public static final int ACTION_SPIN_AND_PULL = 2;

    public static final int EV_CYLINDER_ARMED = 1;
    public static final int EV_PULL_RESULT = 2;
    public static final int EV_GAME_OVER = 3;
    public static final int EV_STATE_SYNC = 9;

    public static final int NO_ACTOR = 255;
    public static final int COMMIT_BYTES = 32;

    public record Commit(int cylinderNo, byte[] commit) {}
    public record Nonce(int cylinderNo, byte[] nonce) {}
    public record Reveal(int cylinderNo, byte[] seed, byte[][] nonceBySeat) {}
    public record TurnPrompt(int cylinderNo, int actorId, int timeoutTicks, int actorSpinsLeft, int chamber, int shotsSinceSpin) {}
    public record CylinderArmed(int cylinderNo, List<Integer> aliveIds) {}
    public record PullResult(int cylinderNo, int actorId, boolean spun, int chamber, boolean bang) {}
    public record Pull(int actorId, boolean spun, int chamber, boolean bang) {}
    /** Everything a reconnecting player needs; spinsLeft is by seat index. */
    public record StateSync(int cylinderNo, byte[] commit, List<Integer> aliveIds, int[] spinsLeft, int chamber,
                            int shotsSinceSpin, int actorId, int timeoutTicksLeft, List<Pull> pulls) {}

    private RouletteCodec() {}

    public static void encodeCommit(ByteBuffer b, Commit m) {
        ByteIO.putU8(b, m.cylinderNo());
        b.put(m.commit(), 0, COMMIT_BYTES);
    }

    public static Commit decodeCommit(ByteBuffer b) {
        return new Commit(ByteIO.getU8(b), bytes(b, COMMIT_BYTES));
    }

    public static void encodeNonce(ByteBuffer b, Nonce m) {
        ByteIO.putU8(b, m.cylinderNo());
        b.put(m.nonce(), 0, RouletteRng.NONCE_BYTES);
    }

    public static Nonce decodeNonce(ByteBuffer b) {
        return new Nonce(ByteIO.getU8(b), bytes(b, RouletteRng.NONCE_BYTES));
    }

    public static void encodeReveal(ByteBuffer b, Reveal m) {
        ByteIO.putU8(b, m.cylinderNo());
        b.put(m.seed(), 0, RouletteRng.SEED_BYTES);
        for (int s = 0; s < RouletteRng.MAX_SEATS; s++) b.put(m.nonceBySeat()[s], 0, RouletteRng.NONCE_BYTES);
    }

    public static Reveal decodeReveal(ByteBuffer b) {
        int cyl = ByteIO.getU8(b);
        byte[] seed = bytes(b, RouletteRng.SEED_BYTES);
        byte[][] nonces = new byte[RouletteRng.MAX_SEATS][];
        for (int s = 0; s < nonces.length; s++) nonces[s] = bytes(b, RouletteRng.NONCE_BYTES);
        return new Reveal(cyl, seed, nonces);
    }

    public static void encodeTurnPrompt(ByteBuffer b, TurnPrompt m) {
        ByteIO.putU8(b, m.cylinderNo());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU16(b, m.timeoutTicks());
        ByteIO.putU8(b, m.actorSpinsLeft());
        ByteIO.putU8(b, m.chamber());
        ByteIO.putU8(b, m.shotsSinceSpin());
    }

    public static TurnPrompt decodeTurnPrompt(ByteBuffer b) {
        return new TurnPrompt(ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU16(b), ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b));
    }

    public static void encodeTurnAction(ByteBuffer b, int action) { ByteIO.putU8(b, action); }
    public static int decodeTurnAction(ByteBuffer b) { return ByteIO.getU8(b); }

    // ---- events: the encoder writes the event code, the caller reads it to dispatch ----

    public static void encodeCylinderArmed(ByteBuffer b, CylinderArmed m) {
        ByteIO.putU8(b, EV_CYLINDER_ARMED);
        ByteIO.putU8(b, m.cylinderNo());
        putIds(b, m.aliveIds());
    }

    public static CylinderArmed decodeCylinderArmed(ByteBuffer b) {
        return new CylinderArmed(ByteIO.getU8(b), getIds(b));
    }

    public static void encodePullResult(ByteBuffer b, PullResult m) {
        ByteIO.putU8(b, EV_PULL_RESULT);
        ByteIO.putU8(b, m.cylinderNo());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU8(b, m.spun() ? 1 : 0);
        ByteIO.putU8(b, m.chamber());
        ByteIO.putU8(b, m.bang() ? 1 : 0);
    }

    public static PullResult decodePullResult(ByteBuffer b) {
        return new PullResult(ByteIO.getU8(b), ByteIO.getU8(b), ByteIO.getU8(b) != 0, ByteIO.getU8(b), ByteIO.getU8(b) != 0);
    }

    public static void encodeGameOver(ByteBuffer b, int winnerId) {
        ByteIO.putU8(b, EV_GAME_OVER);
        ByteIO.putU8(b, winnerId);
    }

    public static int decodeGameOver(ByteBuffer b) { return ByteIO.getU8(b); }

    public static void encodeStateSync(ByteBuffer b, StateSync m) {
        ByteIO.putU8(b, EV_STATE_SYNC);
        ByteIO.putU8(b, m.cylinderNo());
        b.put(m.commit(), 0, COMMIT_BYTES);
        putIds(b, m.aliveIds());
        for (int s = 0; s < RouletteRng.MAX_SEATS; s++) ByteIO.putU8(b, m.spinsLeft()[s]);
        ByteIO.putU8(b, m.chamber());
        ByteIO.putU8(b, m.shotsSinceSpin());
        ByteIO.putU8(b, m.actorId());
        ByteIO.putU16(b, m.timeoutTicksLeft());
        ByteIO.putU8(b, m.pulls().size());
        for (Pull p : m.pulls()) {
            ByteIO.putU8(b, p.actorId());
            ByteIO.putU8(b, p.spun() ? 1 : 0);
            ByteIO.putU8(b, p.chamber());
            ByteIO.putU8(b, p.bang() ? 1 : 0);
        }
    }

    public static StateSync decodeStateSync(ByteBuffer b) {
        int cyl = ByteIO.getU8(b);
        byte[] commit = bytes(b, COMMIT_BYTES);
        List<Integer> alive = getIds(b);
        int[] spins = new int[RouletteRng.MAX_SEATS];
        for (int s = 0; s < spins.length; s++) spins[s] = ByteIO.getU8(b);
        int chamber = ByteIO.getU8(b);
        int shots = ByteIO.getU8(b);
        int actor = ByteIO.getU8(b);
        int timeout = ByteIO.getU16(b);
        int n = ByteIO.getU8(b);
        List<Pull> pulls = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            pulls.add(new Pull(ByteIO.getU8(b), ByteIO.getU8(b) != 0, ByteIO.getU8(b), ByteIO.getU8(b) != 0));
        }
        return new StateSync(cyl, commit, alive, spins, chamber, shots, actor, timeout, pulls);
    }

    private static void putIds(ByteBuffer b, List<Integer> ids) {
        ByteIO.putU8(b, ids.size());
        for (int id : ids) ByteIO.putU8(b, id);
    }

    private static List<Integer> getIds(ByteBuffer b) {
        int n = ByteIO.getU8(b);
        List<Integer> ids = new ArrayList<>(n);
        for (int i = 0; i < n; i++) ids.add(ByteIO.getU8(b));
        return ids;
    }

    private static byte[] bytes(ByteBuffer b, int n) {
        byte[] out = new byte[n];
        b.get(out);
        return out;
    }
}
