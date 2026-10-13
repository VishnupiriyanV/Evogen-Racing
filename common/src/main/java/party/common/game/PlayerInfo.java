package party.common.game;

import java.nio.ByteBuffer;
import party.common.net.ByteIO;

/** Public info about one player: id u8, name str8, avatarIdx u8, colorIdx u8, flags u8. */
public record PlayerInfo(int id, String name, int avatarIdx, int colorIdx, boolean bot, boolean connected) {
    public static final int MAX_NAME_BYTES = 16;
    public static final int FLAG_BOT = 1;
    public static final int FLAG_CONNECTED = 1 << 1;

    public void write(ByteBuffer b) {
        ByteIO.putU8(b, id);
        ByteIO.putString(b, name, MAX_NAME_BYTES);
        ByteIO.putU8(b, avatarIdx);
        ByteIO.putU8(b, colorIdx);
        ByteIO.putU8(b, (bot ? FLAG_BOT : 0) | (connected ? FLAG_CONNECTED : 0));
    }

    public static PlayerInfo read(ByteBuffer b) {
        int id = ByteIO.getU8(b);
        String name = ByteIO.getString(b);
        int avatarIdx = ByteIO.getU8(b);
        int colorIdx = ByteIO.getU8(b);
        int flags = ByteIO.getU8(b);
        return new PlayerInfo(id, name, avatarIdx, colorIdx,
                (flags & FLAG_BOT) != 0, (flags & FLAG_CONNECTED) != 0);
    }
}
