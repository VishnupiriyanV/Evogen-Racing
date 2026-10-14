package party.netclient.roulette;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.ShellRng;

/**
 * Checks every shotgun load after its REVEAL (docs/games/10 §6): the seed must open the
 * commitment, my nonce must be the one I sent, the announced counts and dealt items must follow
 * from the outcome, and every shell that was fired, ejected or peeked must match the derived order.
 *
 * The TURN channel is unordered, so the REVEAL can overtake the last shot of its load. Each load
 * is recorded separately and verified once both its reveal has arrived and the client has played
 * the event that ended it ({@link #markEnded}).
 */
public final class RouletteVerifier {
    public static final int FIRED = 0, EJECTED = 1, PEEKED = 2;
    private static final int KEEP_LOADS = 4;

    public record Result(int loadNo, boolean verified, String failure, List<String> steps, boolean[] order) {}

    private static final HexFormat HEX = HexFormat.of();

    private static final class LoadRecord {
        byte[] commit;
        byte[] myNonce;
        int live = -1, blank = -1;
        Map<Integer, List<Integer>> dealtBySeat;
        final List<int[]> shells = new ArrayList<>();
        boolean ended;
        byte[] seed;
        byte[][] nonces;
        int mySeat = -1;
        Result result;
    }

    private final Map<Integer, LoadRecord> loads = new TreeMap<>();
    private int latestLoad = -1;

    private LoadRecord rec(int loadNo) {
        LoadRecord r = loads.computeIfAbsent(loadNo, k -> new LoadRecord());
        if (loadNo > latestLoad) latestLoad = loadNo;
        while (loads.size() > KEEP_LOADS) loads.remove(loads.keySet().iterator().next());
        return r;
    }

    public void onCommit(int loadNo, byte[] commit) {
        rec(loadNo).commit = commit.clone();
    }

    public void setMyNonce(int loadNo, byte[] nonce) {
        rec(loadNo).myNonce = nonce.clone();
    }

    /** The LOAD event: announced counts and what each seat was dealt (by seat index). */
    public void onLoad(int loadNo, int live, int blank, Map<Integer, List<Integer>> dealtBySeat) {
        LoadRecord r = rec(loadNo);
        r.live = live;
        r.blank = blank;
        r.dealtBySeat = dealtBySeat;
    }

    /** A shell I saw: fired (SHOT), ejected (beer) or peeked (my magnifier, private). */
    public void onShell(int loadNo, int shellIndex, boolean live, int kind) {
        rec(loadNo).shells.add(new int[] {shellIndex, live ? 1 : 0, kind});
    }

    /** After a reconnect: I never sent a nonce for this load and did not see its LOAD event. */
    public void loadSync(int loadNo, byte[] commit, int live, int blank, List<RouletteCodec.Shell> revealed,
                         List<RouletteCodec.Shell> myPeeks) {
        loads.remove(loadNo);
        LoadRecord r = rec(loadNo);
        r.commit = commit.clone();
        if (live + blank > 0) {
            r.live = live;
            r.blank = blank;
        }
        for (RouletteCodec.Shell s : revealed) r.shells.add(new int[] {s.shellIndex(), s.live() ? 1 : 0, FIRED});
        for (RouletteCodec.Shell s : myPeeks) r.shells.add(new int[] {s.shellIndex(), s.live() ? 1 : 0, PEEKED});
    }

    /** The REVEAL arrived. Returns the verdict if the load has also ended, else null (it comes from markEnded). */
    public Result onReveal(int loadNo, byte[] seed, byte[][] nonceBySeat, int mySeat) {
        LoadRecord r = loads.get(loadNo);
        if (r == null || r.commit == null) {
            return new Result(loadNo, false, "reveal for load " + loadNo + " without its commitment",
                    List.of("0 commitment known: FAIL"), null);
        }
        r.seed = seed.clone();
        r.nonces = nonceBySeat;
        r.mySeat = mySeat;
        return r.ended ? verify(loadNo, r) : null;
    }

    /** The client played the event that spent the load (or ended the game). Returns the verdict if revealed. */
    public Result markEnded(int loadNo) {
        LoadRecord r = rec(loadNo);
        r.ended = true;
        return r.seed != null && r.result == null ? verify(loadNo, r) : null;
    }

    public byte[] commit() {
        LoadRecord r = loads.get(latestLoad);
        return r == null ? null : r.commit;
    }

    public byte[] myNonce() {
        LoadRecord r = loads.get(latestLoad);
        return r == null ? null : r.myNonce;
    }

    public int latestLoad() { return latestLoad; }

    private Result verify(int loadNo, LoadRecord r) {
        List<String> steps = new ArrayList<>();
        if (!RouletteRng.verifyCommit(r.commit, r.seed)) {
            steps.add("1 seed matches commitment: FAIL");
            return r.result = new Result(loadNo, false, "seed does not match commitment", steps, null);
        }
        steps.add("1 seed matches commitment: OK");

        if (r.myNonce != null && r.mySeat >= 0) {
            if (!Arrays.equals(r.myNonce, r.nonces[r.mySeat])) {
                steps.add("2 my nonce is included: FAIL");
                return r.result = new Result(loadNo, false, "my nonce was replaced", steps, null);
            }
            steps.add("2 my nonce is included: OK");
        } else {
            steps.add("2 my nonce: skipped (none sent)");
        }

        byte[] outcome = RouletteRng.outcome(r.seed, loadNo, r.nonces);
        int total = ShellRng.shellCount(outcome);
        int live = ShellRng.liveCount(outcome, total);
        boolean[] order = ShellRng.order(outcome, live, total);
        if (r.live >= 0) {
            if (r.live != live || r.live + r.blank != total) {
                steps.add("3 counts " + r.live + "/" + r.blank + ": FAIL");
                return r.result = new Result(loadNo, false, "announced counts do not match", steps, order);
            }
            steps.add("3 counts " + live + " live / " + (total - live) + " blank: OK");
        } else {
            steps.add("3 counts: skipped (not seen)");
        }

        if (r.dealtBySeat != null) {
            for (Map.Entry<Integer, List<Integer>> e : r.dealtBySeat.entrySet()) {
                int[] derived = ShellRng.dealtItems(outcome, e.getKey());
                List<Integer> got = e.getValue();
                boolean ok = got.size() <= derived.length;
                for (int i = 0; ok && i < got.size(); i++) ok = got.get(i) == derived[i];
                if (!ok) {
                    steps.add("4 items dealt to seat " + e.getKey() + ": FAIL");
                    return r.result = new Result(loadNo, false, "items dealt to seat " + e.getKey() + " do not match", steps, order);
                }
            }
            steps.add("4 items dealt: OK");
        } else {
            steps.add("4 items dealt: skipped (not seen)");
        }

        int fired = 0;
        for (int[] s : r.shells) {
            String what = s[2] == PEEKED ? "peek" : s[2] == EJECTED ? "ejected shell" : "shot #" + (++fired);
            if (s[0] >= order.length || order[s[0]] != (s[1] == 1)) {
                steps.add("5 " + what + " (shell " + (s[0] + 1) + "): FAIL");
                return r.result = new Result(loadNo, false, what + " does not match", steps, order);
            }
        }
        steps.add("5 all " + r.shells.size() + " shells seen match: OK");
        return r.result = new Result(loadNo, true, null, steps, order);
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
