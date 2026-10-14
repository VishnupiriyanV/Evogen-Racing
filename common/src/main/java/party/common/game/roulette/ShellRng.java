package party.common.game.roulette;

/**
 * Everything about one shotgun load that comes from the commit-reveal outcome
 * (RouletteRng.outcome(seed, loadNo, noncesBySeat)): how many shells, how many are live, their
 * secret ORDER, and the items each seat is dealt. The server decides with it; every client
 * recomputes it after the REVEAL and checks what it saw. Integer-only and deterministic.
 *
 * Each quantity reads its own byte stream SHA-256(outcome || tag || counter), so adding a draw to
 * one quantity never shifts another. Values in [0, n) use rejection sampling (no modulo bias).
 */
public final class ShellRng {
    private ShellRng() {}

    private static final byte TAG_COUNT = 'N', TAG_LIVE = 'L', TAG_ORDER = 'O', TAG_ITEMS = 'I';
    private static final int BYTE_VALUES = 256;
    /**
     * The item deck each draw picks from. Heals are rarer and the saw commoner than a flat draw, so
     * games keep moving towards an end (cigarettes undo damage, the saw doubles it).
     */
    private static final int[] ITEM_DECK = {
            RouletteRules.ITEM_MAGNIFIER, RouletteRules.ITEM_MAGNIFIER, RouletteRules.ITEM_BEER, RouletteRules.ITEM_BEER,
            RouletteRules.ITEM_SAW, RouletteRules.ITEM_SAW, RouletteRules.ITEM_CUFFS, RouletteRules.ITEM_CIGARETTES};

    /** Total shells in this load, MIN_SHELLS..MAX_SHELLS. */
    public static int shellCount(byte[] outcome) {
        Stream s = new Stream(outcome, TAG_COUNT, 0);
        return RouletteRules.MIN_SHELLS + s.uniform(RouletteRules.MAX_SHELLS - RouletteRules.MIN_SHELLS + 1);
    }

    /** Live shells: never 0 and never all, and always close to half (e.g. 8 -> 3 or 4, 2 -> 1). */
    public static int liveCount(byte[] outcome, int total) {
        int lo = liveMin(total), hi = liveMax(total);
        return lo + new Stream(outcome, TAG_LIVE, 0).uniform(hi - lo + 1);
    }

    public static int liveMin(int total) { return Math.max(1, total / 2 - 1); }
    public static int liveMax(int total) { return Math.min(total - 1, (total + 1) / 2); }

    /**
     * The secret order: order[i] is true if the i-th shell to be fired (or ejected) is live.
     * A Fisher-Yates shuffle of [live x true, blank x false]; every arrangement is reachable and
     * equally likely because each swap index is drawn unbiased from [0, i].
     */
    public static boolean[] order(byte[] outcome, int live, int total) {
        boolean[] shells = new boolean[total];
        for (int i = 0; i < live; i++) shells[i] = true;
        Stream s = new Stream(outcome, TAG_ORDER, 0);
        for (int i = total - 1; i > 0; i--) {
            int j = s.uniform(i + 1);
            boolean t = shells[i];
            shells[i] = shells[j];
            shells[j] = t;
        }
        return shells;
    }

    /** The items seat is offered at this load (1..2 of them). The server gives a prefix if hands are full. */
    public static int[] dealtItems(byte[] outcome, int seat) {
        Stream s = new Stream(outcome, TAG_ITEMS, seat);
        int n = RouletteRules.MIN_DEALT + s.uniform(RouletteRules.MAX_DEALT - RouletteRules.MIN_DEALT + 1);
        int[] items = new int[n];
        for (int i = 0; i < n; i++) items[i] = ITEM_DECK[s.uniform(ITEM_DECK.length)];
        return items;
    }

    /** An endless deterministic byte stream: SHA-256(outcome, tag, sub, counter) blocks. */
    private static final class Stream {
        private final byte[] outcome;
        private final byte tag, sub;
        private int counter;
        private byte[] block;
        private int pos;

        Stream(byte[] outcome, byte tag, int sub) {
            this.outcome = outcome;
            this.tag = tag;
            this.sub = (byte) sub;
        }

        int next() {
            if (block == null || pos == block.length) {
                block = RouletteRng.sha256(outcome, new byte[] {tag, sub, (byte) (counter >>> 8), (byte) counter});
                counter++;
                pos = 0;
            }
            return block[pos++] & 0xFF;
        }

        /** Unbiased value in [0, n), 1 <= n <= 256. */
        int uniform(int n) {
            if (n <= 0 || n > BYTE_VALUES) throw new IllegalArgumentException("n=" + n);
            int limit = BYTE_VALUES - (BYTE_VALUES % n);
            while (true) {
                int v = next();
                if (v < limit) return v % n;
            }
        }
    }
}
