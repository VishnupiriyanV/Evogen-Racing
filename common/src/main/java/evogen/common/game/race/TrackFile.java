package evogen.common.game.race;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.ByteIO;
import evogen.common.math.FixedTrig;

/**
 * Custom circuits: a small text format for {@code tracks/*.trk}, the same data as bytes
 * for {@code TRACK_DATA} (0x17), and the integer-only build into a {@link Track} that the server and
 * every client run identically (smoothing, checkpoints, grid and DRS are derived, not shipped).
 *
 * <pre>
 * # comment
 * name Kidney Bean          1..24 characters
 * world 1600 1200           world size in px (≤ 4000 each)
 * halfwidth 36              road half-width (20..60)
 * laps 3                    race laps (1..99)
 * start 400 300             the finish line; optional (default: point 0), snapped onto the centreline
 * point 400 300             centreline in driving order, 4..250 points, y-up
 * checkpoint 900 600        optional, ≥ 2, in order after the line; default: at 1/4, 1/2, 3/4 of the lap
 * drs 3 5                   optional DRS zone from point index to point index; default: the longest straight
 * </pre>
 */
public final class TrackFile {
    private TrackFile() {}

    public static final String EXTENSION = ".trk";
    public static final int MIN_POINTS = 4, MAX_POINTS = 250, MAX_CHECKPOINTS = 16, MAX_DRS = 4;
    public static final int MAX_NAME = 24, MAX_WORLD = 6500, MIN_HALF_WIDTH = 20, MAX_HALF_WIDTH = 60;
    public static final int CHECKPOINT_RADIUS = 52;
    /** Grid slots 0..3: rows 30 and 70 px behind the line, 16 px either side of the centreline. */
    static final int GRID_FIRST_ROW = 30, GRID_ROW_GAP = 40, GRID_SIDE = 16;
    private static final int HEADING_STEP = 16;

    /** Everything a custom track file holds. Arrays are owned by the record (not copied). */
    public record Data(String name, int worldW, int worldH, int halfWidth, int laps, int startX, int startY,
                       int[] xs, int[] ys, int[] cpX, int[] cpY, int[] drsFrom, int[] drsTo) {
        public Data {
            if (name == null || name.isBlank() || name.length() > MAX_NAME || name.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("track name must be 1.." + MAX_NAME + " characters");
            }
            if (worldW < 200 || worldH < 200 || worldW > MAX_WORLD || worldH > MAX_WORLD) throw new IllegalArgumentException("world size");
            if (halfWidth < MIN_HALF_WIDTH || halfWidth > MAX_HALF_WIDTH) throw new IllegalArgumentException("halfwidth " + halfWidth);
            if (laps < 1 || laps > 99) throw new IllegalArgumentException("laps " + laps);
            if (xs.length != ys.length || xs.length < MIN_POINTS || xs.length > MAX_POINTS) {
                throw new IllegalArgumentException("a track needs " + MIN_POINTS + ".." + MAX_POINTS + " points");
            }
            for (int i = 0; i < xs.length; i++) {
                if (xs[i] <= halfWidth || ys[i] <= halfWidth || xs[i] >= worldW - halfWidth || ys[i] >= worldH - halfWidth) {
                    throw new IllegalArgumentException("point " + i + " is outside the world");
                }
            }
            if (cpX.length != cpY.length || cpX.length == 1 || cpX.length > MAX_CHECKPOINTS) throw new IllegalArgumentException("checkpoints");
            if (drsFrom.length != drsTo.length || drsFrom.length > MAX_DRS) throw new IllegalArgumentException("drs zones");
            for (int z = 0; z < drsFrom.length; z++) {
                if (drsFrom[z] < 0 || drsFrom[z] >= xs.length || drsTo[z] < 0 || drsTo[z] >= xs.length) throw new IllegalArgumentException("drs zone " + z);
            }
        }

        /** Same content (records compare arrays by reference). */
        public boolean sameAs(Data o) {
            return name.equals(o.name) && worldW == o.worldW && worldH == o.worldH && halfWidth == o.halfWidth
                    && laps == o.laps && startX == o.startX && startY == o.startY
                    && java.util.Arrays.equals(xs, o.xs) && java.util.Arrays.equals(ys, o.ys)
                    && java.util.Arrays.equals(cpX, o.cpX) && java.util.Arrays.equals(cpY, o.cpY)
                    && java.util.Arrays.equals(drsFrom, o.drsFrom) && java.util.Arrays.equals(drsTo, o.drsTo);
        }
    }

