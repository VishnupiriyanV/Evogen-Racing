package evogen.server.session;

import evogen.common.game.PlayerInfo;

public final class PlayerSlot {
    public final int id;
    public boolean occupied;
    public String name = "";
    public int avatarIdx;
    public boolean bot;
    public long token;
    public int connId = -1;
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

    public PlayerInfo info() {
        return new PlayerInfo(id, name, avatarIdx, id, bot, connected());
    }
}
