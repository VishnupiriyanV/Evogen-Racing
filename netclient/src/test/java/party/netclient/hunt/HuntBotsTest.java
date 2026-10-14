package party.netclient.hunt;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import party.common.game.PlayerInfo;
import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntMap;
import party.common.game.hunt.HuntSnapshot;
import party.common.game.hunt.Visibility;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.bot.BotActions;
import party.netclient.bot.HuntBotBrain;
import party.server.ServerConfig;
import party.server.games.GameContext;
import party.server.games.HuntGame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Four bot brains against the real HuntGame, in-process with no network: every tick each bot's
 * input goes to the game and each bot gets its own filtered snapshot. Checks the game finishes,
 * the hunter catches someone in most rounds, and no snapshot ever leaks an invisible player.
 */
class HuntBotsTest {
    private static final int COUNTDOWN = 90;
    /** Packet header + gameId byte in front of what writeSnapshotFor and the serverTick produce. */
    private static final int WIRE_OVERHEAD = party.common.net.Header.SIZE + 1;

    private static final class Ctx implements GameContext {
        int tick;
        final ServerConfig config;
        final SplittableRandom random;
        int tags;

        Ctx(long seed, String... args) {
            config = ServerConfig.parse(args);
            random = new SplittableRandom(seed);
        }

        @Override public int tick() { return tick; }
        @Override public void sendTo(int playerId, int channel, int type, byte[] body, int len) {}
        @Override public void broadcast(int channel, int type, byte[] body, int len) {
            if (type == MsgType.EVENT) {
                tags++;
            }
        }
        @Override public boolean isConnected(int playerId) { return true; }
        @Override public boolean isBot(int playerId) { return true; }
        @Override public long rttMicros(int playerId) { return 0; }
        @Override public SecureRandom secureRandom() { return new SecureRandom(); }
        @Override public SplittableRandom random() { return random; }
        @Override public ServerConfig config() { return config; }
        @Override public void log(String message) {}
    }

    private record Result(Map<Integer, Integer> placements, int tags, int hunter, long bytes, long snapshots, long hunterBytes, long hunterSnapshots) {}

    private static Result play(final long seed, String... args) {
        Ctx ctx = new Ctx(seed, args);
        HuntGame game = new HuntGame();
        List<PlayerInfo> seats = new ArrayList<>();
        int[] ids = {0, 1, 2, 3};
        for (int i : ids) seats.add(new PlayerInfo(i, "B" + i, i, i, true, true));
        HuntBotBrain[] bots = new HuntBotBrain[4];
        BotActions[] acts = new BotActions[4];
        ClientModel model = new ClientModel();
        for (int i : ids) {
            bots[i] = new HuntBotBrain();
            bots[i].begin(model, i, ids, COUNTDOWN);
            final int me = i;
            SplittableRandom r = new SplittableRandom(seed * 31 + i);
            acts[i] = new BotActions() {
                @Override public void sendReliable(int channel, int type, byte[] body, int len) {}
                @Override public void sendInput(byte[] body, int len) {
                    ByteBuffer b = ByteBuffer.wrap(body, 0, len);
                    assertEquals(party.common.game.MinigameId.SHADOW_HUNT.code, b.get() & 0xFF, "game id");
                    game.onMessage(me, MsgType.INPUT_CMD, b);
                }
                @Override public SplittableRandom random() { return r; }
                @Override public long nowNanos() { return System.nanoTime(); }
            };
        }
        game.onStart(ctx, seats, COUNTDOWN);
        int hunter = -1;
        long bytes = 0, snaps = 0, hBytes = 0, hSnaps = 0;
        ByteBuffer out = ByteBuffer.allocate(256);
        for (int t = 0; t < game.maxDurationTicks() && !game.isComplete(); t++) {
            for (int i : ids) bots[i].onTick(acts[i]);
            game.tick(++ctx.tick);
            for (int i : ids) {
                out.clear();
                out.putInt(ctx.tick);
                game.writeSnapshotFor(i, ctx.tick, out);
                out.flip();
                bytes += WIRE_OVERHEAD + out.remaining();
                snaps++;
                HuntSnapshot s = HuntCodec.read(out.duplicate());
                if (s.role == HuntCodec.ROLE_HUNTER) {
                    hunter = i;
                    hBytes += WIRE_OVERHEAD + out.remaining();
                    hSnaps++;
                }
                out.rewind();
                bots[i].onMessage(MsgType.SNAPSHOT, out, acts[i]);
                if (!ctx.config.huntNoFilter()) checkNoLeak(s, i);
            }
        }
        assertTrue(game.isComplete(), "round ends on its own");
        return new Result(game.placements(), ctx.tags, hunter, bytes, snaps, hBytes, hSnaps);
    }

