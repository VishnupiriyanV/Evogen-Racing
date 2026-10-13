package party.server.session;

import party.common.game.PlayerInfo;

/** One of the four seats. Owned by the loop thread. */
public final class PlayerSlot {
    public final int id;
    public boolean occupied;
    public String name = "";
    public int avatarIdx;
    public boolean bot;
    public long token;
    /** TCP lobby socket, or -1 when closed. */
    public int connId = -1;
    /** UDP joined and not timed out. */
    public boolean udpConnected;
    public boolean ready;
    public int score;
    public int lastDelta;
    public boolean inSession;

    public PlayerSlot(int id) {
        this.id = id;
    }

    public void clear() {
        occupied = false;
        name = "";
        avatarIdx = 0;
        bot = false;
        token = 0;
        connId = -1;
        udpConnected = false;
        ready = false;
        score = 0;
        lastDelta = 0;
        inSession = false;
    }

    public boolean connected() {
        return udpConnected || connId >= 0;
    }

    /** colorIdx is the seat index (docs/05 §2). */
    public PlayerInfo info() {
        return new PlayerInfo(id, name, avatarIdx, id, bot, connected());
    }
}
