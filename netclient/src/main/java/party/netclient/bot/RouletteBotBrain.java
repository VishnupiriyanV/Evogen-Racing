package party.netclient.bot;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import party.common.game.MinigameId;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.RouletteRules;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.netclient.ClientModel;

/**
 * Buckshot Roulette bot: sends a nonce for every load, and on its turn reasons about the current
 * shell from the public counts (and its own magnifier peeks), uses items, then shoots. One action
 * per prompt, after a human-ish pause; it decides when the pause ends so a late PEEK still counts.
 */
public final class RouletteBotBrain implements BotBrain {
    private static final long THINK_MIN_NS = 800_000_000L, THINK_MAX_NS = 1_800_000_000L;
    /** Follow-up actions in the same turn (after an item, or after a blank at itself) are quicker. */
    private static final long QUICK_MIN_NS = 350_000_000L, QUICK_MAX_NS = 700_000_000L;
    /** Nobody to entertain when every seat is a bot (headless runs, tests): think faster. */
    private static final int BOTS_ONLY_SPEEDUP = 3;
    private static final int STEP_HALF = 0x8000;

    private final ByteBuffer out = ByteBuffer.allocate(64);
    private final Map<Long, Boolean> peeks = new HashMap<>();
    private int myId;
    private RouletteCodec.TurnPrompt latest;
    private int latestStep = -1;
    private long actAtNs = -1;
    private boolean actedThisTurn;
    private boolean botsOnly;

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        myId = myPlayerId;
        botsOnly = true;
        for (int id : seatPlayerIds) {
            party.common.game.PlayerInfo p = model.players.get(id);
            botsOnly &= p != null && p.bot();
        }
    }

    @Override
    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type == MsgType.COMMIT) {
            RouletteCodec.Commit c = RouletteCodec.decodeCommit(body);
            byte[] nonce = new byte[RouletteRng.NONCE_BYTES];
            for (int i = 0; i < nonce.length; i++) nonce[i] = (byte) act.random().nextInt(256);
            send(act, MsgType.NONCE, b -> RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(c.loadNo(), nonce)));
        } else if (type == MsgType.TURN_PROMPT) {
            onPrompt(RouletteCodec.decodeTurnPrompt(body), act);
        } else if (type == MsgType.PRIVATE_EVENT) {
            int code = body.get() & 0xFF;
            if (code == RouletteCodec.EV_PEEK) {
                RouletteCodec.Peek p = RouletteCodec.decodePeek(body);
                peeks.put(key(p.loadNo(), p.shellIndex()), p.live());
            } else if (code == RouletteCodec.EV_STATE_SYNC) {
                RouletteCodec.StateSync s = RouletteCodec.decodeStateSync(body);
                for (RouletteCodec.Shell sh : s.peeks()) peeks.put(key(s.table().loadNo(), sh.shellIndex()), sh.live());
                onPrompt(new RouletteCodec.TurnPrompt(s.step(), s.actorId(), s.timeoutTicksLeft(), s.cuffsUsed(), s.table()), act);
            }
        }
    }

    private void onPrompt(RouletteCodec.TurnPrompt p, BotActions act) {
        // the channel is unordered: an older prompt arriving late must not override a newer one
        if (latestStep >= 0 && ((p.step() - latestStep) & RouletteCodec.STEP_MASK) >= STEP_HALF) return;
        latest = p;
        latestStep = p.step();
        if (p.actorId() != myId) {
            actedThisTurn = false;
            actAtNs = -1;
            return;
        }
        long think = actedThisTurn
                ? act.random().nextLong(QUICK_MIN_NS, QUICK_MAX_NS)
                : act.random().nextLong(THINK_MIN_NS, THINK_MAX_NS);
        actAtNs = act.nowNanos() + (botsOnly ? think / BOTS_ONLY_SPEEDUP : think);
    }

    @Override
    public void onTick(BotActions act) {
        if (actAtNs < 0 || act.nowNanos() < actAtNs || latest == null) return;
        actAtNs = -1;
        Boolean known = peeks.get(key(latest.table().loadNo(), latest.table().shellIndex()));
        RouletteCodec.TurnAction a = decide(latest, myId, known, act.random());
        if (a == null) return;
        actedThisTurn = true;
        send(act, MsgType.TURN_ACTION, b -> RouletteCodec.encodeTurnAction(b, a));
    }

    /**
     * One decision. known = what my magnifier said about the current shell, or null.
     * Package-visible and pure so it can be unit-tested.
     */
    static RouletteCodec.TurnAction decide(RouletteCodec.TurnPrompt p, int me, Boolean known, SplittableRandom rnd) {
        RouletteCodec.Table t = p.table();
        RouletteCodec.SeatState mine = null;
        List<RouletteCodec.SeatState> opponents = new ArrayList<>();
        for (RouletteCodec.SeatState s : t.seats()) {
            if (s.playerId() == me) mine = s;
            else if (s.health() > 0) opponents.add(s);
        }
        if (mine == null || opponents.isEmpty()) return null;
        if (known == null && t.liveLeft() == 0) known = false;
        if (known == null && t.blankLeft() == 0) known = true;
        int left = t.liveLeft() + t.blankLeft();
        // pLive as a fraction liveLeft / left, compared without floats
        boolean likelyLive = known != null ? known : 2 * t.liveLeft() >= left;
        // a true coin flip (40-60 % live): better to throw the shell away than to guess
        boolean coinFlip = known == null && 5 * t.liveLeft() >= 2 * left && 5 * t.liveLeft() <= 3 * left;

        if (has(mine, RouletteRules.ITEM_CIGARETTES) && mine.health() < RouletteRules.MAX_HEALTH) {
            return item(p, RouletteRules.ITEM_CIGARETTES, RouletteCodec.NO_PLAYER);
        }
        if (known == null && has(mine, RouletteRules.ITEM_MAGNIFIER)) {
            return item(p, RouletteRules.ITEM_MAGNIFIER, RouletteCodec.NO_PLAYER);
        }
        if (coinFlip && has(mine, RouletteRules.ITEM_BEER)) {
            return item(p, RouletteRules.ITEM_BEER, RouletteCodec.NO_PLAYER);
        }
        if (!likelyLive) return new RouletteCodec.TurnAction(p.step(), RouletteCodec.ACTION_SHOOT, 0, me);

        if (has(mine, RouletteRules.ITEM_CUFFS) && !p.cuffsUsed()) {
            RouletteCodec.SeatState leader = leader(opponents, true, rnd);
            if (leader != null) return item(p, RouletteRules.ITEM_CUFFS, leader.playerId());
        }
        if (Boolean.TRUE.equals(known) && has(mine, RouletteRules.ITEM_SAW) && !t.sawActive()) {
            return item(p, RouletteRules.ITEM_SAW, RouletteCodec.NO_PLAYER);
        }
        int damage = t.sawActive() ? RouletteRules.SAW_DAMAGE : 1;
        RouletteCodec.SeatState target = null;
        for (RouletteCodec.SeatState o : opponents) if (o.health() <= damage) target = o; // finish someone off
        if (target == null) target = leader(opponents, false, rnd);
        return new RouletteCodec.TurnAction(p.step(), RouletteCodec.ACTION_SHOOT, 0, target.playerId());
    }

    private static RouletteCodec.SeatState leader(List<RouletteCodec.SeatState> opponents, boolean uncuffedOnly, SplittableRandom rnd) {
        RouletteCodec.SeatState best = null;
        int ties = 0;
        for (RouletteCodec.SeatState o : opponents) {
            if (uncuffedOnly && o.cuffed()) continue;
            if (best == null || o.health() > best.health()) {
                best = o;
                ties = 1;
            } else if (o.health() == best.health() && rnd.nextInt(++ties) == 0) {
                best = o; // reservoir pick among equals
            }
        }
        return best;
    }

    private static boolean has(RouletteCodec.SeatState s, int item) {
        return s.items().contains(item);
    }

    private static RouletteCodec.TurnAction item(RouletteCodec.TurnPrompt p, int item, int target) {
        return new RouletteCodec.TurnAction(p.step(), RouletteCodec.ACTION_ITEM, item, target);
    }

    private static long key(int loadNo, int shellIndex) {
        return ((long) loadNo << 8) | shellIndex;
    }

    private interface Body { void write(ByteBuffer b); }

    private void send(BotActions act, int type, Body body) {
        out.clear();
        out.put((byte) MinigameId.ROULETTE.code);
        body.write(out);
        act.sendReliable(Connection.CH_TURN, type, out.array(), out.position());
    }
}