    /**
     * A hunter's entity outside its cone/LOS is only allowed during a scan (flagged SCANNED). Positions
     * are 1/8 px on the wire, so qx / 8 is exactly the pixel the server tested.
     */
    private static void checkNoLeak(HuntSnapshot s, int viewer) {
        for (int k = 0; k < s.count; k++) {
            int x = s.qx[k] / HuntCodec.POS_SCALE, y = s.qy[k] / HuntCodec.POS_SCALE;
            if (s.role == HuntCodec.ROLE_HUNTER) {
                boolean ok = (s.flags[k] & HuntCodec.F_SCANNED) != 0
                        || Visibility.hunterSees(s.own.px(), s.own.py(), s.own.heading, x, y, HuntMap.WALLS);
                assertTrue(ok, "hunter " + viewer + " got an invisible hider at tick " + s.serverTick);
            } else if ((s.flags[k] & HuntCodec.F_HUNTER) != 0) {
                boolean ok = Visibility.hiderSees(s.own.px(), s.own.py(), x, y, HuntMap.WALLS);
                assertTrue(ok, "hider " + viewer + " got an invisible hunter at tick " + s.serverTick);
            }
        }
    }

    @Test void fourBotsFinishRoundsAndTheHunterCatchesPeople() {
        int totalTags = 0, hunterWins = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Result r = play(seed);
            assertEquals(4, r.placements().size());
            totalTags += r.tags();
            if (r.placements().get(r.hunter()) == 1) hunterWins++;
        }
        System.out.println("hunt bots: " + totalTags + " tags in 6 rounds, hunter won " + hunterWins);
        assertTrue(totalTags >= 3, "hunters tag someone now and then: " + totalTags);
        assertTrue(hunterWins < 6, "hiders survive sometimes");
    }

    @Test void filteringSavesBandwidth() {
        long fb = 0, fn = 0, nb = 0, nn = 0, hb = 0, hn = 0;
        for (long seed = 1; seed <= 3; seed++) {
            Result f = play(seed), n = play(seed, "--hunt-no-filter");
            fb += f.bytes();
            fn += f.snapshots();
            hb += f.hunterBytes();
            hn += f.hunterSnapshots();
            nb += n.bytes();
            nn += n.snapshots();
        }
        double filtered = (double) fb / fn, all = (double) nb / nn;
        System.out.printf("hunt snapshot bytes: filtered %.1f B, no-filter %.1f B (%.0f%% less)%n", filtered, all, 100 * (1 - filtered / all));
        System.out.printf("hunt hunter's snapshots: filtered %.1f B vs %.1f B (%.0f%% less)%n", (double) hb / hn, all, 100 * (1 - (double) hb / hn / all));
        assertTrue(filtered < all * 0.9, "per-viewer filtering must save bandwidth");
    }

    @Test void predictionMatchesTheServerWithoutLatency() {
        // the bots predict through HuntPredictor; with zero latency every reconcile should be exact
        HuntPredictor p = new HuntPredictor();
        party.common.game.hunt.HuntState server = new party.common.game.hunt.HuntState().set(80, 460, 0);
        p.setRole(false);
        p.reconcile(server, 0xFFFF, true);
        SplittableRandom r = new SplittableRandom(3);
        for (int t = 0; t < 500; t++) {
            int b = r.nextInt(16);
            int seq = p.predict(b, true);
            party.common.game.hunt.HuntSim.step(server, b, false, false);
            p.reconcile(server, seq, true);
            assertEquals(0f, p.lastCorrectionPx, 1e-6f);
            assertEquals(server.x, p.predicted.x);
            assertEquals(server.y, p.predicted.y);
        }
        assertEquals(0, p.pendingCount());
    }
}
