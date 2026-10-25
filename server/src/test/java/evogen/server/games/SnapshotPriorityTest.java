package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotPriorityTest {
    private static final int CARS = 16, VIEWER = 0, WINDOW = SnapshotPriority.MAX_GAP_TICKS;
    private static final int FULL_QUANT_CAR = 11;

    @Test void hundredByteBudgetSendsNearestEveryTickAndEveryCarWithinTenTicks() {
        SnapshotPriority p = new SnapshotPriority(CARS, CARS);
        int[] weight = new int[CARS], dist = new int[CARS], cost = new int[CARS];
        for (int c = 1; c < CARS; c++) {
            dist[c] = 200 * c;                       // car 1 and 2 are the nearest
            weight[c] = SnapshotPriority.weight(dist[c], c % 2 == 1 ? dist[c] : 0, c <= 2);
            cost[c] = FULL_QUANT_CAR;
        }
        int budget = 100 - RaceCodec.SNAPSHOT_FIXED_BYTES;
        int ticks = 300;
        int[] lastSent = new int[CARS];
        int over = 0;
        for (int t = 0; t < ticks; t++) {
            int chosen = p.choose(VIEWER, weight, dist, cost, budget);
            assertEquals(0, chosen & 1, "the viewer is not a remote");
            assertTrue((chosen & (1 << 1)) != 0 && (chosen & (1 << 2)) != 0, "two nearest every tick (tick " + t + ")");
            int bytes = 0;
            for (int c = 1; c < CARS; c++) {
                if ((chosen & (1 << c)) != 0) {
                    bytes += cost[c];
                    assertTrue(t - lastSent[c] <= WINDOW, "car " + c + " waited " + (t - lastSent[c]) + " ticks");
                    lastSent[c] = t;
                }
            }
            if (t > 0 && bytes > budget) over++;
        }
        for (int c = 1; c < CARS; c++) assertTrue(ticks - 1 - lastSent[c] < WINDOW, "car " + c + " starved at the end");
        assertTrue(over < ticks / 5, "over budget on " + over + " ticks");
    }

    @Test void weightsFollowTheSpec() {
        assertEquals(1, SnapshotPriority.weight(1000, 1000, false));
        assertEquals(5, SnapshotPriority.weight(600, 1000, false));
        assertEquals(7, SnapshotPriority.weight(300, 300, false));
        assertEquals(11, SnapshotPriority.weight(100, 100, true));
    }

    // --- through RaceGame: decodable deltas with cars missing from baselines ---

    private final Map<Integer, RemoteCar[]> clientRows = new HashMap<>();

    @Test void raceGameRespectsBudgetAndEveryDeltaDecodesExactly() {
        FakeContext ctx = new FakeContext("--snapshot-budget=100");
        RaceGame game = new RaceGame(WeekendPart.RACE, 0);
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < CARS; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, 30, 0);
        int[] seq = new int[CARS];
        int[] lastSeen = new int[CARS];
        ByteBuffer out = ByteBuffer.allocate(2048), in = ByteBuffer.allocate(16);
        long bytes = 0;
        int samples = 0, ackLag = 3;
        for (int t = 1; t <= 30 * 20; t++) {
            for (int p = 0; p < CARS; p++) {
                in.clear();
                int b = Buttons.THROTTLE | (ctx.tick % (p + 3) == 0 ? Buttons.LEFT : 0);
                RaceCodec.writeInput(in, new int[] {seq[p]}, new int[] {b}, 1);
                seq[p] = (seq[p] + 1) & 0xFFFF;
                in.flip();
                game.onMessage(p, MsgType.INPUT_CMD, in);
            }
            game.tick(++ctx.tick);
            out.clear();
            game.writeSnapshotFor(VIEWER, ctx.tick, out);
            out.flip();
            ByteBuffer body = ByteBuffer.allocate(out.remaining() + 4);
            body.putInt(ctx.tick).put(out).flip();
            RaceSnapshot s = RaceCodec.read(body, clientRows::get);
            assertNotNull(s, "baseline missing at tick " + ctx.tick);
            clientRows.put(ctx.tick, s.remotes());
            if (t > 30) {
                bytes += 12 + 1 + 4 + out.limit();
                samples++;
            }
            for (int id = 1; id < CARS; id++) {
                RemoteCar r = s.remotes()[id];
                if (r == null) continue;
                RemoteCar truth = new RemoteCar().set(game.car(id));
                assertEquals(0, r.diff(truth), "car " + id + " decoded wrong at tick " + ctx.tick);
                lastSeen[id] = ctx.tick;
            }
            for (int id = 1; id < CARS; id++) assertTrue(ctx.tick - lastSeen[id] < WINDOW, "car " + id + " starved");
            if (ctx.tick > ackLag) game.onSnapshotAcked(VIEWER, ctx.tick - ackLag);
        }
        double avg = bytes / (double) samples;
        System.out.printf("16 cars, budget 100 B: %.1f B per snapshot on average%n", avg);
        assertTrue(avg <= 110, "average " + avg + " B");
        assertNull(clientRows.get(1)[VIEWER], "own car is never a remote");
        assertTrue(GameConstants.MAX_PLAYERS >= CARS);
    }
}
