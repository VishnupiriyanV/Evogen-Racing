package party.common.game.goldrush;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GoldRushRulesTest {
    @Test void sharesTruncateTowardZero() {
        assertEquals(5, GoldRushRules.share(5, 1));
        assertEquals(2, GoldRushRules.share(5, 2));
        assertEquals(1, GoldRushRules.share(3, 2));
        assertEquals(0, GoldRushRules.share(1, 2));
        assertEquals(-1, GoldRushRules.share(-2, 2));
        assertEquals(0, GoldRushRules.share(-2, 3));
        assertEquals(1, GoldRushRules.share(5, 4));
    }

    @Test void multisetSumsTo12AndShuffleKeepsIt() {
        // docs/games/20 §7 says 13, but its own value table 5,3,3,1,1,1,0,0,-2 adds up to 12
        assertEquals(12, Arrays.stream(GoldRushRules.TILE_VALUES).sum());
        int[] shuffled = GoldRushRules.shuffledValues(new SplittableRandom(3));
        int[] a = shuffled.clone(), b = GoldRushRules.TILE_VALUES.clone();
        Arrays.sort(a);
        Arrays.sort(b);
        assertArrayEquals(b, a);
    }

    @Test void codecRoundTrips() {
        ByteBuffer buf = ByteBuffer.allocate(512);
        GoldRushCodec.encodePrompt(buf, new GoldRushCodec.Prompt(3, 300, 0x1FF));
        GoldRushCodec.encodeAction(buf, new GoldRushCodec.Action(2, 8));
        GoldRushCodec.encodePicked(buf, new GoldRushCodec.Picked(1, 3));
        GoldRushCodec.encodeDigResult(buf, new GoldRushCodec.DigResult(1, 4, -2, -1, 2));
        GoldRushCodec.encodePhaseDug(buf, new GoldRushCodec.PhaseDug(1, List.of(new GoldRushCodec.Dig(0, 4), new GoldRushCodec.Dig(3, 4))));
        GoldRushCodec.encodeShowdown(buf, new GoldRushCodec.Showdown(new int[] {5, 3, 3, 1, 1, 1, 0, 0, -2},
                new int[] {1, 0, 9, 0, 255, 0, 0, 2, 0}, List.of(new GoldRushCodec.Total(0, -32768), new GoldRushCodec.Total(3, 32767))));
        GoldRushCodec.encodeStateSync(buf, new GoldRushCodec.StateSync(2, 1, 65535, 0x0F0, new int[9], -1, 0b1011,
                List.of(new GoldRushCodec.MyResult(4, -2, -1))));
        buf.flip();
        assertEquals(new GoldRushCodec.Prompt(3, 300, 0x1FF), GoldRushCodec.decodePrompt(buf));
        assertEquals(new GoldRushCodec.Action(2, 8), GoldRushCodec.decodeAction(buf));
        assertEquals(GoldRushCodec.EV_PICKED, buf.get());
        assertEquals(new GoldRushCodec.Picked(1, 3), GoldRushCodec.decodePicked(buf));
        assertEquals(GoldRushCodec.EV_DIG_RESULT, buf.get());
        assertEquals(new GoldRushCodec.DigResult(1, 4, -2, -1, 2), GoldRushCodec.decodeDigResult(buf));
        assertEquals(GoldRushCodec.EV_PHASE_DUG, buf.get());
        assertEquals(2, GoldRushCodec.decodePhaseDug(buf).digs().size());
        assertEquals(GoldRushCodec.EV_SHOWDOWN, buf.get());
        GoldRushCodec.Showdown s = GoldRushCodec.decodeShowdown(buf);
        assertEquals(-2, s.values()[8]);
        assertEquals(255, s.dugByMask()[4]);
        assertEquals(-32768, s.totals().get(0).total());
        assertEquals(GoldRushCodec.EV_STATE_SYNC, buf.get());
        GoldRushCodec.StateSync sync = GoldRushCodec.decodeStateSync(buf);
        assertEquals(-1, sync.myPick());
        assertEquals(65535, sync.ticksLeft());
        assertEquals(List.of(new GoldRushCodec.MyResult(4, -2, -1)), sync.myResults());
        assertFalse(buf.hasRemaining());
    }
}
