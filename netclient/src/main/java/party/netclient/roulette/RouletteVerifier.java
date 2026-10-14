package party.netclient.roulette;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;

/**
 * Checks the server's roulette after each bang (docs/games/10 §6): the revealed seed must match
 * the commitment, my nonce must be the one I sent, and every pull must replay exactly.
 */
public final class RouletteVerifier {
    public record Result(boolean verified, String failure, List<String> steps, int bullet) {}

    private static final HexFormat HEX = HexFormat.of();

    private int cylinderNo = -1;
    private byte[] commit;
    private byte[] myNonce;
    private final List<RouletteCodec.Pull> pulls = new ArrayList<>();

    public void onCommit(int cylinderNo, byte[] commit) {
        this.cylinderNo = cylinderNo;
        this.commit = commit.clone();
        myNonce = null;
        pulls.clear();
    }

    public void setMyNonce(int cylinderNo, byte[] nonce) {
        if (cylinderNo == this.cylinderNo) myNonce = nonce.clone();
    }

    public void onPull(int cylinderNo, RouletteCodec.Pull pull) {
        if (cylinderNo == this.cylinderNo) pulls.add(pull);
    }

    /** After a reconnect: we never sent a nonce for this cylinder, so check 2 is skipped. */
    public void loadSync(int cylinderNo, byte[] commit, List<RouletteCodec.Pull> pulls) {
        onCommit(cylinderNo, commit);
        this.pulls.addAll(pulls);
    }

    public byte[] commit() { return commit; }
    public byte[] myNonce() { return myNonce; }
    public int cylinderNo() { return cylinderNo; }

    /** mySeat: my index in the seat list, or -1 if I have no seat. */
    public Result onReveal(int cylinderNo, byte[] seed, byte[][] nonceBySeat, int mySeat) {
        List<String> steps = new ArrayList<>();
        if (cylinderNo != this.cylinderNo || commit == null) {
            return fail(steps, "reveal for cylinder " + cylinderNo + " but I hold the commit of " + this.cylinderNo, -1);
        }
        if (!RouletteRng.verifyCommit(commit, seed)) {
            steps.add("1 seed matches commitment: FAIL");
            return fail(steps, "seed does not match commitment", -1);
        }
        steps.add("1 seed matches commitment: OK");

        if (myNonce != null && mySeat >= 0) {
            if (!Arrays.equals(myNonce, nonceBySeat[mySeat])) {
                steps.add("2 my nonce is included: FAIL");
                return fail(steps, "my nonce was replaced", -1);
            }
            steps.add("2 my nonce is included: OK");
        } else {
            steps.add("2 my nonce is included: skipped (no nonce sent)");
        }

        byte[] outcome = RouletteRng.outcome(seed, cylinderNo, nonceBySeat);
        int bullet = RouletteRng.bulletChamber(outcome);
        steps.add("3 bullet chamber = " + bullet);

        int c = 0, k = 0;
        for (int i = 0; i < pulls.size(); i++) {
            RouletteCodec.Pull p = pulls.get(i);
            if (p.spun()) c = RouletteRng.spinChamber(outcome, k++);
            if (p.chamber() != c || p.bang() != (c == bullet)) {
                steps.add("4 pull #" + (i + 1) + " replays: FAIL");
                return fail(steps, "pull #" + (i + 1) + " does not match", bullet);
            }
            if (!p.bang()) c = (c + 1) % RouletteRng.CHAMBERS;
        }
        steps.add("4 all " + pulls.size() + " pulls replay: OK");
        return new Result(true, null, steps, bullet);
    }

    private static Result fail(List<String> steps, String why, int bullet) {
        return new Result(false, why, steps, bullet);
    }

    public static String hex(byte[] b) {
        return b == null ? "-" : HEX.formatHex(b);
    }

    /** "3fa9…c2e1" */
    public static String shortHex(byte[] b) {
        String h = hex(b);
        return h.length() <= 8 ? h : h.substring(0, 4) + "…" + h.substring(h.length() - 4);
    }
}
