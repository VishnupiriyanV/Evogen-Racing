package evogen.common.game.race;

import evogen.common.game.GameConstants;
import java.nio.ByteBuffer;

public final class RaceCodec {
    public static final int FORMAT_NAIVE = 0, FORMAT_QUANT = 1;
    public static final int MAX_PLAYERS = GameConstants.MAX_PLAYERS;
    /** INPUT_CMD redundancy: each packet carries the newest 1..MAX_INPUTS inputs; the wire count is u8. */
    public static final int MAX_INPUTS = 8;
    public static final int DEFAULT_INPUT_REDUNDANCY = 3;
    /** Bytes of one INPUT_CMD entry (seq u16 + buttons u8), and the levels an analog entry adds (pedals u8 + steer s8). */
    public static final int INPUT_BYTES = 3, INPUT_LEVEL_BYTES = 2;
    /** Largest INPUT_CMD body: part u8, count u8, MAX_INPUTS analog entries. */
    public static final int MAX_INPUT_BODY = 2 + MAX_INPUTS * (INPUT_BYTES + INPUT_LEVEL_BYTES);
    private static final long TWO_PI_Q16 = 411775L;

    public interface Baselines { RemoteCar[] remotesAt(int tick); }

    private RaceCodec() {}

    public static void writeSnapshot(ByteBuffer b, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                                     int format, CarState own, int ownId, RemoteCar[] remotes, RemoteCar[] base) {
        writeSnapshot(b, baselineTick, phase, ticksLeft, lastProcessed, format, own, ownId, remotes, base, false);
    }

    public static final int OWN_FINISHED = 1, OWN_DRS_ELIGIBLE = 1 << 1, OWN_DRS_OPEN = 1 << 2;
    /** An {@code inputBuffer u8} (this driver's inputs waiting on the server) follows the own flags byte. */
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
    public static final int SNAPSHOT_FIXED_BYTES = 46;   // + inputBuffer u8, always sent to drivers

    /**
     * Interest management: only cars whose bit is set in sendMask are written; the others are left out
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
     * {@code lat i32} (sideways velocity), {@code damage u8} (percent; sent only when
     * non-zero, so {@code len} is 4 for an undamaged car). Readers skip bytes past the fields they know.
     */
    public static final int OWN_EXT_LEN = 4, OWN_EXT_LEN_DAMAGE = 5;
    /** With the tyre rule, after damage: compound u8, wear i32 (Q16.16), pitStop u8 (ticks left), pitFlags u8. */
    /** After damage: frontWing u8 (percent). */
    public static final int OWN_EXT_LEN_WING = 6;
    public static final int OWN_EXT_LEN_TYRES = 13;
    /** Then ERS: battery i32. */
    public static final int OWN_EXT_LEN_ERS = 17;

    private static void writeOwnExtension(ByteBuffer b, CarState s) {
        boolean tyres = s.tyreState();
        if (s.lat == 0 && s.damage == 0 && s.frontWing == 0 && !tyres) return;
        b.put((byte) (tyres ? OWN_EXT_LEN_ERS : s.frontWing != 0 ? OWN_EXT_LEN_WING : s.damage != 0 ? OWN_EXT_LEN_DAMAGE : OWN_EXT_LEN));
        b.putInt(s.lat);
        if (s.damage != 0 || s.frontWing != 0 || tyres) b.put((byte) s.damage);
        if (s.frontWing != 0 || tyres) b.put((byte) s.frontWing);
        if (tyres) {
            b.put((byte) s.compound);
            b.putInt(s.wear);
            b.put((byte) s.pitStop);
            b.put((byte) s.pitFlags);
            b.putInt(s.battery);
        }
    }

