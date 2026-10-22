package party.common.game.roulette;

public final class ShellRng {
    private ShellRng() {}

    private static final byte TAG_COUNT = 'N', TAG_LIVE = 'L', TAG_ORDER = 'O', TAG_ITEMS = 'I';
    private static final int BYTE_VALUES = 256;
    private static final int[] ITEM_DECK = {
            RouletteRules.ITEM_MAGNIFIER, RouletteRules.ITEM_MAGNIFIER, RouletteRules.ITEM_EJECTOR, RouletteRules.ITEM_EJECTOR,
            RouletteRules.ITEM_SAW, RouletteRules.ITEM_SAW, RouletteRules.ITEM_CUFFS, RouletteRules.ITEM_MEDKIT};

    public static int shellCount(byte[] outcome) {
        Stream s = new Stream(outcome, TAG_COUNT, 0);
        return RouletteRules.MIN_SHELLS + s.uniform(RouletteRules.MAX_SHELLS - RouletteRules.MIN_SHELLS + 1);
    }

    public static int liveCount(byte[] outcome, int total) {
        int lo = liveMin(total), hi = liveMax(total);
        return lo + new Stream(outcome, TAG_LIVE, 0).uniform(hi - lo + 1);
    }

    public static int liveMin(int total) { return Math.max(1, total / 2 - 1); }
    public static int liveMax(int total) { return Math.min(total - 1, (total + 1) / 2); }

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

    public static int[] dealtItems(byte[] outcome, int seat) {
        Stream s = new Stream(outcome, TAG_ITEMS, seat);
        int n = RouletteRules.MIN_DEALT + s.uniform(RouletteRules.MAX_DEALT - RouletteRules.MIN_DEALT + 1);
        int[] items = new int[n];
        for (int i = 0; i < n; i++) items[i] = ITEM_DECK[s.uniform(ITEM_DECK.length)];
        return items;
    }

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
