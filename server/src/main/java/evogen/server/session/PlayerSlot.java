package evogen.server.session;

import evogen.common.game.PlayerInfo;

public final class PlayerSlot {
    public final int id;
    public boolean occupied;
    public String name = "";
    public int avatarIdx;
    public boolean bot;
    public long token;
    /** Session key halves, sent in WELCOME; keys this seat's UDP packet tags. */
    public long keyHi, keyLo;
    public int connId = -1;
    public boolean udpConnected;
    public boolean ready;
    public int score;
    public int lastDelta;
    public boolean inSession;
    public int team;
    /** The car colour (Palette.player index): the chosen helmet's colour unless another driver has it; -1 = by seat. */
    public int colorIdx = -1;

    public PlayerSlot(int id) {
        this.id = id;
        this.team = PlayerInfo.defaultTeam(id);
    }

    public void clear() {
        occupied = false;
        name = "";
        avatarIdx = 0;
        colorIdx = -1;
        bot = false;
        token = 0;
        keyHi = 0;
        keyLo = 0;
        connId = -1;
        udpConnected = false;
        ready = false;
        score = 0;
        lastDelta = 0;
        inSession = false;
        team = PlayerInfo.defaultTeam(id);
    }

    public boolean connected() {
        return udpConnected || connId >= 0;
    }

    public PlayerInfo info() {
        return new PlayerInfo(id, name, avatarIdx, colorIdx >= 0 ? colorIdx : id, bot, connected(), team);
    }
}
