package party.common.game.hunt;

import java.nio.ByteBuffer;

/**
 * Shadow Hunt wire formats (docs/games/50 §4). INPUT_CMD is the shared realtime format
 * (RaceCodec.writeInput/readInput with the Buttons bits). Snapshots are always full: entities
 * appear and disappear as they enter and leave sight, so there is nothing stable to delta against.
 *
 * <pre>
 * SNAPSHOT body (after gameId u8, serverTick u32):
 *   baselineTick i32 (always -1), phase u8, ticksLeft u16, lastProcessedInput u16, role u8,
 *   hunterId u8, scanCooldown u16, scanTicks u8, aliveMask u8,
 *   own: x i32, y i32 (Q16.16 px), heading u16, ownFlags u8 (bit0 ghost),
 *   count u8, {id u8, qx i16, qy i16 (1/8 px), qh u8 (1/256 turn), flags u8}[count]
 * EVENT 1 TAGGED: hunterId u8, hiderId u8
 * </pre>
 */
public final class HuntCodec {
    public static final int EV_TAGGED = 1;
    public static final int ROLE_HUNTER = 0, ROLE_HIDER = 1;
    public static final int PHASE_COUNTDOWN = 0, PHASE_RUNNING = 1, PHASE_DONE = 2;
    public static final int MAX_PLAYERS = 4;

    /** Entity flags. */
    public static final int F_HUNTER = 1, F_GHOST = 1 << 1, F_SCANNED = 1 << 2;
    public static final int OWN_GHOST = 1;

    /** Bytes per entity on the wire, and of the fixed part of the body (from baselineTick on). */
    public static final int ENTITY_BYTES = 7;
    public static final int FIXED_BYTES = 4 + 1 + 2 + 2 + 1 + 1 + 2 + 1 + 1 + 4 + 4 + 2 + 1 + 1;

    /** 1/8 px: an i16 covers 4095 px, plenty for the 960 x 500 map. */
    public static final int POS_SHIFT = 13;
    public static final int POS_SCALE = 1 << (16 - POS_SHIFT);

    private HuntCodec() {}

    /** Everything up to (and including) the entity count. Call writeEntity count times after it. */
    public static void writeHeader(ByteBuffer b, int phase, int ticksLeft, int lastProcessed, int role, int hunterId,
                                   int scanCooldown, int scanTicks, int aliveMask, HuntState own, int count) {
        b.putInt(-1);
        b.put((byte) phase);
        b.putShort((short) ticksLeft);
        b.putShort((short) lastProcessed);
        b.put((byte) role);
        b.put((byte) hunterId);
        b.putShort((short) scanCooldown);
        b.put((byte) scanTicks);
        b.put((byte) aliveMask);
        b.putInt(own.x);
        b.putInt(own.y);
        b.putShort((short) own.heading);
        b.put((byte) (own.ghost ? OWN_GHOST : 0));
        b.put((byte) count);
    }

    public static void writeEntity(ByteBuffer b, int id, HuntState s, int flags) {
        b.put((byte) id);
        b.putShort((short) (s.x >> POS_SHIFT));
        b.putShort((short) (s.y >> POS_SHIFT));
        b.put((byte) (s.heading >> 8));
        b.put((byte) flags);
    }

    /** Reads a body from serverTick on (the gameId byte is already consumed). */
    public static HuntSnapshot read(ByteBuffer b) {
        HuntSnapshot s = new HuntSnapshot();
        s.serverTick = b.getInt();
        s.baselineTick = b.getInt();
        s.phase = b.get() & 0xFF;
        s.ticksLeft = b.getShort() & 0xFFFF;
        s.lastProcessed = b.getShort() & 0xFFFF;
        s.role = b.get() & 0xFF;
        s.hunterId = b.get() & 0xFF;
        s.scanCooldown = b.getShort() & 0xFFFF;
        s.scanTicks = b.get() & 0xFF;
        s.aliveMask = b.get() & 0xFF;
        s.own.x = b.getInt();
        s.own.y = b.getInt();
        s.own.heading = b.getShort() & 0xFFFF;
        s.own.ghost = ((b.get() & 0xFF) & OWN_GHOST) != 0;
        int count = b.get() & 0xFF;
        int stored = 0;
        for (int i = 0; i < count; i++) {
            int id = b.get() & 0xFF;
            int qx = b.getShort(), qy = b.getShort();
            int qh = b.get() & 0xFF, flags = b.get() & 0xFF;
            if (id >= MAX_PLAYERS || stored == MAX_PLAYERS) continue; // malformed: skip, never index out of range
            s.ids[stored] = id;
            s.qx[stored] = qx;
            s.qy[stored] = qy;
            s.qh[stored] = qh;
            s.flags[stored] = flags;
            stored++;
        }
        s.count = stored;
        return s;
    }

    public static void writeTagged(ByteBuffer b, int hunterId, int hiderId) {
        b.put((byte) EV_TAGGED);
        b.put((byte) hunterId);
        b.put((byte) hiderId);
    }

    /** After the event code: {hunterId, hiderId}. */
    public static int[] readTagged(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF};
    }
}
