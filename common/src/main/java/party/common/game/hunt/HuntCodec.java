package party.common.game.hunt;

import java.nio.ByteBuffer;

public final class HuntCodec {
    public static final int EV_TAGGED = 1;
    public static final int ROLE_HUNTER = 0, ROLE_HIDER = 1;
    public static final int PHASE_COUNTDOWN = 0, PHASE_RUNNING = 1, PHASE_DONE = 2;
    public static final int MAX_PLAYERS = 4;

    public static final int F_HUNTER = 1, F_GHOST = 1 << 1, F_SCANNED = 1 << 2;
    public static final int OWN_GHOST = 1;

    public static final int ENTITY_BYTES = 7;
    public static final int FIXED_BYTES = 4 + 1 + 2 + 2 + 1 + 1 + 2 + 1 + 1 + 4 + 4 + 2 + 1 + 1;

    public static final int POS_SHIFT = 13;
    public static final int POS_SCALE = 1 << (16 - POS_SHIFT);

    private HuntCodec() {}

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
            if (id >= MAX_PLAYERS || stored == MAX_PLAYERS) continue;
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

    public static int[] readTagged(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF};
    }
}
