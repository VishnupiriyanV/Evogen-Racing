package evogen.server.games;

import java.nio.ByteBuffer;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.CarState;
import evogen.common.game.race.KartItems;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.Track;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;

/**
 * Kart mode on the server (E-GAME-7): runs {@link KartItems} (box positions per track, 3 s respawn,
 * item odds by race position from a SplittableRandom seeded from --seed) and turns what happens into
 * events. The item a driver gets is hidden information: ITEM_GOT goes to that driver alone, and
 * nobody else learns it until the public ITEM_USED.
 */
final class ItemBoxes implements KartItems.Listener {
    private final GameContext ctx;
    private final WeekendPart part;
    private final KartItems items;
    private final ByteBuffer scratch = ByteBuffer.allocate(16);
    long got, used, oilHits;

    ItemBoxes(GameContext ctx, WeekendPart part, Track track, int trackId) {
        this.ctx = ctx;
        this.part = part;
        this.items = new KartItems(track, KartItems.seedFor(ctx.config().seed(), part.code, trackId));
    }

    KartItems items() { return items; }

    void tick(int tick, CarState[] racing) {
        items.tick(tick, racing, this);
    }

    private ByteBuffer begin() {
        scratch.clear();
        scratch.put((byte) part.code);
        return scratch;
    }

    @Override public void got(int id, int item) {
        got++;
        RaceCodec.writeItemGot(begin(), id, item);
        ctx.sendTo(id, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    @Override public void used(int id, int item, int x, int y) {
        used++;
        RaceCodec.writeItemUsed(begin(), id, item, x, y);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    @Override public void oilHit(int id, int x, int y) {
        oilHits++;
        RaceCodec.writeOilHit(begin(), id, x, y);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    @Override public void boxTaken(int box, int respawnTicks) {
        RaceCodec.writeBoxTaken(begin(), box, respawnTicks);
        ctx.broadcast(Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }
}
