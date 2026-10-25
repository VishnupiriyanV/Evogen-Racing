package evogen.common.game.race;

import evogen.common.game.GameConstants;
import java.nio.ByteBuffer;

public final class RaceCodec {
    public static final int FORMAT_NAIVE = 0, FORMAT_QUANT = 1;
    public static final int MAX_PLAYERS = GameConstants.MAX_PLAYERS;
    /** INPUT_CMD redundancy (E-NET-3): each packet carries the newest 1..MAX_INPUTS inputs; the wire count is u8. */
    public static final int MAX_INPUTS = 8;
    public static final int DEFAULT_INPUT_REDUNDANCY = 3;
    private static final long TWO_PI_Q16 = 411775L;

    public interface Baselines { RemoteCar[] remotesAt(int tick); }

    private RaceCodec() {}

    public static void writeSnapshot(ByteBuffer b, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                                     int format, CarState own, int ownId, RemoteCar[] remotes, RemoteCar[] base) {
        writeSnapshot(b, baselineTick, phase, ticksLeft, lastProcessed, format, own, ownId, remotes, base, false);
    }

    public static final int OWN_FINISHED = 1, OWN_DRS_ELIGIBLE = 1 << 1, OWN_DRS_OPEN = 1 << 2;
    /** E-NET-5: an {@code inputBuffer u8} (this driver's inputs waiting on the server) follows the own flags byte. */
    public static final int OWN_INPUT_BUFFER = 1 << 3;
    /** No input-buffer report (spectator views, old writers). */
    public static final int NO_INPUT_BUFFER = -1;

    public static void writeSnapshot(ByteBuffer b, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                                     int format, CarState own, int ownId, RemoteCar[] remotes, RemoteCar[] base,
                                     boolean drsEligible) {
        writeSnapshot(b, baselineTick, phase, ticksLeft, lastProcessed, format, own, ownId, remotes, base, drsEligible, ALL_CARS);
    }

    /** Every car. */
    public static final int ALL_CARS = -1;
    /** Bytes before the remote cars in a SNAPSHOT datagram: header 12 + part, serverTick, baselineTick 9 + 6 + own 17 + inputBuffer 1 + count 1. */
    public static final int SNAPSHOT_FIXED_BYTES = 46;   // + inputBuffer u8 (E-NET-5), always sent to drivers

    /**
     * Interest management (E-NET-2): only cars whose bit is set in sendMask are written; the others are left out
     * of this snapshot (the remote count says how many follow) and the client keeps their previous value.
     * In a delta snapshot a car whose base entry is null or not present is written in full (mask = all fields).
     */
    public static void writeSnapshot(ByteBuffer b, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                                     int format, CarState own, int ownId, RemoteCar[] remotes, RemoteCar[] base,
                                     boolean drsEligible, int sendMask) {
        writeSnapshot(b, baselineTick, phase, ticksLeft, lastProcessed, format, own, ownId, remotes, base, drsEligible,
                sendMask, NO_INPUT_BUFFER);
    }

    /** As above, reporting {@code inputBuffer} (0..255, or NO_INPUT_BUFFER) for the client's time dilation. */
    public static void writeSnapshot(ByteBuffer b, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                                     int format, CarState own, int ownId, RemoteCar[] remotes, RemoteCar[] base,
                                     boolean drsEligible, int sendMask, int inputBuffer) {
        boolean delta = base != null;
        b.putInt(delta ? baselineTick : -1);
        b.put((byte) phase);
        b.putShort((short) ticksLeft);
        b.putShort((short) lastProcessed);
        b.put((byte) format);
        writeOwn(b, own, drsEligible, inputBuffer);
        int count = 0;
        for (int id = 0; id < remotes.length; id++) if (sends(id, ownId, remotes, sendMask)) count++;
        b.put((byte) count);
        for (int id = 0; id < remotes.length; id++) {
            RemoteCar r = remotes[id];
            if (!sends(id, ownId, remotes, sendMask)) continue;
            b.put((byte) id);
            int mask = RemoteCar.ALL;
            if (delta) {
                RemoteCar bc = base[id];
                mask = bc != null && bc.present ? r.diff(bc) : RemoteCar.ALL;
                b.put((byte) mask);
            }
            writeRemote(b, r, mask, format);
        }
        writeOwnExtension(b, own);
    }

