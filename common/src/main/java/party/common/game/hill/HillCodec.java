package party.common.game.hill;

import java.nio.ByteBuffer;

/**
 * King of the Hill payloads (docs/games/40 §4). INPUT_CMD is Neon Race's format
 * ({@code RaceCodec.writeInput/readInput}). Snapshots are full and quantised every tick
 * (baselineTick always -1): about 88 bytes on the wire with four players.
 */
public final class HillCodec {
    public static final int EV_SHOVE = 1;
    public static final int PHASE_COUNTDOWN = 0, PHASE_RUNNING = 1, PHASE_DONE = 2;
    /** Disc flags (own and remote). */
    public static final int FLAG_DASHING = 1, FLAG_RESPAWNING = 1 << 1;
    public static final int MAX_PLAYERS = 4;
    /** Positions: 1/8 px in an i16. Velocities: 1/256 px/tick in an i16. Zone radius: 1/8 px u16. */
    public static final int POS_SHIFT = 13, VEL_SHIFT = 8, ZONE_SHIFT = 13;

    private HillCodec() {}

    /** One remote disc as decoded: quantised position/velocity, score, flags. */
    public record RemoteDisc(int qx, int qy, int qvx, int qvy, int score, int flags) {
        public boolean dashing() { return (flags & FLAG_DASHING) != 0; }
        public boolean respawning() { return (flags & FLAG_RESPAWNING) != 0; }
    }

    /** A decoded snapshot. remotes is indexed by player id (null = not in the snapshot). */
    public record Snapshot(int serverTick, int phase, int ticksLeft, int lastProcessed, int zoneRadius,
                           DiscState own, RemoteDisc[] remotes) {}

    /** A decoded SHOVE event: histX/histY are where the server judged the victim (Q16.16). */
    public record Shove(int shoverId, int victimId, int rewindTicks, int histX, int histY) {}

    public static int flagsOf(DiscState d) {
        return (d.dashing() ? FLAG_DASHING : 0) | (d.respawning() ? FLAG_RESPAWNING : 0);
    }

    // =====================================================================================
    // Snapshot: baselineTick i32 (-1), phase u8, ticksLeft u16, lastProcessed u16, zoneRadius u16,
    // own {x i32, y i32, vx i32, vy i32, dashCooldown u8, dashTicksLeft u8, respawnTicks u8,
    //      spawnAngle u8, score i16, flags u8},
    // count u8, {id u8, qx i16, qy i16, qvx i16, qvy i16, score i16, flags u8}[count]
    // =====================================================================================

    /** Writes everything after serverTick. discs is indexed by player id (null = empty seat). */
    public static void writeSnapshot(ByteBuffer b, int phase, int ticksLeft, int lastProcessed, int zoneRadius,
                                     DiscState own, int ownId, DiscState[] discs) {
        b.putInt(-1);
        b.put((byte) phase);
        b.putShort((short) ticksLeft);
        b.putShort((short) lastProcessed);
        b.putShort((short) (zoneRadius >> ZONE_SHIFT));
        b.putInt(own.x);
        b.putInt(own.y);
        b.putInt(own.vx);
        b.putInt(own.vy);
        b.put((byte) own.dashCooldown);
        b.put((byte) own.dashTicksLeft);
        b.put((byte) own.respawnTicks);
        b.put((byte) own.spawnAngle);
        b.putShort((short) clampScore(own.score));
        b.put((byte) flagsOf(own));
        int count = 0;
        for (int id = 0; id < discs.length; id++) if (id != ownId && discs[id] != null) count++;
        b.put((byte) count);
        for (int id = 0; id < discs.length; id++) {
            DiscState d = discs[id];
            if (id == ownId || d == null) continue;
            b.put((byte) id);
            b.putShort((short) (d.x >> POS_SHIFT));
            b.putShort((short) (d.y >> POS_SHIFT));
            b.putShort((short) (d.vx >> VEL_SHIFT));
            b.putShort((short) (d.vy >> VEL_SHIFT));
            b.putShort((short) clampScore(d.score));
            b.put((byte) flagsOf(d));
        }
    }

    private static int clampScore(int s) {
        return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
    }

    /** Reads a snapshot body from serverTick on (gameId already consumed). */
    public static Snapshot read(ByteBuffer b) {
        int serverTick = b.getInt();
        b.getInt(); // baselineTick: always -1 (full snapshots)
        int phase = b.get() & 0xFF;
        int ticksLeft = b.getShort() & 0xFFFF;
        int lastProcessed = b.getShort() & 0xFFFF;
        int zone = (b.getShort() & 0xFFFF) << ZONE_SHIFT;
        DiscState own = new DiscState();
        own.x = b.getInt();
        own.y = b.getInt();
        own.vx = b.getInt();
        own.vy = b.getInt();
        own.dashCooldown = b.get() & 0xFF;
        own.dashTicksLeft = b.get() & 0xFF;
        own.respawnTicks = b.get() & 0xFF;
        own.spawnAngle = b.get() & 0xFF;
        own.score = b.getShort();
        b.get(); // own flags: derivable from the fields above
        RemoteDisc[] remotes = new RemoteDisc[MAX_PLAYERS];
        int count = b.get() & 0xFF;
        for (int i = 0; i < count; i++) {
            int id = b.get() & 0xFF;
            RemoteDisc r = new RemoteDisc(b.getShort(), b.getShort(), b.getShort(), b.getShort(), b.getShort(), b.get() & 0xFF);
            if (id < remotes.length) remotes[id] = r;
        }
        return new Snapshot(serverTick, phase, ticksLeft, lastProcessed, zone, own, remotes);
    }

    // =====================================================================================
    // EVENT 1 SHOVE: shoverId u8, victimId u8, rewindTicks u8, histX i16, histY i16 (1/8 px)
    // =====================================================================================

    public static void writeShove(ByteBuffer b, int shoverId, int victimId, int rewindTicks, int histX, int histY) {
        b.put((byte) EV_SHOVE);
        b.put((byte) shoverId);
        b.put((byte) victimId);
        b.put((byte) rewindTicks);
        b.putShort((short) (histX >> POS_SHIFT));
        b.putShort((short) (histY >> POS_SHIFT));
    }

    /** After the event code. */
    public static Shove readShove(ByteBuffer b) {
        int s = b.get() & 0xFF, v = b.get() & 0xFF, r = b.get() & 0xFF;
        int hx = b.getShort() << POS_SHIFT, hy = b.getShort() << POS_SHIFT;
        return new Shove(s, v, r, hx, hy);
    }
}
