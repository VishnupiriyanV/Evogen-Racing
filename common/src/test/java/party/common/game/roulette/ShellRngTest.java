package party.common.game.roulette;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShellRngTest {
    private static byte[] outcome(int i) {
        return RouletteRng.sha256(new byte[] {(byte) i, (byte) (i >> 8), (byte) (i >> 16)});
    }

    private static String key(boolean[] order) {
        StringBuilder sb = new StringBuilder();
        for (boolean b : order) sb.append(b ? 'L' : 'b');
        return sb.toString();
    }

    @Test void deterministic() {
        byte[] o = outcome(42);
        assertEquals(ShellRng.shellCount(o), ShellRng.shellCount(o.clone()));
        int total = ShellRng.shellCount(o);
        int live = ShellRng.liveCount(o, total);
        assertArrayEquals(ShellRng.order(o, live, total), ShellRng.order(o.clone(), live, total));
        assertArrayEquals(ShellRng.dealtItems(o, 2), ShellRng.dealtItems(o.clone(), 2));
    }

    @Test void countsAreInRangeAndPreserved() {
        Set<Integer> totals = new HashSet<>();
        for (int i = 0; i < 3000; i++) {
            byte[] o = outcome(i);
            int total = ShellRng.shellCount(o);
            assertTrue(total >= RouletteRules.MIN_SHELLS && total <= RouletteRules.MAX_SHELLS);
            totals.add(total);
            int live = ShellRng.liveCount(o, total);
            assertTrue(live >= 1 && live < total, "never all live or all blank");
            boolean[] order = ShellRng.order(o, live, total);
            assertEquals(total, order.length);
            int seen = 0;
            for (boolean b : order) if (b) seen++;
            assertEquals(live, seen, "the shuffle keeps the announced counts");
        }
        assertEquals(RouletteRules.MAX_SHELLS - RouletteRules.MIN_SHELLS + 1, totals.size(), "every load size happens");
    }

    @Test void everyOrderIsReachableAndRoughlyUniform() {
        // 2 live in 5 shells: C(5,2) = 10 arrangements
        Map<String, Integer> counts = new HashMap<>();
        int runs = 10_000;
        for (int i = 0; i < runs; i++) counts.merge(key(ShellRng.order(outcome(i), 2, 5)), 1, Integer::sum);
        assertEquals(10, counts.size());
        for (int c : counts.values()) assertTrue(c > runs / 10 * 0.8 && c < runs / 10 * 1.2, "count " + c);
        // and the first shell is live 2/5 of the time
        int firstLive = 0;
        for (int i = 0; i < runs; i++) if (ShellRng.order(outcome(i), 2, 5)[0]) firstLive++;
        assertTrue(Math.abs(firstLive - runs * 2 / 5) < runs / 20);
    }

    @Test void dealtItemsAreValid() {
        Set<Integer> kinds = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            for (int seat = 0; seat < 4; seat++) {
                int[] items = ShellRng.dealtItems(outcome(i), seat);
                assertTrue(items.length >= RouletteRules.MIN_DEALT && items.length <= RouletteRules.MAX_DEALT);
                for (int it : items) {
                    assertTrue(RouletteRules.isItem(it));
                    kinds.add(it);
                }
            }
        }
        assertEquals(RouletteRules.ITEM_KINDS, kinds.size());
    }

    @Test void seatsGetIndependentItems() {
        int same = 0;
        for (int i = 0; i < 200; i++) {
            if (java.util.Arrays.equals(ShellRng.dealtItems(outcome(i), 0), ShellRng.dealtItems(outcome(i), 1))) same++;
        }
        assertTrue(same < 60, "seat 0 and seat 1 should not always get the same hand: " + same);
    }
}