    /**
     * Own-car extension, after the remote cars: sim state the predictor needs that the 17-byte own
     * block has no room for. Written only when some field is non-zero, so a snapshot of a car that is
     * not sliding is byte-for-byte the old layout; a reader that finds no bytes left leaves them 0.
     * Layout: {@code len u8} then, in order, as many fields as fit in {@code len}:
     * {@code lat i32} (sideways velocity, E-GAME-3), {@code tyreWear u16, pitTicks u8} (E-GAME-4),
     * {@code item u8, boostTicks u8, shieldTicks u8} (E-GAME-7; the item is private to this viewer).
     */
    public static final int OWN_EXT_LEN = 10;

    private static void writeOwnExtension(ByteBuffer b, CarState s) {
        if (s.lat == 0 && s.tyreWear == 0 && s.pitTicks == 0 && s.item == 0 && s.boostTicks == 0 && s.shieldTicks == 0) return;
        b.put((byte) OWN_EXT_LEN);
        b.putInt(s.lat);
        b.putShort((short) s.tyreWear);
        b.put((byte) s.pitTicks);
        b.put((byte) s.item);
        b.put((byte) s.boostTicks);
        b.put((byte) s.shieldTicks);
    }

    private static void readOwnExtension(ByteBuffer b, CarState s) {
        if (!b.hasRemaining()) return;
        int len = b.get() & 0xFF;
        int start = b.position(), end = Math.min(b.limit(), start + len);
        if (end - start >= 4) s.lat = b.getInt();
        if (end - start >= 6) s.tyreWear = b.getShort() & 0xFFFF;
        if (end - start >= 7) s.pitTicks = b.get() & 0xFF;
        if (end - start >= 10) {
            s.item = b.get() & 0xFF;
            s.boostTicks = b.get() & 0xFF;
            s.shieldTicks = b.get() & 0xFF;
        }
        b.position(end);
    }

    private static boolean sends(int id, int ownId, RemoteCar[] remotes, int sendMask) {
        return id != ownId && remotes[id] != null && remotes[id].present && (sendMask & (1 << id)) != 0;
    }

    /** Encoded size of one remote car entry (id, mask when delta, the masked fields). */
    public static int remoteBytes(int mask, int format, boolean delta) {
        int n = 1 + (delta ? 1 : 0);
        int posBytes = format == FORMAT_NAIVE ? 4 : 2;
        if ((mask & RemoteCar.F_X) != 0) n += posBytes;
        if ((mask & RemoteCar.F_Y) != 0) n += posBytes;
        if ((mask & RemoteCar.F_HEADING) != 0) n += format == FORMAT_NAIVE ? 4 : 1;
        if ((mask & RemoteCar.F_SPEED) != 0) n += posBytes;
        if ((mask & RemoteCar.F_LAP) != 0) n++;
        if ((mask & RemoteCar.F_NEXT_CP) != 0) n++;
        if ((mask & RemoteCar.F_FLAGS) != 0) n++;
        return n;
    }

    private static void writeOwn(ByteBuffer b, CarState s, boolean drsEligible, int inputBuffer) {
        b.putInt(s.x);
        b.putInt(s.y);
        b.putShort((short) s.heading);
        b.putInt(s.speed);
        b.put((byte) s.lap);
        b.put((byte) s.nextCp);
        boolean report = inputBuffer != NO_INPUT_BUFFER;
        b.put((byte) ((s.finished ? OWN_FINISHED : 0) | (drsEligible ? OWN_DRS_ELIGIBLE : 0) | (s.drsOpen ? OWN_DRS_OPEN : 0)
                | (report ? OWN_INPUT_BUFFER : 0)));
        if (report) b.put((byte) Math.min(255, Math.max(0, inputBuffer)));
    }

