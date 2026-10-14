package party.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import party.common.game.PlayerInfo;
import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntSnapshot;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

class HuntGameTest {
    private static final int COUNTDOWN = 90;
    private static final int NORTH = 16384, SOUTH = 49152;
    private FakeContext ctx;
    private HuntGame game;
    private int hunter;
    private int[] hiders;
    private final int[] seq = new int[4];

    private void start(int players, String... args) {
        ctx = new FakeContext(args);
        game = new HuntGame();
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, false, true));
        game.onStart(ctx, seats, COUNTDOWN);
        hunter = game.hunterId();
        hiders = new int[players - 1];
        for (int i = 0, k = 0; i < players; i++) if (i != hunter) hiders[k++] = i;
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) game.tick(++ctx.tick);
    }

    private void toRunning() {
        tick(COUNTDOWN + 1);
        assertEquals(HuntCodec.PHASE_RUNNING, game.phase());
    }

    private void place(int id, int x, int y, int heading) {
        game.player(id).set(x, y, heading);
    }

    private void send(int p, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {buttons}, 1);
        seq[p] = (seq[p] + 1) & 0xFFFF;
        b.flip();
        game.onMessage(p, MsgType.INPUT_CMD, b);
    }

    private HuntSnapshot snapshotFor(int viewer) {
        ByteBuffer out = ByteBuffer.allocate(256);
        out.putInt(ctx.tick);
        game.writeSnapshotFor(viewer, ctx.tick, out);
        out.flip();
        HuntSnapshot s = HuntCodec.read(out);
        assertFalse(out.hasRemaining(), "snapshot fully consumed");
        return s;
    }

    private int bytesFor(int viewer) {
        ByteBuffer out = ByteBuffer.allocate(256);
        game.writeSnapshotFor(viewer, ctx.tick, out);
        return out.position();
    }

    /** Hunter in the south room looking north at hider[0]; the long central wall may be between. */
    private void stage(int hiderY) {
        place(hunter, 420, 200, NORTH);
        place(hiders[0], 420, hiderY, 0);
        place(hiders[1], 80, 460, 0);
        place(hiders[2], 880, 460, 0);
    }

    @Test void hunterDoesNotReceiveAHiderBehindAWall() {
        start(4);
        toRunning();
        stage(300); // {360,250,240,24} is between
        HuntSnapshot s = snapshotFor(hunter);
        assertEquals(HuntCodec.ROLE_HUNTER, s.role);
        assertEquals(-1, s.indexOf(hiders[0]), "behind the wall: not on the wire at all");
        assertEquals(0, s.count);
        assertEquals(HuntCodec.FIXED_BYTES, bytesFor(hunter));
    }

    @Test void hunterReceivesAVisibleHider() {
        start(4);
        toRunning();
        stage(240); // same room, 40 px ahead
        HuntSnapshot s = snapshotFor(hunter);
        assertEquals(1, s.count);
        int i = s.indexOf(hiders[0]);
        assertTrue(i >= 0);
        assertEquals(420 * 8, s.qx[i]);
        assertEquals(240 * 8, s.qy[i]);
        assertEquals(0, s.flags[i] & HuntCodec.F_HUNTER);
        // turn around: out of the cone
        place(hunter, 420, 200, SOUTH);
        assertEquals(-1, snapshotFor(hunter).indexOf(hiders[0]));
    }

    @Test void scanRevealsEveryoneForThirtyTicks() {
        start(4);
        toRunning();
        stage(300);
        send(hunter, Buttons.ACTION);
        tick(1);
        HuntSnapshot s = snapshotFor(hunter);
        assertEquals(3, s.count, "the scan shows every hider");
        for (int h : hiders) {
            int i = s.indexOf(h);
            assertTrue(i >= 0);
            assertNotEquals(0, s.flags[i] & HuntCodec.F_SCANNED);
        }
        assertEquals(HuntGame.SCAN_COOLDOWN, s.scanCooldown);
        assertEquals(HuntGame.SCAN_TICKS, s.scanTicks);
        tick(HuntGame.SCAN_TICKS);
        place(hunter, 420, 200, NORTH); // the held ACTION button moved nobody, but be sure
        assertEquals(0, snapshotFor(hunter).count, "scan over");
        send(hunter, Buttons.ACTION);
        tick(1);
        assertEquals(0, snapshotFor(hunter).count, "still on cooldown");
        assertTrue(game.scanCooldown() > 0);
    }

    @Test void hidersAlwaysSeeTeammatesAndTheHunterOnlyWhenVisible() {
        start(4);
        toRunning();
        stage(300);
        HuntSnapshot s = snapshotFor(hiders[0]);
        assertEquals(HuntCodec.ROLE_HIDER, s.role);
        assertEquals(hunter, s.hunterId);
        assertTrue(s.indexOf(hiders[1]) >= 0 && s.indexOf(hiders[2]) >= 0, "teammates across the map");
        assertEquals(-1, s.indexOf(hunter), "wall between");
        assertEquals(2, s.count);
        place(hiders[0], 420, 240, 0);
        s = snapshotFor(hiders[0]);
        int i = s.indexOf(hunter);
        assertTrue(i >= 0, "40 px with a clear line");
        assertNotEquals(0, s.flags[i] & HuntCodec.F_HUNTER);
        assertEquals(-1, snapshotFor(hiders[1]).indexOf(hunter), "far away");
    }

    @Test void taggingMakesAGhostAndBroadcasts() {
        start(4);
        toRunning();
        stage(300);
        place(hiders[1], 440, 200, 0); // 20 px away
        tick(1);
        assertTrue(game.isTagged(hiders[1]));
        assertTrue(game.player(hiders[1]).ghost);
        FakeContext.Sent ev = ctx.last(MsgType.EVENT);
        assertEquals(FakeContext.BROADCAST, ev.to());
        ByteBuffer b = ev.payload();
        assertEquals(HuntCodec.EV_TAGGED, b.get() & 0xFF);
        assertArrayEquals(new int[] {hunter, hiders[1]}, HuntCodec.readTagged(b));
        HuntSnapshot s = snapshotFor(hiders[1]);
        assertTrue(s.own.ghost);
        assertFalse(s.isAlive(hiders[1]));
        assertEquals(2, s.hidersLeft());
        tick(5);
        assertEquals(1, ctx.ofType(MsgType.EVENT).size(), "tagged once only");
    }

    @Test void huntersWinWhenAllAreTagged() {
        start(4);
        toRunning();
        stage(300);
        place(hiders[0], 440, 200, 0);
        tick(1);
        place(hiders[1], 420, 220, 0);
        tick(3);
        place(hiders[2], 400, 200, 0);
        tick(1);
        assertEquals(HuntCodec.PHASE_DONE, game.phase());
        assertFalse(game.isComplete());
        tick(HuntGame.DONE_TICKS);
        assertTrue(game.isComplete());
        assertEquals(Map.of(hunter, 1, hiders[2], 2, hiders[1], 3, hiders[0], 4), game.placements());
    }

    @Test void survivorsShareFirstWhenTimeRunsOut() {
        start(4);
        toRunning();
        stage(300);
        place(hiders[0], 440, 200, 0);
        tick(1);
        place(hunter, 900, 250, SOUTH);
        tick(HuntGame.ROUND_TICKS);
        assertEquals(HuntCodec.PHASE_DONE, game.phase());
        tick(HuntGame.DONE_TICKS);
        assertTrue(game.isComplete());
        assertEquals(Map.of(hiders[1], 1, hiders[2], 1, hunter, 2, hiders[0], 3), game.placements());
        assertTrue(game.maxDurationTicks() > COUNTDOWN + HuntGame.ROUND_TICKS + HuntGame.DONE_TICKS);
    }

    @Test void noFilterSendsEveryoneToEveryone() {
        start(4, "--hunt-no-filter");
        toRunning();
        stage(300);
        assertEquals(3, snapshotFor(hunter).count);
        assertEquals(3, snapshotFor(hiders[0]).count);
        assertEquals(HuntCodec.FIXED_BYTES + 3 * HuntCodec.ENTITY_BYTES, bytesFor(hunter));
    }

    @Test void movesWithInputsAndIgnoresGarbage() {
        start(3);
        toRunning();
        int x0 = game.player(hunter).x;
        for (int i = 0; i < 10; i++) {
            send(hunter, Buttons.RIGHT);
            tick(1);
        }
        assertTrue(game.player(hunter).x > x0);
        assertEquals((seq[hunter] - 1) & 0xFFFF, snapshotFor(hunter).lastProcessed);
        game.onMessage(hunter, MsgType.TURN_ACTION, ByteBuffer.allocate(4));
        game.onMessage(9, MsgType.INPUT_CMD, ByteBuffer.allocate(4));
        game.onMessage(hunter, MsgType.INPUT_CMD, ByteBuffer.wrap(new byte[] {2, 0}));
        game.onMessage(hunter, MsgType.INPUT_CMD, ByteBuffer.wrap(new byte[] {9, 0, 0, 0}));
        assertEquals(4, game.invalidMessages);
    }

    @Test void frozenDuringCountdownAndDisconnectedSeatsStandStill() {
        start(3);
        int x0 = game.player(hunter).x;
        send(hunter, Buttons.RIGHT);
        tick(1);
        assertEquals(x0, game.player(hunter).x, "countdown");
        send(hunter, 0);
        toRunning();
        x0 = game.player(hunter).x;
        ctx.disconnected.add(hunter);
        send(hunter, Buttons.RIGHT);
        tick(1);
        assertEquals(x0, game.player(hunter).x, "a lost seat feeds no input");
        game.onConnectionChanged(hunter, true);
        ctx.disconnected.clear();
        HuntSnapshot s = snapshotFor(hunter);
        assertEquals(-1, s.baselineTick, "always full");
    }
}
