package evogen.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import evogen.common.game.SessionCodec;

class ServerConfigTimeTest {
    @Test void nightByDefault() {
        assertEquals(SessionCodec.NIGHT, ServerConfig.defaults().timeFor(1));
    }

    @Test void fixedTimes() {
        assertEquals(SessionCodec.DAY, ServerConfig.parse(new String[] {"--time=day"}).timeFor(3));
        assertEquals(SessionCodec.DUSK, ServerConfig.parse(new String[] {"--time=DUSK"}).timeFor(3));
        assertEquals(SessionCodec.NIGHT, ServerConfig.parse(new String[] {"--time=night"}).timeFor(3));
    }

    @Test void randomIsRepeatableAndVaries() {
        ServerConfig a = ServerConfig.parse(new String[] {"--time=random", "--seed=5"});
        ServerConfig b = ServerConfig.parse(new String[] {"--time=random", "--seed=5"});
        Set<Integer> seen = new HashSet<>();
        for (int id = 0; id < 9; id++) {
            assertEquals(a.timeFor(id), b.timeFor(id), "same seed, same time of day");
            seen.add(a.timeFor(id));
        }
        assertTrue(seen.size() > 1, "a random calendar mixes times of day");
    }

    @Test void unknownValueIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--time=noon"}));
    }
}
