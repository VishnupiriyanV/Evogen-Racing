#!/usr/bin/env python3
"""Turn a real circuit centreline (TUMFTM racetrack-database CSV, LGPL-3.0) into Evogen track data.

The output is a Java expression for evogen.common.game.race.Tracks: integer centreline points in a
y-up pixel world, four checkpoints, four start slots behind the line, the start heading as a binary
angle, and two DRS zones on the longest straights. Everything is computed here once, so the game
itself stays integer-only and identical on every machine.

Usage: tools/import_track.py Monza.csv --name Monza [--size 3400] [--half-width 36] [--step 110] [--check]
"""
import argparse
import csv
import math

MARGIN = 160          # px between the circuit's bounding box and the world edge
CP_RADIUS = 52        # px, as on the hand-made tracks
SLOT_BACK = (40, 80)  # px behind the line for grid rows 1 and 2
SLOT_SIDE = 16        # px either side of the centreline
WORLD_MAX = 4000      # remote cars are quantised to 1/8 px in an i16: keep x, y below 4095


def load(path):
    rows = [r for r in csv.reader(open(path)) if r and not r[0].lstrip().startswith("#")]
    return [(float(r[0]), float(r[1])) for r in rows]


def resample(pts, step):
    """Points every `step` units along the closed polyline."""
    closed = pts + [pts[0]]
    out, carry = [closed[0]], 0.0
    for (ax, ay), (bx, by) in zip(closed, closed[1:]):
        seg = math.hypot(bx - ax, by - ay)
        t = step - carry
        while t <= seg:
            out.append((ax + (bx - ax) * t / seg, ay + (by - ay) * t / seg))
            t += step
        carry = (carry + seg) % step
    if math.hypot(out[-1][0] - out[0][0], out[-1][1] - out[0][1]) < step * 0.5:
        out.pop()
    return out


def turn(pts, i):
    n = len(pts)
    ax, ay = pts[i - 1]
    bx, by = pts[i]
    cx, cy = pts[(i + 1) % n]
    a1, a2 = math.atan2(by - ay, bx - ax), math.atan2(cy - by, cx - bx)
    return abs((a2 - a1 + math.pi) % (2 * math.pi) - math.pi)


def drs_zones(pts, count=2, straight=0.06):
    """The `count` longest runs of nearly straight points, as raw segment index pairs (from, to)."""
    n = len(pts)
    flat = [turn(pts, i) < straight for i in range(n)]
    runs, i = [], 0
    start = next((k for k in range(n) if not flat[k]), 0)
    k = 0
    while k < n:
        idx = (start + k) % n
        if flat[idx]:
            j = k
            while j < n and flat[(start + j) % n]:
                j += 1
            runs.append((j - k, (start + k) % n))
            k = j
        else:
            k += 1
    runs.sort(reverse=True)
    zones = []
    for length, first in runs[:count]:
        if length < 3:
            continue
        zones.append((first, (first + max(2, int(length * 0.8))) % n))
    return zones


def min_clearance(pts, half_width):
    """Smallest distance between two points that are far apart along the lap (should stay > 2 * hw)."""
    n = len(pts)
    seg = [math.hypot(pts[(i + 1) % n][0] - pts[i][0], pts[(i + 1) % n][1] - pts[i][1]) for i in range(n)]
    lap = sum(seg)
    s = [0.0]
    for d in seg[:-1]:
        s.append(s[-1] + d)
    worst = (1e9, 0, 0)
    for i in range(n):
        for j in range(i + 1, n):
            along = abs(s[j] - s[i])
            if min(along, lap - along) < 6 * half_width:
                continue
            d = math.hypot(pts[i][0] - pts[j][0], pts[i][1] - pts[j][1])
            if d < worst[0]:
                worst = (d, i, j)
    return worst


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("csv")
    ap.add_argument("--name", required=True)
    ap.add_argument("--size", type=float, default=3400)
    ap.add_argument("--half-width", type=int, default=36)
    ap.add_argument("--step", type=float, default=110)
    ap.add_argument("--laps", type=int, default=3)
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()

    raw = load(a.csv)
    xs, ys = [p[0] for p in raw], [p[1] for p in raw]
    scale = a.size / max(max(xs) - min(xs), max(ys) - min(ys))
    world_w = int((max(xs) - min(xs)) * scale + 2 * MARGIN)
    world_h = int((max(ys) - min(ys)) * scale + 2 * MARGIN)
    assert world_w < WORLD_MAX and world_h < WORLD_MAX, (world_w, world_h)
    px = [((x - min(xs)) * scale + MARGIN, (y - min(ys)) * scale + MARGIN) for x, y in raw]
    pts = [(int(round(x)), int(round(y))) for x, y in resample(px, a.step)]
    n = len(pts)

    lap = sum(math.hypot(pts[(i + 1) % n][0] - pts[i][0], pts[(i + 1) % n][1] - pts[i][1]) for i in range(n))
    clearance = min_clearance(pts, a.half_width)
    if a.check:
        print(f"{a.name}: scale {scale:.2f} px/m, world {world_w}x{world_h}, {n} points, lap {lap:.0f} px, "
              f"closest non-adjacent centreline points {clearance[0]:.0f} px (need > {2 * a.half_width + 24})")
        return

    cps = [pts[0]] + [pts[int(n * q)] for q in (0.25, 0.5, 0.75)]
    hx, hy = pts[1][0] - pts[0][0], pts[1][1] - pts[0][1]
    hl = math.hypot(hx, hy)
    ux, uy = hx / hl, hy / hl
    nx, ny = -uy, ux
    slots = []
    for back in SLOT_BACK:
        for side in (1, -1):
            slots.append((round(pts[0][0] - ux * back + nx * side * SLOT_SIDE),
                          round(pts[0][1] - uy * back + ny * side * SLOT_SIDE)))
    heading = int(round(math.atan2(uy, ux) / (2 * math.pi) * 65536)) & 0xFFFF
    zones = drs_zones(pts)

    def arr(v):
        return "new int[]{" + ", ".join(str(int(x)) for x in v) + "}"

    print(f"    // {a.name}: real centreline from the TUMFTM racetrack-database (LGPL-3.0), {scale:.2f} px/m,")
    print(f"    // lap {lap:.0f} px; generated by tools/import_track.py, do not edit by hand.")
    print(f"    public static final Track {a.name.upper()} = grid(smooth(withRawDrs({arr(z[0] for z in zones)}, "
          f"{arr(z[1] for z in zones)}, new Track(\"{a.name}\", {world_w}, {world_h},")
    print("        " + arr(p[0] for p in pts) + ",")
    print("        " + arr(p[1] for p in pts) + ",")
    print(f"        {a.half_width},")
    print("        " + arr(c[0] for c in cps) + ",")
    print("        " + arr(c[1] for c in cps) + ",")
    print(f"        {CP_RADIUS},")
    print("        " + arr(s[0] for s in slots) + ",")
    print("        " + arr(s[1] for s in slots) + ",")
    print(f"        {heading}, {a.laps}))));")


if __name__ == "__main__":
    main()
