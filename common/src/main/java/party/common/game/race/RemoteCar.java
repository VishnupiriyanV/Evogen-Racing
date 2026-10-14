package party.common.game.race;

/**
 * Quantised view of another player's car, as sent in snapshots (docs/games/30 §4).
 * Mutable so the server's history ring and the client's buffers allocate nothing per tick.
 */
public final class RemoteCar {
    public static final int F_X = 1, F_Y = 1 << 1, F_HEADING = 1 << 2, F_SPEED = 1 << 3;
    public static final int F_LAP = 1 << 4, F_NEXT_CP = 1 << 5, F_FLAGS = 1 << 6;
    public static final int ALL = 0x7F;
    public static final int FLAG_FINISHED = 1;
    public static final int FLAG_DRS_OPEN = 1 << 1;

    public int qx, qy, qh, qs, lap, nextCp, flags;
    public boolean present;

    /** 1/8 px: an i16 then covers 4095 px, enough for the 1920x1080 F1 worlds. */
    public static final int POS_SHIFT = 13;
    public static final int POS_SCALE = 1 << (16 - POS_SHIFT);

    /** qx = x >> 13 (1/8 px), qh = heading >> 8 (1/256 turn), qs = speed >> 8 (1/256 px/tick). */
    public RemoteCar set(CarState s) {
        qx = s.x >> POS_SHIFT;
        qy = s.y >> POS_SHIFT;
        qh = (s.heading >> 8) & 0xFF;
        qs = s.speed >> 8;
        lap = s.lap;
        nextCp = s.nextCp;
        flags = (s.finished ? FLAG_FINISHED : 0) | (s.drsOpen ? FLAG_DRS_OPEN : 0);
        present = true;
        return this;
    }

    public RemoteCar copyFrom(RemoteCar o) {
        qx = o.qx; qy = o.qy; qh = o.qh; qs = o.qs;
        lap = o.lap; nextCp = o.nextCp; flags = o.flags; present = o.present;
        return this;
    }

    /** Bits of the fields that differ from base. */
    public int diff(RemoteCar base) {
        int m = 0;
        if (qx != base.qx) m |= F_X;
        if (qy != base.qy) m |= F_Y;
        if (qh != base.qh) m |= F_HEADING;
        if (qs != base.qs) m |= F_SPEED;
        if (lap != base.lap) m |= F_LAP;
        if (nextCp != base.nextCp) m |= F_NEXT_CP;
        if (flags != base.flags) m |= F_FLAGS;
        return m;
    }

    public boolean finished() { return (flags & FLAG_FINISHED) != 0; }
    public boolean drsOpen() { return (flags & FLAG_DRS_OPEN) != 0; }

    public boolean sameAs(RemoteCar o) {
        return diff(o) == 0;
    }
}
