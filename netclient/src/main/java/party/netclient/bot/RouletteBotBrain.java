package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.netclient.ClientModel;

/** Sends a nonce for every cylinder and pulls (or sometimes spins) after a human-ish pause. */
public final class RouletteBotBrain implements BotBrain {
    private static final long THINK_MIN_NS = 600_000_000L, THINK_MAX_NS = 1_600_000_000L;
    private static final int RISKY_SHOTS = 3;
    private static final double SPIN_CHANCE = 0.7;

    private final ByteBuffer out = ByteBuffer.allocate(64);
    private int myId;
    private long actAtNs = -1;
    private int pendingAction;

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        myId = myPlayerId;
    }

    @Override
    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type == MsgType.COMMIT) {
            RouletteCodec.Commit c = RouletteCodec.decodeCommit(body);
            byte[] nonce = new byte[RouletteRng.NONCE_BYTES];
            for (int i = 0; i < nonce.length; i++) nonce[i] = (byte) act.random().nextInt(256);
            send(act, MsgType.NONCE, b -> RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(c.cylinderNo(), nonce)));
        } else if (type == MsgType.TURN_PROMPT) {
            RouletteCodec.TurnPrompt p = RouletteCodec.decodeTurnPrompt(body);
            if (p.actorId() != myId) {
                actAtNs = -1;
                return;
            }
            boolean spin = p.actorSpinsLeft() > 0 && p.shotsSinceSpin() >= RISKY_SHOTS && act.random().nextDouble() < SPIN_CHANCE;
            pendingAction = spin ? RouletteCodec.ACTION_SPIN_AND_PULL : RouletteCodec.ACTION_PULL;
            actAtNs = act.nowNanos() + act.random().nextLong(THINK_MIN_NS, THINK_MAX_NS);
        }
    }

    @Override
    public void onTick(BotActions act) {
        if (actAtNs < 0 || act.nowNanos() < actAtNs) return;
        actAtNs = -1;
        int action = pendingAction;
        send(act, MsgType.TURN_ACTION, b -> RouletteCodec.encodeTurnAction(b, action));
    }

    private interface Body { void write(ByteBuffer b); }

    private void send(BotActions act, int type, Body body) {
        out.clear();
        out.put((byte) MinigameId.ROULETTE.code);
        body.write(out);
        act.sendReliable(Connection.CH_TURN, type, out.array(), out.position());
    }
}