    // ---- text ----

    public static Data parse(String text) {
        String name = null;
        int w = 0, h = 0, hw = 36, laps = 3, sx = Integer.MIN_VALUE, sy = 0;
        List<int[]> pts = new ArrayList<>(), cps = new ArrayList<>(), drs = new ArrayList<>();
        int lineNo = 0;
        for (String raw : text.split("\n")) {
            lineNo++;
            String line = raw.strip();
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash).strip();
            if (line.isEmpty()) continue;
            int sp = line.indexOf(' ');
            String key = sp < 0 ? line : line.substring(0, sp), rest = sp < 0 ? "" : line.substring(sp + 1).strip();
            try {
                switch (key) {
                    case "name" -> name = rest;
                    case "world" -> { int[] v = ints(rest, 2); w = v[0]; h = v[1]; }
                    case "halfwidth" -> hw = ints(rest, 1)[0];
                    case "laps" -> laps = ints(rest, 1)[0];
                    case "start" -> { int[] v = ints(rest, 2); sx = v[0]; sy = v[1]; }
                    case "point" -> pts.add(ints(rest, 2));
                    case "checkpoint" -> cps.add(ints(rest, 2));
                    case "drs" -> drs.add(ints(rest, 2));
                    default -> throw new IllegalArgumentException("unknown key " + key);
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        int[] xs = column(pts, 0), ys = column(pts, 1);
        if (sx == Integer.MIN_VALUE && xs.length > 0) { sx = xs[0]; sy = ys[0]; }
        return new Data(name, w, h, hw, laps, sx, sy, xs, ys, column(cps, 0), column(cps, 1), column(drs, 0), column(drs, 1));
    }

    public static String write(Data d) {
        StringBuilder sb = new StringBuilder("# Evogen Racing track\n");
        sb.append("name ").append(d.name()).append('\n');
        sb.append("world ").append(d.worldW()).append(' ').append(d.worldH()).append('\n');
        sb.append("halfwidth ").append(d.halfWidth()).append('\n');
        sb.append("laps ").append(d.laps()).append('\n');
        sb.append("start ").append(d.startX()).append(' ').append(d.startY()).append('\n');
        for (int i = 0; i < d.xs().length; i++) sb.append("point ").append(d.xs()[i]).append(' ').append(d.ys()[i]).append('\n');
        for (int i = 0; i < d.cpX().length; i++) sb.append("checkpoint ").append(d.cpX()[i]).append(' ').append(d.cpY()[i]).append('\n');
        for (int i = 0; i < d.drsFrom().length; i++) sb.append("drs ").append(d.drsFrom()[i]).append(' ').append(d.drsTo()[i]).append('\n');
        return sb.toString();
    }

    private static int[] ints(String s, int n) {
        String[] parts = s.trim().split("\\s+");
        if (parts.length != n) throw new IllegalArgumentException("expected " + n + " numbers");
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = Integer.parseInt(parts[i]);
        return v;
    }

    private static int[] column(List<int[]> rows, int c) {
        int[] out = new int[rows.size()];
        for (int i = 0; i < out.length; i++) out[i] = rows.get(i)[c];
        return out;
    }

    // ---- bytes (TRACK_DATA body) ----

    public static void encode(ByteBuffer b, int trackId, Data d) {
        b.put((byte) trackId);
        ByteIO.putString(b, d.name(), MAX_NAME);
        b.putShort((short) d.worldW());
        b.putShort((short) d.worldH());
        b.put((byte) d.halfWidth());
        b.put((byte) d.laps());
        b.putShort((short) d.startX());
        b.putShort((short) d.startY());
        b.putShort((short) d.xs().length);
        for (int i = 0; i < d.xs().length; i++) {
            b.putShort((short) d.xs()[i]);
            b.putShort((short) d.ys()[i]);
        }
        b.put((byte) d.cpX().length);
        for (int i = 0; i < d.cpX().length; i++) {
            b.putShort((short) d.cpX()[i]);
            b.putShort((short) d.cpY()[i]);
        }
        b.put((byte) d.drsFrom().length);
        for (int i = 0; i < d.drsFrom().length; i++) {
            b.putShort((short) d.drsFrom()[i]);
            b.putShort((short) d.drsTo()[i]);
        }
    }

    /** Bytes {@link #encode} writes; at most 1102 for the largest legal track, so it fits one reliable message. */
    public static int encodedSize(Data d) {
        return 1 + 1 + d.name().getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 4 + 2 + 4 + 2
                + 4 * d.xs().length + 1 + 4 * d.cpX().length + 1 + 4 * d.drsFrom().length;
    }

    /** The TRACK_DATA body for a registered custom track. */
    public static byte[] message(int trackId) {
        Data d = Tracks.customData(trackId);
        if (d == null) throw new IllegalArgumentException("not a custom track: " + trackId);
        ByteBuffer b = ByteBuffer.allocate(encodedSize(d));
        encode(b, trackId, d);
        return b.array();
    }

    /** Decodes a TRACK_DATA body and registers the track under the server's id; returns that id. */
    public static int receive(ByteBuffer b) {
        Object[] r = decode(b);
        int id = (Integer) r[0];
        Tracks.register(id, (Data) r[1]);
        return id;
    }

    /** Returns {trackId, Data}. Throws IllegalArgumentException (also on short input) for a bad body. */
    public static Object[] decode(ByteBuffer b) {
        try {
            int id = b.get() & 0xFF;
            String name = ByteIO.getString(b);
            int w = b.getShort() & 0xFFFF, h = b.getShort() & 0xFFFF, hw = b.get() & 0xFF, laps = b.get() & 0xFF;
            int sx = b.getShort(), sy = b.getShort();
            int n = b.getShort() & 0xFFFF;
            if (n > MAX_POINTS) throw new IllegalArgumentException("too many points " + n);
            int[] xs = new int[n], ys = new int[n];
            for (int i = 0; i < n; i++) { xs[i] = b.getShort(); ys[i] = b.getShort(); }
            int ncp = b.get() & 0xFF;
            if (ncp > MAX_CHECKPOINTS) throw new IllegalArgumentException("too many checkpoints");
            int[] cx = new int[ncp], cy = new int[ncp];
            for (int i = 0; i < ncp; i++) { cx[i] = b.getShort(); cy[i] = b.getShort(); }
            int nd = b.get() & 0xFF;
            if (nd > MAX_DRS) throw new IllegalArgumentException("too many drs zones");
            int[] df = new int[nd], dt = new int[nd];
            for (int i = 0; i < nd; i++) { df[i] = b.getShort() & 0xFFFF; dt[i] = b.getShort() & 0xFFFF; }
            return new Object[] {id, new Data(name, w, h, hw, laps, sx, sy, xs, ys, cx, cy, df, dt)};
        } catch (java.nio.BufferUnderflowException e) {
            throw new IllegalArgumentException("short TRACK_DATA", e);
        }
    }

    // ---- build ----

    /** The playable track: centreline smoothed like the built-ins, checkpoints, 16 grid slots and DRS derived. */
    public static Track build(Data d) {
        d = enlarged(d);
        int n = d.xs().length;
        long[] len = new long[n];
        long lap = 0;
        for (int i = 0; i < n; i++) {
            long dx = d.xs()[(i + 1) % n] - d.xs()[i], dy = d.ys()[(i + 1) % n] - d.ys()[i];
            len[i] = Math.max(1, CarCollisions.isqrt(dx * dx + dy * dy));
            lap += len[i];
        }
        // the finish line: the start point snapped onto its nearest raw segment
        Track probe = new Track(d.name(), d.worldW(), d.worldH(), d.xs(), d.ys(), d.halfWidth(), new int[] {d.xs()[0]},
                new int[] {d.ys()[0]}, CHECKPOINT_RADIUS, new int[] {d.xs()[0]}, new int[] {d.ys()[0]}, 0, d.laps());
        int seg0 = probe.nearestSegment(d.startX(), d.startY());
        long along0 = clamp(((long) (d.startX() - d.xs()[seg0]) * dxOf(d, seg0) + (long) (d.startY() - d.ys()[seg0]) * dyOf(d, seg0))
                / len[seg0], 0, len[seg0]);
        int[] line = at(d, len, seg0, along0, 0, 0);

        int[] cpX, cpY;
        if (d.cpX().length >= 2) {
            cpX = new int[d.cpX().length + 1];
            cpY = new int[d.cpX().length + 1];
            System.arraycopy(d.cpX(), 0, cpX, 1, d.cpX().length);
            System.arraycopy(d.cpY(), 0, cpY, 1, d.cpY().length);
        } else {
            cpX = new int[4];
            cpY = new int[4];
            for (int k = 1; k < 4; k++) {
                int[] p = at(d, len, seg0, along0, lap * k / 4, 0);
                cpX[k] = p[0];
                cpY[k] = p[1];
            }
        }
        cpX[0] = line[0];
        cpY[0] = line[1];

        int[] slotX = new int[4], slotY = new int[4];
        for (int k = 0; k < 4; k++) {
            int[] p = at(d, len, seg0, along0, -(GRID_FIRST_ROW + (long) (k / 2) * GRID_ROW_GAP), k % 2 == 0 ? GRID_SIDE : -GRID_SIDE);
            slotX[k] = p[0];
            slotY[k] = p[1];
        }
        int heading = headingOf(dxOf(d, seg0), dyOf(d, seg0));

        int[] drsFrom = d.drsFrom(), drsTo = d.drsTo();
        if (drsFrom.length == 0) {
            int longest = 0;
            for (int i = 1; i < n; i++) if (len[i] > len[longest]) longest = i;
            drsFrom = new int[] {longest};
            drsTo = new int[] {(longest + 1) % n};
        }
        Track raw = new Track(d.name(), d.worldW(), d.worldH(), d.xs(), d.ys(), d.halfWidth(), cpX, cpY, CHECKPOINT_RADIUS,
                slotX, slotY, heading, d.laps(), drsFrom, drsTo);
        Track smooth = Tracks.smooth(raw);
        // the smoothed road bulges away from the raw segments: put the checkpoints back on its centreline
        int[] sx = new int[cpX.length], sy = new int[cpY.length];
        for (int k = 0; k < cpX.length; k++) {
            int[] p = project(smooth, cpX[k], cpY[k]);
            sx[k] = p[0];
            sy[k] = p[1];
        }
        // and the grid slots: on the smoothed road, at the same side offset (smoothing moves the road off the raw outline)
        int[] gx = new int[smooth.startX.length], gy = new int[smooth.startY.length];
        for (int k = 0; k < gx.length; k++) {
            int[] p = project(smooth, smooth.startX[k], smooth.startY[k]);
            int i = smooth.nearestSegment(p[0], p[1]), j = (i + 1) % smooth.xs.length;
            long ex = smooth.xs[j] - smooth.xs[i], ey = smooth.ys[j] - smooth.ys[i], l = Math.max(1, CarCollisions.isqrt(ex * ex + ey * ey));
            int side = k % 2 == 0 ? GRID_SIDE : -GRID_SIDE;
            gx[k] = (int) (p[0] - ey * side / l);
            gy[k] = (int) (p[1] + ex * side / l);
        }
        Track snapped = new Track(smooth.name, smooth.worldW, smooth.worldH, smooth.xs, smooth.ys, smooth.halfWidth, sx, sy,
                smooth.cpRadius, gx, gy, smooth.startHeading, smooth.laps, smooth.drsFrom, smooth.drsTo, true);
        return Tracks.grid(snapped);
    }

    /**
     * A custom circuit is drawn (and saved) at the old scale: built enlarged by the sim's speed scale, like Neon Loop,
     * so it plays as it was drawn. Everything (checkpoints, start, the grid) is then worked out at the new size.
     */
    // MAX_WORLD 6500 x 22/9 = 15889 px after enlarging: inside RemoteCar's 1/4 px u16 (16383 px)
    private static Data enlarged(Data d) {
        long num = CarSim.SCALE_NUM, den = CarSim.SCALE_DEN;
        return new Data(d.name(), (int) (d.worldW() * num / den), (int) (d.worldH() * num / den), d.halfWidth(), d.laps(),
                (int) (d.startX() * num / den), (int) (d.startY() * num / den), times(d.xs(), num, den), times(d.ys(), num, den),
                times(d.cpX(), num, den), times(d.cpY(), num, den), d.drsFrom(), d.drsTo());
    }

    private static int[] times(int[] v, long num, long den) {
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (int) (v[i] * num / den);
        return out;
    }

    private static int[] project(Track t, int px, int py) {
        int i = t.nearestSegment(px, py), j = (i + 1) % t.xs.length;
        long dx = t.xs[j] - t.xs[i], dy = t.ys[j] - t.ys[i], len2 = Math.max(1, dx * dx + dy * dy);
        long u = clamp((px - t.xs[i]) * dx + (py - t.ys[i]) * dy, 0, len2);
        return new int[] {(int) (t.xs[i] + dx * u / len2), (int) (t.ys[i] + dy * u / len2)};
    }

    /** Point {@code dist} px along the raw centreline from the line (negative = behind), {@code side} px to its left. */
    private static int[] at(Data d, long[] len, int seg0, long along0, long dist, long side) {
        int n = d.xs().length, seg = seg0;
        long pos = along0 + dist;
        while (pos < 0) {
            seg = Math.floorMod(seg - 1, n);
            pos += len[seg];
        }
        while (pos > len[seg]) {
            pos -= len[seg];
            seg = (seg + 1) % n;
        }
        long sx = dxOf(d, seg), sy = dyOf(d, seg), l = len[seg];
        return new int[] {(int) (d.xs()[seg] + sx * pos / l - sy * side / l), (int) (d.ys()[seg] + sy * pos / l + sx * side / l)};
    }

    /** Binary angle (u16) closest to the direction (dx, dy), by scanning the sine table: integer only. */
    static int headingOf(long dx, long dy) {
        int best = 0;
        long bestDot = Long.MIN_VALUE;
        for (int a = 0; a < 65536; a += HEADING_STEP) {
            long dot = FixedTrig.cos(a) * dx + FixedTrig.sin(a) * dy;
            if (dot > bestDot) { bestDot = dot; best = a; }
        }
        return best;
    }

    private static long dxOf(Data d, int i) { return d.xs()[(i + 1) % d.xs().length] - d.xs()[i]; }
    private static long dyOf(Data d, int i) { return d.ys()[(i + 1) % d.ys().length] - d.ys()[i]; }
    private static long clamp(long v, long lo, long hi) { return v < lo ? lo : Math.min(v, hi); }
}
