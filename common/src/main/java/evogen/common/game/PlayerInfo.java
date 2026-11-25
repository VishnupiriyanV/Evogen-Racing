package evogen.common.game;

import java.nio.ByteBuffer;
import evogen.common.net.ByteIO;

/** team: 0..{@link #TEAMS}-1, sent in bits 2-3 of the flags byte (E-GAME-9, protocol 2). */
public record PlayerInfo(int id, String name, int avatarIdx, int colorIdx, boolean bot, boolean connected, int team) {
    public static final int MAX_NAME_BYTES = 16;
    public static final int FLAG_BOT = 1;
    public static final int FLAG_CONNECTED = 1 << 1;
    public static final int TEAM_SHIFT = 2;
    public static final int TEAM_MASK = 0b11;
    public static final int TEAMS = TEAM_MASK + 1;
    /** Avatar models / helmet patterns the client has; SET_AVATAR outside 0..AVATARS-1 is rejected. */
    public static final int AVATARS = 8;

    /** A driver in team 0 (keeps pre-team call sites and golden bytes unchanged). */
    public PlayerInfo(int id, String name, int avatarIdx, int colorIdx, boolean bot, boolean connected) {
        this(id, name, avatarIdx, colorIdx, bot, connected, 0);
    }

    /** The server deals seats round the teams: 0, 1, 2, 3, 0, 1, … */
    public static int defaultTeam(int seat) {
        return Math.floorMod(seat, TEAMS);
    }

    public PlayerInfo withConnected(boolean c) {
        return new PlayerInfo(id, name, avatarIdx, colorIdx, bot, c, team);
    }

    public void write(ByteBuffer b) {
        ByteIO.putU8(b, id);
        ByteIO.putString(b, name, MAX_NAME_BYTES);
        ByteIO.putU8(b, avatarIdx);
        ByteIO.putU8(b, colorIdx);
        ByteIO.putU8(b, (bot ? FLAG_BOT : 0) | (connected ? FLAG_CONNECTED : 0) | ((team & TEAM_MASK) << TEAM_SHIFT));
    }

    public static PlayerInfo read(ByteBuffer b) {
        int id = ByteIO.getU8(b);
        String name = ByteIO.getString(b);
        int avatarIdx = ByteIO.getU8(b);
        int colorIdx = ByteIO.getU8(b);
        int flags = ByteIO.getU8(b);
        return new PlayerInfo(id, name, avatarIdx, colorIdx,
                (flags & FLAG_BOT) != 0, (flags & FLAG_CONNECTED) != 0, (flags >>> TEAM_SHIFT) & TEAM_MASK);
    }
}
