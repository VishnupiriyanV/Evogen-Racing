package evogen.common.game.race;

public final class RemoteCar {
    public static final int F_X = 1, F_Y = 1 << 1, F_HEADING = 1 << 2, F_SPEED = 1 << 3;
    public static final int F_LAP = 1 << 4, F_NEXT_CP = 1 << 5, F_FLAGS = 1 << 6;
    public static final int ALL = 0x7F;
    public static final int FLAG_FINISHED = 1;
    public static final int FLAG_DRS_OPEN = 1 << 1;
    /** The car is at least {@link #DAMAGED_SHOWN} % damaged: other drivers see it smoke. */
    public static final int FLAG_DAMAGED = 1 << 2;
    public static final int DAMAGED_SHOWN = 50;
    /** The tyre rule: stopped in its box (the crew shows), and its compound in bits 4-5. */
    public static final int FLAG_PIT_STOP = 1 << 3, COMPOUND_SHIFT = 4, COMPOUND_MASK = 3 << COMPOUND_SHIFT;

    public int qx, qy, qh, qs, lap, nextCp, flags;
    public boolean present;

    public static final int POS_SHIFT = 14;   // quarter pixels in a u16: up to 16383 px (real-scale circuits reach ~11500)
    public static final int POS_SCALE = 1 << (16 - POS_SHIFT);

    public RemoteCar set(CarState s) {
        qx = s.x >> POS_SHIFT;
        qy = s.y >> POS_SHIFT;
        qh = (s.heading >> 8) & 0xFF;
        qs = s.speed >> 8;
        lap = s.lap;
        nextCp = s.nextCp;
        flags = (s.finished ? FLAG_FINISHED : 0) | (s.drsOpen ? FLAG_DRS_OPEN : 0)
                | (s.damage >= DAMAGED_SHOWN ? FLAG_DAMAGED : 0) | (s.pitStop > 0 ? FLAG_PIT_STOP : 0)
                | (s.compound << COMPOUND_SHIFT & COMPOUND_MASK);
        present = true;
        return this;
    }

    public boolean inPitStop() { return (flags & FLAG_PIT_STOP) != 0; }

    public int compound() { return (flags & COMPOUND_MASK) >> COMPOUND_SHIFT; }

    public RemoteCar copyFrom(RemoteCar o) {
        qx = o.qx; qy = o.qy; qh = o.qh; qs = o.qs;
        lap = o.lap; nextCp = o.nextCp; flags = o.flags; present = o.present;
        return this;
    }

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
    public boolean damaged() { return (flags & FLAG_DAMAGED) != 0; }

    public boolean sameAs(RemoteCar o) {
        return diff(o) == 0;
    }
}