    private static void writeRemote(ByteBuffer b, RemoteCar r, int mask, int format) {
        if (format == FORMAT_NAIVE) {
            if ((mask & RemoteCar.F_X) != 0) b.putInt(f32FromFixed(r.qx, 3));
            if ((mask & RemoteCar.F_Y) != 0) b.putInt(f32FromFixed(r.qy, 3));
            if ((mask & RemoteCar.F_HEADING) != 0) b.putInt(f32FromFixed((int) ((r.qh << 8) * TWO_PI_Q16 >> 16), 16));
            if ((mask & RemoteCar.F_SPEED) != 0) b.putInt(f32FromFixed(r.qs, 8));
        } else {
            if ((mask & RemoteCar.F_X) != 0) b.putShort((short) r.qx);
            if ((mask & RemoteCar.F_Y) != 0) b.putShort((short) r.qy);
            if ((mask & RemoteCar.F_HEADING) != 0) b.put((byte) r.qh);
            if ((mask & RemoteCar.F_SPEED) != 0) b.putShort((short) r.qs);
        }
        if ((mask & RemoteCar.F_LAP) != 0) b.put((byte) r.lap);
        if ((mask & RemoteCar.F_NEXT_CP) != 0) b.put((byte) r.nextCp);
        if ((mask & RemoteCar.F_FLAGS) != 0) b.put((byte) r.flags);
    }

    public static RaceSnapshot read(ByteBuffer b, Baselines baselines) {
        int serverTick = b.getInt();
        int baselineTick = b.getInt();
        int phase = b.get() & 0xFF;
        int ticksLeft = b.getShort() & 0xFFFF;
        int lastProcessed = b.getShort() & 0xFFFF;
        int format = b.get() & 0xFF;
        CarState own = new CarState();
        own.x = b.getInt();
        own.y = b.getInt();
        own.heading = b.getShort() & 0xFFFF;
        own.speed = b.getInt();
        own.lap = b.get() & 0xFF;
        own.nextCp = b.get() & 0xFF;
        int ownFlags = b.get() & 0xFF;
        own.finished = (ownFlags & OWN_FINISHED) != 0;
        own.drsOpen = (ownFlags & OWN_DRS_OPEN) != 0;
        int inputBuffer = (ownFlags & OWN_INPUT_BUFFER) != 0 ? b.get() & 0xFF : NO_INPUT_BUFFER;
        RemoteCar[] base = null;
        if (baselineTick >= 0) {
            base = baselines.remotesAt(baselineTick);
            if (base == null) return null;
        }
        RemoteCar[] remotes = new RemoteCar[MAX_PLAYERS];
        int count = b.get() & 0xFF;
        for (int i = 0; i < count; i++) {
            int id = b.get() & 0xFF;
            int mask = RemoteCar.ALL;
            RemoteCar r = new RemoteCar();
            if (base != null) {
                mask = b.get() & 0xFF;
                if (id < base.length && base[id] != null) r.copyFrom(base[id]);
            }
            readRemote(b, r, mask, format);
            r.present = true;
            if (id < remotes.length) remotes[id] = r;
        }
        readOwnExtension(b, own);
        return new RaceSnapshot(serverTick, baselineTick, phase, ticksLeft, lastProcessed, own, remotes, format,
                (ownFlags & OWN_DRS_ELIGIBLE) != 0, inputBuffer);
    }

