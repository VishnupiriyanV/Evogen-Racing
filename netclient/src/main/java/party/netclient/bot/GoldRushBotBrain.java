package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.goldrush.GoldRushCodec;
import party.common.game.goldrush.GoldRushRules;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.netclient.ClientModel;

/** Picks a random open tile after a short "thinking" pause. */
public final class GoldRushBotBrain implements BotBrain {
    private static final long THINK_MIN_NS = 800_000_000L, THINK_MAX_NS = 2_500_000_000L;

    private final ByteBuffer out = ByteBuffer.allocate(16);
    private long actAtNs = -1;
    private int phase, available;

    @Override public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {}

    @Override
    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type != MsgType.TURN_PROMPT) return;
        GoldRushCodec.Prompt p = GoldRushCodec.decodePrompt(body);
        phase = p.phase();
        available = p.availableMask();
        actAtNs = act.nowNanos() + act.random().nextLong(THINK_MIN_NS, THINK_MAX_NS);
    }

    @Override
    public void onTick(BotActions act) {
        if (actAtNs < 0 || act.nowNanos() < actAtNs) return;
        actAtNs = -1;
        int open = Integer.bitCount(available);
        if (open == 0) return;
        int k = act.random().nextInt(open);
        int tile = -1;
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            if ((available & (1 << t)) != 0 && k-- == 0) {
                tile = t;
                break;
            }
        }
        out.clear();
        out.put((byte) MinigameId.GOLD_RUSH.code);
        GoldRushCodec.encodeAction(out, new GoldRushCodec.Action(phase, tile));
        act.sendReliable(Connection.CH_TURN, MsgType.TURN_ACTION, out.array(), out.position());
    }
}