    private static void readOwnExtension(ByteBuffer b, CarState s) {
        if (!b.hasRemaining()) return;
        int len = b.get() & 0xFF;
        int start = b.position(), end = Math.min(b.limit(), start + len);
        if (end - start >= OWN_EXT_LEN) s.lat = b.getInt();
        if (end - start >= OWN_EXT_LEN_DAMAGE) s.damage = Math.min(CarSim.DAMAGE_MAX, b.get() & 0xFF);
        if (end - start >= OWN_EXT_LEN_WING) s.frontWing = Math.min(CarSim.DAMAGE_MAX, b.get() & 0xFF);
        if (end - start >= OWN_EXT_LEN_TYRES) {
            s.compound = Math.min(Tyres.COMPOUNDS - 1, b.get() & 0xFF);
            s.wear = Math.max(0, b.getInt());
            s.pitStop = b.get() & 0xFF;
            s.pitFlags = b.get() & 0xFF;
        }
        if (end - start >= OWN_EXT_LEN_ERS) s.battery = Math.max(0, Math.min(Ers.BATTERY_MAX, b.getInt()));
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

    /** Fraction bits of a quantised position (RemoteCar.POS_SHIFT). */
    private static final int POS_FRAC = 16 - RemoteCar.POS_SHIFT;

    private static void writeRemote(ByteBuffer b, RemoteCar r, int mask, int format) {
        if (format == FORMAT_NAIVE) {
            if ((mask & RemoteCar.F_X) != 0) b.putInt(f32FromFixed(r.qx, POS_FRAC));
            if ((mask & RemoteCar.F_Y) != 0) b.putInt(f32FromFixed(r.qy, POS_FRAC));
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
            if ((mask & RemoteCar.F_X) != 0) r.qx = fixedFromF32(b.getInt(), POS_FRAC);
            if ((mask & RemoteCar.F_Y) != 0) r.qy = fixedFromF32(b.getInt(), POS_FRAC);
            if ((mask & RemoteCar.F_HEADING) != 0) {
                long radQ16 = fixedFromF32(b.getInt(), 16);
                r.qh = (int) (((radQ16 << 16) + TWO_PI_Q16 / 2) / TWO_PI_Q16 >> 8) & 0xFF;
            }
            if ((mask & RemoteCar.F_SPEED) != 0) r.qs = fixedFromF32(b.getInt(), 8);
        } else {
            if ((mask & RemoteCar.F_X) != 0) r.qx = b.getShort() & 0xFFFF;   // unsigned: real-scale circuits pass 8191 px
            if ((mask & RemoteCar.F_Y) != 0) r.qy = b.getShort() & 0xFFFF;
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

    /** EVENT 1 TRACK flags byte (appended), bit1: the track is wet, bit2: cars start in the paddock, bit3: the damage rule is on. Bit0 is unused (tyres were cut). */
    public static final int TRACK_WET = 1 << 1, TRACK_PADDOCK = 1 << 2, TRACK_DAMAGE = 1 << 3;
    /** Bit0, unused since the old tyre card was cut: the tyre rule (wear and a race pit lane). */
    public static final int TRACK_TYRES = 1;

    /** The flags byte that describes a track's rules. */
    public static int trackFlags(Track t) {
        return (t.wet() ? TRACK_WET : 0) | (t.startsInGarages() ? TRACK_PADDOCK : 0) | (t.damage ? TRACK_DAMAGE : 0)
                | (t.tyres ? TRACK_TYRES : 0);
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

    /**
     * With a weather change (Forecast): the flags byte, then the absolute server tick the weather changes at (u32) and
     * the weather after it (u8). Readers that stop after the flags byte ignore them.
     */
    public static void writeTrack(ByteBuffer b, int trackId, int laps, int flags, int changeTick, int weatherAfter) {   // changeTick i32
        b.put((byte) EV_TRACK);
        b.put((byte) trackId);
        b.put((byte) laps);
        b.put((byte) flags);
        b.putInt(changeTick);
        b.put((byte) weatherAfter);
    }

    /** {trackId, laps, flags, changeTick, weatherAfter}; flags 0 when the server sent none, changeTick -1 for no change. */
    public static int[] readTrack(ByteBuffer b) {
        int id = b.get() & 0xFF, laps = b.get() & 0xFF;
        int flags = b.hasRemaining() ? b.get() & 0xFF : 0;
        int change = -1, after = 0;
        if (b.remaining() >= 5) {
            change = b.getInt();
            after = b.get() & 0xFF;
            if (after != Track.DRY && after != Track.WET || change < 0) {   // not a weather we know: no change
                change = -1;
                after = 0;
            }
        }
        return new int[] {id, laps, flags, change, after};
    }

    /**
     * The track a TRACK event describes, with the laps and rules it carries; null while a custom
     * track's TRACK_DATA has not arrived yet (keep the event and try again).
     */
    public static Track trackOf(int[] info) {
        if (!Tracks.known(info[0])) return null;
        Track t = Tracks.byId(info[0]);
        if (t.laps != info[1]) t = t.withLaps(info[1]);
        if (info.length > 2 && (info[2] & TRACK_WET) != 0) t = t.withWeather(Track.WET);
        if (info.length > 2 && (info[2] & TRACK_PADDOCK) != 0) t = t.withPaddock();
        if (info.length > 2 && (info[2] & TRACK_DAMAGE) != 0) t = t.withDamage(true);
        if (info.length > 2 && (info[2] & TRACK_TYRES) != 0) t = t.withTyres(true);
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

    /**
     * Race start (E-GAME-12): {@code playerId u8, reactionTicks u16 (0xFFFF = jumped the start), penaltyTicks u16}.
     * Codes 3 and 4 stay free (the cut kart card's item events).
     */
    public static final int EV_START = 7;
    public static final int START_JUMPED = 0xFFFF;

    public static void writeStart(ByteBuffer b, int playerId, int reactionTicks, int penaltyTicks) {
        b.put((byte) EV_START);
        b.put((byte) playerId);
        b.putShort((short) reactionTicks);
        b.putShort((short) penaltyTicks);
    }

    /** {playerId, reactionTicks, penaltyTicks}; call after the sub-code byte. */
    public static int[] readStart(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.getShort() & 0xFFFF, b.getShort() & 0xFFFF};
    }

    /**
     * Flags (E-GAME-14): {@code kind u8 (1 yellow at x, y; 2 virtual safety car), startTick i32, endTick i32, x u16,
     * y u16}. A virtual safety car limits every car to {@link SafetyCar#SPEED} on the server from startTick to
     * endTick (absolute server ticks), and the predictor does the same.
     */
    public static final int EV_FLAG = 8, FLAG_YELLOW = 1, FLAG_VSC = 2;

    public static void writeFlag(ByteBuffer b, int kind, int startTick, int endTick, int x, int y) {
        b.put((byte) EV_FLAG);
        b.put((byte) kind);
        b.putInt(startTick);
        b.putInt(endTick);
        b.putShort((short) x);
        b.putShort((short) y);
    }

    /** {kind, startTick, endTick, x, y}; call after the sub-code byte. */
    public static int[] readFlag(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.getInt(), b.getInt(), b.getShort() & 0xFFFF, b.getShort() & 0xFFFF};
    }

    /** Qualifying skip vote: {@code votes} of the {@code needed} human drivers want the session over. */
    public static final int EV_SKIP_VOTES = 6;

    public static void writeSkipVotes(ByteBuffer b, int votes, int needed) {
        b.put((byte) EV_SKIP_VOTES);
        b.put((byte) votes);
        b.put((byte) needed);
    }

    /** {votes, needed}; call after the sub-code byte. */
    public static int[] readSkipVotes(ByteBuffer b) {
        return new int[] {b.get() & 0xFF, b.get() & 0xFF};
    }

    /** VOTE_SKIP body after the part byte. */
    public static void writeVoteSkip(ByteBuffer b, boolean skip) {
        b.put((byte) (skip ? 1 : 0));
    }

    public static boolean readVoteSkip(ByteBuffer b) {
        return (b.get() & 0xFF) != 0;
    }

    /**
     * INPUT_CMD body after the part byte: count u8, then per input seq u16, buttons u8 and, when the buttons
     * byte has {@link Buttons#ANALOG}, levels u8 (throttle << 4 | brake) and steer s8. A keyboard input is the
     * same 3 bytes as in protocol 3.
     */
    public static void writeInput(ByteBuffer b, int[] seqs, int[] buttons, int count) {
        b.put((byte) count);
        for (int i = 0; i < count; i++) {
            b.putShort((short) seqs[i]);
            int in = buttons[i];
            b.put((byte) in);
            if (Buttons.isAnalog(in)) {
                b.put((byte) (Buttons.throttle(in) << 4 | Buttons.brake(in)));
                b.put((byte) Buttons.steer(in));
            }
        }
    }

    /** Reads what {@link #writeInput} wrote, each input {@link Buttons#sanitize sanitized}; 0 on a bad count or a short body. */
    public static int readInput(ByteBuffer b, int[] seqs, int[] buttons) {
        int count = b.get() & 0xFF;
        if (count < 1 || count > MAX_INPUTS) return 0;
        for (int i = 0; i < count; i++) {
            if (b.remaining() < INPUT_BYTES) return 0;
            seqs[i] = b.getShort() & 0xFFFF;
            int in = b.get() & 0xFF;
            if (Buttons.isAnalog(in)) {
                if (b.remaining() < INPUT_LEVEL_BYTES) return 0;
                int pedals = b.get() & 0xFF, steer = b.get();
                in = Buttons.analog(pedals >> 4, pedals & 0xF, steer, (in & Buttons.ACTION) != 0) | (in & Buttons.PIT);
            }
            buttons[i] = Buttons.sanitize(in);
        }
        return count;
    }
}