    private static void readRemote(ByteBuffer b, RemoteCar r, int mask, int format) {
        if (format == FORMAT_NAIVE) {
            if ((mask & RemoteCar.F_X) != 0) r.qx = fixedFromF32(b.getInt(), 3);
            if ((mask & RemoteCar.F_Y) != 0) r.qy = fixedFromF32(b.getInt(), 3);
            if ((mask & RemoteCar.F_HEADING) != 0) {
                long radQ16 = fixedFromF32(b.getInt(), 16);
                r.qh = (int) (((radQ16 << 16) + TWO_PI_Q16 / 2) / TWO_PI_Q16 >> 8) & 0xFF;
            }
            if ((mask & RemoteCar.F_SPEED) != 0) r.qs = fixedFromF32(b.getInt(), 8);
        } else {
            if ((mask & RemoteCar.F_X) != 0) r.qx = b.getShort();
            if ((mask & RemoteCar.F_Y) != 0) r.qy = b.getShort();
            if ((mask & RemoteCar.F_HEADING) != 0) r.qh = b.get() & 0xFF;
            if ((mask & RemoteCar.F_SPEED) != 0) r.qs = b.getShort();
        }
        if ((mask & RemoteCar.F_LAP) != 0) r.lap = b.get() & 0xFF;
        if ((mask & RemoteCar.F_NEXT_CP) != 0) r.nextCp = b.get() & 0xFF;
        if ((mask & RemoteCar.F_FLAGS) != 0) r.flags = b.get() & 0xFF;
    }

    // Integer-only float32 conversion (value = fixed / 2^fracBits)

    public static int f32FromFixed(int fixed, int fracBits) {
        if (fixed == 0) return 0;
        int sign = fixed < 0 ? 0x80000000 : 0;
        long mag = Math.abs((long) fixed);
        int msb = 63 - Long.numberOfLeadingZeros(mag);
        int exponent = msb - fracBits + 127;
        long mantissa = msb > 23 ? mag >> (msb - 23) : mag << (23 - msb);
        return sign | (exponent << 23) | (int) (mantissa & 0x7FFFFF);
    }

    public static int fixedFromF32(int bits, int fracBits) {
        int exponent = (bits >>> 23) & 0xFF;
        if (exponent == 0) return 0;
        long mantissa = (bits & 0x7FFFFF) | 0x800000;
        int shift = exponent - 127 - 23 + fracBits;
        long mag = shift >= 0 ? mantissa << Math.min(shift, 40) : mantissa >> Math.min(-shift, 63);
        return (int) (bits < 0 ? -mag : mag);
    }

    public static final int EV_TRACK = 1;

    /** EVENT 1 TRACK flags byte (appended, E-GAME-4): bit0 tyre wear and pit lane on. */
    public static final int TRACK_TYRES = 1;
    /** EVENT 1 TRACK flags bit1: the track is wet (E-GAME-5). */
    public static final int TRACK_WET = 1 << 1;
    /** EVENT 1 TRACK flags bit2: kart mode (E-GAME-7). */
    public static final int TRACK_KART = 1 << 2;

    /** The flags byte that describes a track's rules. */
    public static int trackFlags(Track t) {
        return (t.tyres ? TRACK_TYRES : 0) | (t.wet() ? TRACK_WET : 0) | (t.kart ? TRACK_KART : 0);
    }

    public static void writeTrack(ByteBuffer b, int trackId, int laps) {
        writeTrack(b, trackId, laps, 0);
    }

    public static void writeTrack(ByteBuffer b, int trackId, int laps, int flags) {
        b.put((byte) EV_TRACK);
        b.put((byte) trackId);
        b.put((byte) laps);
        if (flags != 0) b.put((byte) flags);
    }

    /** {trackId, laps, flags}; flags is 0 when the server sent none. */
    public static int[] readTrack(ByteBuffer b) {
        int id = b.get() & 0xFF, laps = b.get() & 0xFF;
        return new int[] {id, laps, b.hasRemaining() ? b.get() & 0xFF : 0};
    }

    /**
     * The track a TRACK event describes, with the laps and rules it carries; null while a custom
     * track's TRACK_DATA has not arrived yet (keep the event and try again).
     */
    public static Track trackOf(int[] info) {
        if (!Tracks.known(info[0])) return null;
        Track t = Tracks.byId(info[0]);
        if (t.laps != info[1]) t = t.withLaps(info[1]);
        if (info.length > 2 && (info[2] & TRACK_TYRES) != 0) t = t.withTyres();
        if (info.length > 2 && (info[2] & TRACK_WET) != 0) t = t.withWeather(Track.WET);
        if (info.length > 2 && (info[2] & TRACK_KART) != 0) t = t.withKart();
        return t;
    }

    public static final int EV_LAP = 2;

    public static void writeLap(ByteBuffer b, int playerId, int lap, int lapTicks, int bestTicks) {
        b.put((byte) EV_LAP);
        b.put((byte) playerId);
        b.put((byte) lap);
        b.putShort((short) lapTicks);
        b.putShort((short) bestTicks);
    }

    public static int[] readLap(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF, b.getShort() & 0xFFFF, b.getShort() & 0xFFFF};
    }

    /** Elimination mode: {@code playerId} is out after the leader's lap {@code lap}; classified {@code position}. */
    public static final int EV_ELIMINATED = 5;

    // Kart events (E-GAME-7). ITEM_GOT goes only to the driver (ctx.sendTo); the rest are public.
    public static final int EV_ITEM_GOT = 3, EV_ITEM_USED = 4, EV_OIL_HIT = 20, EV_BOX_TAKEN = 21;

    public static void writeItemGot(ByteBuffer b, int playerId, int item) {
        b.put((byte) EV_ITEM_GOT);
        b.put((byte) playerId);
        b.put((byte) item);
    }

    /** {playerId, item}. */
    public static int[] readItemGot(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF};
    }

    /** x, y: where it was used (for oil: where the slick lies), px. */
    public static void writeItemUsed(ByteBuffer b, int playerId, int item, int x, int y) {
        b.put((byte) EV_ITEM_USED);
        b.put((byte) playerId);
        b.put((byte) item);
        b.putShort((short) x);
        b.putShort((short) y);
    }

    /** {playerId, item, x, y}. */
    public static int[] readItemUsed(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF, b.getShort(), b.getShort()};
    }

    public static void writeOilHit(ByteBuffer b, int playerId, int x, int y) {
        b.put((byte) EV_OIL_HIT);
        b.put((byte) playerId);
        b.putShort((short) x);
        b.putShort((short) y);
    }

    /** {playerId, x, y} of the slick that was hit (it is gone now). */
    public static int[] readOilHit(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.getShort(), b.getShort()};
    }

    public static void writeBoxTaken(ByteBuffer b, int box, int respawnTicks) {
        b.put((byte) EV_BOX_TAKEN);
        b.put((byte) box);
        b.putShort((short) respawnTicks);
    }

    /** {box, respawnTicks}: who took it is not said. */
    public static int[] readBoxTaken(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.getShort() & 0xFFFF};
    }

    public static void writeEliminated(ByteBuffer b, int playerId, int lap, int position) {
        b.put((byte) EV_ELIMINATED);
        b.put((byte) playerId);
        b.put((byte) lap);
        b.put((byte) position);
    }

    /** {playerId, lap, position}; call after the sub-code byte. */
    public static int[] readEliminated(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF};
    }

    public static void writeInput(ByteBuffer b, int[] seqs, int[] buttons, int count) {
        b.put((byte) count);
        for (int i = 0; i < count; i++) {
            b.putShort((short) seqs[i]);
            b.put((byte) buttons[i]);
        }
    }

    public static int readInput(ByteBuffer b, int[] seqs, int[] buttons) {
        int count = b.get() & 0xFF;
        if (count < 1 || count > MAX_INPUTS || b.remaining() < count * 3) return 0;
        for (int i = 0; i < count; i++) {
            seqs[i] = b.getShort() & 0xFFFF;
            buttons[i] = b.get() & 0xFF;
        }
        return count;
    }
}
