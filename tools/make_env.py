"""Generate the circuit environment (grandstands, pit garages, pit crew, sponsor boards, pit wall, marshal post,
bridge, podium) in Blender.

    blender --background --factory-startup --python tools/make_env.py [-- --preview out.png] [--save env.blend]

Writes assets/models/race/{<model>.obj, <model>.mtl}, env.png (a palette of flat colour blocks) and sponsors.png (the
sponsor artwork, rendered here from text in the project's own fonts). Every model is built in the game's OBJ space
(x right, y up, z towards the viewer) and converted to Blender's z-up space only to export, which maps it back.

Each model has at most three groups, one per material, because libGDX's ObjLoader gives a whole group its last
material: "palette" (env.png), "<model>_glow" (self-lit: Models.file makes *_glow emissive) and "sponsors". So a
grandstand full of people in a hundred colours is still three draw calls.

The first three replace tools/make_props.py's models in place, on the same one-unit footprints, so the game places
them as before:
  grandstand.obj    x -1..0, z 0..1, front (low) edge at z = 0, rising to the back, roof ~1.18 high
  garage.obj        x -1..0, z 0..1, open door facing -z, 0.70 high
  garageOffice.obj  x -1..0, z 0..1, glazed front facing -z, 0.85 high
  terrace.obj       x -1..0, z 0..1, open crowd terrace for the long banks behind the wall, 0.74 high (new)
New, in world units at the cars' scale (0.253 units a metre, a 1.8 m person is 0.46 high), for the placement step:
  crew.obj          groups crew_stop (a pit-stop crew round a car at the origin, nose to -z) and crew_idle
  boards.obj        groups board0..board7: a 2.4 x 0.6 sponsor hoarding per brand, readable from both sides
  pitwall.obj       x -1..1, the track side at z < 0: wall, debris fence, team stand with monitors and awning
  marshal.obj       a marshal post, base at the origin, the track at -z
  bridge.obj        a sponsor bridge over the track: towers at x = +-4.6, 2.6 clear, banners on both faces
  podium.obj        three steps and a sponsor backdrop, base at the origin, facing -z
Sponsors are invented brands. Text is never mirrored: a board's back face has its own quad and its own UVs.
Deterministic (seeded).
"""
import math
import os
import random
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "assets", "models", "race")
FONTS = os.path.join(ROOT, "assets", "fonts")

# ---- palette ----------------------------------------------------------------------------------------------------
PAL_TEX, PAL_CELL = 128, 16
PAL_COLS = PAL_TEX // PAL_CELL
COLOURS = {
    "concrete": (150, 153, 158), "concrete_dark": (104, 108, 114), "steel": (96, 102, 110), "steel_light": (170, 176, 184),
    "roof": (43, 47, 54), "graphite": (58, 63, 71), "dark": (27, 30, 35), "black": (14, 15, 17),
    "seat_blue": (40, 76, 128), "seat_grey": (135, 148, 164), "seat_red": (150, 34, 40), "seat_teal": (32, 120, 122),
    "skin1": (236, 196, 164), "skin2": (198, 148, 108), "skin3": (140, 96, 64), "skin4": (92, 62, 44),
    "shirt_white": (232, 232, 234), "shirt_red": (200, 40, 44), "shirt_orange": (238, 128, 30), "shirt_yellow": (240, 204, 48),
    "shirt_green": (40, 150, 80), "shirt_blue": (44, 96, 200), "shirt_navy": (28, 40, 80), "shirt_black": (30, 30, 34),
    "shirt_teal": (40, 170, 170), "shirt_purple": (110, 60, 160), "hair": (40, 30, 24), "cap_red": (190, 30, 36),
    "suit": (225, 24, 30), "suit_dark": (60, 20, 22), "helmet_white": (236, 236, 240), "visor": (30, 40, 60),
    "glove": (24, 24, 26), "epoxy": (176, 180, 186), "cabinet_red": (170, 30, 36), "cabinet_grey": (120, 126, 134),
    "screen": (60, 200, 255), "screen_dark": (16, 30, 44), "tyre": (24, 24, 26), "blanket": (204, 50, 40),
    "stripe_yellow": (240, 204, 48), "stripe_white": (236, 236, 238), "marshal_orange": (240, 110, 20),
    "flag_yellow": (250, 220, 30), "flag_blue": (40, 90, 220), "flag_green": (40, 170, 70), "flag_red": (220, 30, 30),
    "glass": (34, 49, 66), "glass_light": (110, 140, 168), "wood": (120, 88, 60), "gold": (212, 175, 55),
    "silver": (192, 196, 202), "bronze": (176, 112, 60), "podium": (30, 34, 42), "grass": (60, 120, 50),
    "fence": (84, 90, 98), "awning": (30, 32, 38),
}
BLOCK = {name: i for i, name in enumerate(COLOURS)}
assert len(COLOURS) <= PAL_COLS * PAL_COLS

SHIRTS = [k for k in COLOURS if k.startswith("shirt_")]
SKINS = ["skin1", "skin2", "skin3", "skin4"]
SEATS = ["seat_blue", "seat_grey", "seat_red", "seat_teal"]

# ---- sponsors: invented brands, one 512 x 128 cell each on a 1024 x 1024 atlas (2 columns, 8 rows) -------------------
ADS_TEX, AD_COLS, AD_ROWS = 1024, 2, 8
BRANDS = [  # text, sub-line, background, text colour, accent colour, font, emblem
    ("VELTRIX", "ENERGY DRINK", (12, 12, 14), (190, 250, 40), (190, 250, 40), "Orbitron-Black.ttf", "bolt"),
    ("HALCYON", "AIRWAYS", (18, 34, 86), (255, 255, 255), (250, 190, 40), "TitilliumWeb-Black.ttf", "ring"),
    ("KORVEX", "MOTOR OIL", (250, 204, 30), (200, 20, 30), (20, 20, 20), "Orbitron-Black.ttf", "chevrons"),
    ("LUMEN", "BANK", (245, 245, 247), (20, 44, 110), (40, 160, 220), "TitilliumWeb-Black.ttf", "bars"),
    ("ZEPHYRA", "CHRONOGRAPHS", (16, 60, 44), (226, 196, 110), (226, 196, 110), "TitilliumWeb-Bold.ttf", "ring"),
    ("STRATOS", "TELECOM", (80, 30, 140), (255, 255, 255), (60, 220, 255), "Orbitron-Black.ttf", "bars"),
    ("NOVA-9", "ENERGY", (240, 110, 20), (16, 16, 18), (255, 255, 255), "Orbitron-Black.ttf", "chevrons"),
    ("EVOGEN", "RACING", (14, 18, 26), (60, 220, 230), (255, 255, 255), "Orbitron-Black.ttf", "bolt"),
]
assert len(BRANDS) == AD_COLS * AD_ROWS // 2   # 8 brands; the other 8 cells hold the same brands in reverse colours


def ad_cell(i):
    """UV rectangle (u0, v0, u1, v1) of atlas cell i (0..15), inset half a texel."""
    col, row = i % AD_COLS, i // AD_COLS
    w, h = 1.0 / AD_COLS, 1.0 / AD_ROWS
    e = 0.5 / ADS_TEX
    return col * w + e, 1.0 - (row + 1) * h + e, (col + 1) * w - e, 1.0 - row * h - e


# ---- building blocks, in OBJ space (x, y up, z) ---------------------------------------------------------------------
def to_blender(p):
    return Vector((p[0], -p[2], p[1]))


def pal_uv(colour):
    i = BLOCK[colour]
    return ((i % PAL_COLS) + 0.5) * PAL_CELL / PAL_TEX, 1.0 - ((i // PAL_COLS) + 0.5) * PAL_CELL / PAL_TEX


class Model:
    """One OBJ: a bmesh per material kind ("palette", "glow", "sponsors"), or per named group when groups are used."""

    def __init__(self, name):
        self.name = name
        self.parts = {}   # (group, kind) -> bmesh
        self.group = name
        self.xf = Matrix.Identity(4)

    def bm(self, kind):
        key = (self.group, kind)
        if key not in self.parts:
            b = bmesh.new()
            b.loops.layers.uv.new("UVMap")
            self.parts[key] = b
        return self.parts[key]

    def face(self, kind, pts, uvs):
        """A polygon wound counter-clockwise seen from its front."""
        b = self.bm(kind)
        uv = b.loops.layers.uv.active
        vs = [b.verts.new(to_blender(self.xf @ Vector(p))) for p in pts]
        f = b.faces.new(vs)
        for loop, t in zip(f.loops, uvs):
            loop[uv].uv = t
        return f

    def box(self, colour, x0, y0, z0, x1, y1, z1, kind="palette", skip=()):
        """An axis-aligned box (before this model's current transform); skip names faces to leave out."""
        uv = pal_uv(colour) if kind == "palette" else (0.5, 0.5)
        c = [(x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0), (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)]
        faces = {"front": (0, 3, 2, 1), "back": (4, 5, 6, 7), "left": (0, 4, 7, 3), "right": (1, 2, 6, 5),
                 "top": (3, 7, 6, 2), "bottom": (0, 1, 5, 4)}
        for name, idx in faces.items():
            if name in skip:
                continue
            self.face(kind, [c[i] for i in idx], [uv] * 4)

    def cbox(self, colour, cx, cy, cz, sx, sy, sz, kind="palette", skip=()):
        self.box(colour, cx - sx / 2, cy - sy / 2, cz - sz / 2, cx + sx / 2, cy + sy / 2, cz + sz / 2, kind, skip)

    def cyl(self, colour, cx, cy, cz, r, length, axis="y", n=12, kind="palette", caps=True):
        uv = pal_uv(colour) if kind == "palette" else (0.5, 0.5)

        def p(a, t):
            u, v = r * math.cos(a), r * math.sin(a)
            if axis == "y":
                return (cx + u, cy + t, cz - v)
            if axis == "x":
                return (cx + t, cy + u, cz + v)
            return (cx + u, cy + v, cz + t)
        h = length / 2
        for k in range(n):
            a0, a1 = 2 * math.pi * k / n, 2 * math.pi * (k + 1) / n
            self.face(kind, [p(a0, -h), p(a1, -h), p(a1, h), p(a0, h)], [uv] * 4)
        if caps:
            self.face(kind, [p(2 * math.pi * k / n, h) for k in range(n)], [uv] * n)
            self.face(kind, [p(2 * math.pi * k / n, -h) for k in reversed(range(n))], [uv] * n)

    def panel(self, cell, cx, cy, cz, width, height, normal):
        """A sponsor panel facing `normal` (one of +-x, +-z), text the right way round for a viewer in front."""
        nx, nz = normal
        rx, rz = nz, -nx    # the viewer's right: (-normal) x up
        hw, hh = width / 2, height / 2
        u0, v0, u1, v1 = ad_cell(cell)
        pts = [(cx - rx * hw, cy - hh, cz - rz * hw), (cx + rx * hw, cy - hh, cz + rz * hw),
               (cx + rx * hw, cy + hh, cz + rz * hw), (cx - rx * hw, cy + hh, cz - rz * hw)]
        self.face("sponsors", pts, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)])

    def push(self, m):
        prev = self.xf
        self.xf = self.xf @ m
        return prev


def T(x, y, z):
    return Matrix.Translation((x, y, z))


def RY(deg):
    return Matrix.Rotation(math.radians(deg), 4, "Y")


def RX(deg):
    return Matrix.Rotation(math.radians(deg), 4, "X")


def RZ(deg):
    return Matrix.Rotation(math.radians(deg), 4, "Z")


# ---- people ------------------------------------------------------------------------------------------------------
def seated_fan(m, rng, x, y, z, s, cheap=False):
    """A spectator on a seat at (x, y, z) facing -z; s = height scale. Some stand, some wave. cheap: no legs and no
    faces the stand hides (bottoms, backs), for the long terraces."""
    shirt, skin = rng.choice(SHIRTS), rng.choice(SKINS)
    standing = rng.random() < 0.18
    hip = y + (0.05 if standing else 0.0) * s
    hide = ("bottom", "back") if cheap else ()
    if not cheap:
        m.cbox("shirt_navy" if rng.random() < 0.5 else "shirt_black", x, hip + 0.012 * s, z - 0.012 * s, 0.034 * s, 0.024 * s, 0.05 * s)
    m.cbox(shirt, x, hip + 0.05 * s, z + 0.004 * s, 0.036 * s, 0.056 * s, 0.022 * s, skip=hide)
    m.cbox(skin, x, hip + 0.092 * s, z + 0.002 * s, 0.022 * s, 0.026 * s, 0.022 * s, skip=hide)
    if rng.random() < 0.3:
        m.cbox("cap_red" if rng.random() < 0.5 else rng.choice(SHIRTS), x, hip + 0.107 * s, z - 0.002 * s, 0.024 * s, 0.008 * s, 0.028 * s,
               skip=hide)
    else:
        m.cbox("hair", x, hip + 0.104 * s, z + 0.004 * s, 0.023 * s, 0.008 * s, 0.020 * s, skip=hide)
    if rng.random() < 0.15:   # arms up
        for side in (-1, 1):
            m.cbox(shirt, x + side * 0.022 * s, hip + 0.10 * s, z, 0.010 * s, 0.05 * s, 0.010 * s, skip=hide)


# pose: hip height, torso lean forward (deg), legs [(thigh, shin) left, right] in deg forward, arms (left, right) in
# deg forward from hanging. Thigh 0.11, shin 0.10, boot 0.01, so a standing hip is 0.22 (a 1.8 m person is 0.46).
POSES = {
    "stand": (0.22, 4, [(0, 0), (0, 0)], (8, 8)),
    "work": (0.22, 10, [(0, 0), (0, 0)], (60, 60)),
    "lollipop": (0.22, 2, [(0, 0), (0, 0)], (10, 95)),
    "crouch": (0.148, 38, [(70, -70), (70, -70)], (70, 70)),
    "kneel": (0.13, 24, [(0, -90), (75, -75)], (65, 65)),
}
THIGH, SHIN = 0.11, 0.10


def person(m, suit, x, z, yaw, pose="stand", helmet=True, s=1.0):
    """A crew member, feet at (x, 0, z), facing -z turned by yaw degrees, built as a jointed figure (hips, torso,
    head on the torso, arms from the shoulders, thighs and shins), so a crouching or kneeling body stays together."""
    hip, lean, legs, arms = POSES[pose]
    prev = m.xf
    base = prev @ T(x, 0, z) @ RY(yaw) @ Matrix.Diagonal((s, s, s, 1))
    for side, (thigh, shin) in zip((-1, 1), legs):
        m.xf = base @ T(side * 0.026, hip, 0) @ RX(thigh)
        m.cbox(suit, 0, -THIGH / 2, 0, 0.038, THIGH + 0.02, 0.045)
        m.xf = m.xf @ T(0, -THIGH, 0) @ RX(shin)
        m.cbox(suit, 0, -SHIN / 2, 0, 0.034, SHIN, 0.04)
        m.cbox("glove", 0, -SHIN - 0.005, -0.012, 0.038, 0.02, 0.065)    # boot
    torso = base @ T(0, hip, 0) @ RX(-lean)
    m.xf = torso
    m.cbox(suit, 0, 0.012, 0, 0.09, 0.04, 0.05)                         # pelvis
    m.cbox(suit, 0, 0.09, 0, 0.10, 0.14, 0.056)                         # chest
    if helmet:
        m.cbox("helmet_white", 0, 0.205, -0.002, 0.058, 0.066, 0.064)
        m.cbox("visor", 0, 0.208, -0.035, 0.048, 0.02, 0.004)
    else:
        m.cbox("skin2", 0, 0.195, 0, 0.046, 0.054, 0.048)
        m.cbox("suit_dark", 0, 0.226, 0, 0.05, 0.014, 0.05)              # team cap
        m.cbox("suit_dark", 0, 0.222, -0.03, 0.044, 0.006, 0.02)          # peak
        for side in (-1, 1):
            m.cbox("black", side * 0.027, 0.195, 0, 0.01, 0.028, 0.02)    # headset
    for side, arm in zip((-1, 1), arms):
        m.xf = torso @ T(side * 0.063, 0.145, 0) @ RX(arm)
        m.cbox(suit, 0, -0.065, 0, 0.028, 0.13, 0.03)
        m.cbox("glove", 0, -0.14, 0, 0.03, 0.03, 0.03)
        if pose == "lollipop" and side == 1:   # the pole carries on from the hand, the sign faces the car
            m.cbox("steel_light", 0, -0.40, 0, 0.012, 0.50, 0.012)
            m.cyl("flag_red", 0, -0.66, 0, 0.06, 0.008, axis="y", n=14)
    m.xf = prev


# ---- the models ------------------------------------------------------------------------------------------------
def grandstand():
    """A covered grandstand module: ad-lined front wall, seven tiers of seats and fans, an aisle at the -x end,
    steel columns and roof trusses, a sponsor fascia along the roof's front edge with a light strip under it."""
    m = Model("grandstand")
    rng = random.Random(7)
    x0, x1, aisle = -1.0, 0.0, 0.07
    # front wall with two ad panels facing the track
    m.box("concrete", x0, 0.0, 0.0, x1, 0.24, 0.07, skip=("bottom",))
    m.box("concrete_dark", x0, 0.24, -0.005, x1, 0.255, 0.075, skip=("bottom",))
    for k in range(2):
        m.panel(2 * rng.randrange(8) + rng.randrange(2), x0 + 0.25 + 0.5 * k, 0.12, -0.002, 0.46, 0.115, (0, -1))
    steps, z, y = 7, 0.07, 0.24
    dz, dy = (0.84 - 0.07) / steps, (0.70 - 0.24) / steps
    section = rng.choice(SEATS)
    for k in range(steps):
        m.box("concrete", x0, 0.0, z, x1, y + dy, z + dz, skip=("bottom", "left", "right") if k else ("bottom",))
        m.box("concrete_dark", x0, y + dy, z - 0.003, x1, y + dy + 0.004, z + 0.006, skip=("bottom",))   # tread nosing
        # the aisle: steps at the -x end, two per tier, with a handrail
        m.box("concrete_dark", x0, y + dy, z, x0 + aisle, y + dy + dy / 2, z + dz / 2, skip=("bottom",))
        # seats and fans
        n = 13
        for j in range(n):
            sx = x0 + aisle + 0.02 + (x1 - x0 - aisle - 0.04) * (j + 0.5) / n
            m.box(section if (j + k) % 9 else "seat_grey", sx - 0.026, y + dy, z + dz * 0.25, sx + 0.026, y + dy + 0.03, z + dz * 0.75,
                  skip=("bottom",))
            m.box(section if (j + k) % 9 else "seat_grey", sx - 0.026, y + dy + 0.03, z + dz * 0.66, sx + 0.026, y + dy + 0.075, z + dz * 0.75,
                  skip=("bottom",))
            if rng.random() < 0.82:
                seated_fan(m, rng, sx + rng.uniform(-0.004, 0.004), y + dy + 0.03, z + dz * 0.5, 1.0)
        z, y = z + dz, y + dy
    m.box("steel_light", x0 + aisle - 0.006, 0.30, 0.10, x0 + aisle, 0.31, 0.84)   # rough handrail line
    # side partitions stepping with the tiers, so neighbouring modules read as one stand cut into sections
    z, y = 0.07, 0.24
    for k in range(steps):
        for xa, xb in ((x0, x0 + 0.012), (x1 - 0.012, x1)):
            m.box("concrete_dark", xa, y + dy, z, xb, y + dy + 0.12, z + dz, skip=("bottom",))
        z, y = z + dz, y + dy
    # back wall, columns, trusses and the roof
    m.box("concrete", x0, 0.0, 0.84, x1, 0.82, 0.92, skip=("bottom",))
    for cx in (-0.95, -0.5, -0.05):
        m.box("steel", cx - 0.016, 0.82, 0.86, cx + 0.016, 1.20, 0.90)
        # a cantilever truss from the column out to the front edge: top chord, bottom chord, diagonals
        m.box("steel", cx - 0.008, 1.165, 0.10, cx + 0.008, 1.185, 0.90)
        m.box("steel", cx - 0.008, 1.06, 0.55, cx + 0.008, 1.075, 0.90)
        for a, b in ((0.90, 0.70), (0.70, 0.50), (0.50, 0.30)):
            yb = 1.07 if a > 0.55 else 1.12
            m.xf = T(cx, (yb + 1.17) / 2, (a + b) / 2) @ RX(math.degrees(math.atan2(1.17 - yb, a - b)))
            m.cbox("steel", 0, 0, 0, 0.012, 0.012, math.hypot(1.17 - yb, a - b))
        m.xf = Matrix.Identity(4)
    m.box("roof", -1.01, 1.185, 0.08, 0.01, 1.205, 0.96)
    # the fascia: a sponsor band along the roof's front edge facing the track, a light strip under it
    m.box("dark", -1.01, 1.10, 0.06, 0.01, 1.215, 0.08, skip=("back",))
    for k in range(2):
        m.panel(2 * rng.randrange(8), -0.75 + 0.5 * k, 1.157, 0.058, 0.40, 0.10, (0, -1))
    m.box("dark", -0.99, 1.085, 0.085, -0.01, 1.10, 0.10, kind="glow", skip=("top",))
    return m


def terrace(seed=19):
    """An open terrace module for the long crowd banks (no roof): six tiers of seated fans behind the circuit wall,
    sponsor hoardings and a light strip along the top, a closed back and stepped sides. Walls reach below the ground
    (to y = -0.15) so a module on a slope never shows a gap under it. x -1..0, z 0..1, the track at -z."""
    m = Model("terrace")
    rng = random.Random(seed)
    x0, x1, base = -1.0, 0.0, -0.15
    steps, z, y = 6, 0.04, 0.10
    dz, dy = (0.86 - 0.04) / steps, (0.52 - 0.10) / steps
    m.box("concrete", x0, base, 0.0, x1, 0.10, 0.04, skip=("bottom",))
    section = rng.choice(SEATS)
    for k in range(steps):
        m.box("concrete", x0, base, z, x1, y + dy, z + dz, skip=("bottom", "left", "right"))
        m.box("concrete_dark", x0, y + dy, z - 0.003, x1, y + dy + 0.004, z + 0.006, skip=("bottom",))
        for xa, xb in ((x0, x0 + 0.012), (x1 - 0.012, x1)):   # stepped side walls
            m.box("concrete_dark", xa, base, z, xb, y + dy + 0.10, z + dz, skip=("bottom",))
        n = 12
        for j in range(n):
            sx = x0 + 0.03 + (x1 - x0 - 0.06) * (j + 0.5) / n
            m.box(section if (j + k) % 7 else "seat_grey", sx - 0.028, y + dy, z + dz * 0.62, sx + 0.028, y + dy + 0.07, z + dz * 0.74,
                  skip=("bottom", "back"))
            if rng.random() < 0.85:
                seated_fan(m, rng, sx + rng.uniform(-0.005, 0.005), y + dy + 0.03, z + dz * 0.45, 1.0, cheap=True)
        z, y = z + dz, y + dy
    # the back: a wall down to below the ground, hoardings on top facing the track, a light strip under them
    m.box("concrete", x0, base, 0.86, x1, 0.58, 0.92, skip=("bottom",))
    m.box("dark", x0, 0.58, 0.86, x1, 0.74, 0.90, skip=("bottom",))
    for k in range(2):
        m.panel(2 * rng.randrange(8), -0.75 + 0.5 * k, 0.66, 0.858, 0.46, 0.115, (0, -1))
    m.box("dark", x0 + 0.01, 0.575, 0.84, x1 - 0.01, 0.585, 0.86, kind="glow")
    return m


def garage():
    """A pit garage: team fascia with a sponsor panel and light strip over the door, epoxy floor, tool cabinets and a
    monitor wall at the back, tyre stacks under blankets, ceiling light panels, a data gantry over the car."""
    m = Model("garage")
    rng = random.Random(11)
    h, door = 0.70, 0.52
    m.box("graphite", -1.0, 0.0, 0.96, 0.0, h, 1.0, skip=("bottom",))                     # back wall
    m.box("cabinet_grey", -0.97, 0.0, 0.955, -0.03, h - 0.06, 0.96, skip=("bottom", "back"))   # lit back wall inside
    for xa, xb in ((-1.0, -0.97), (-0.03, 0.0)):
        m.box("graphite", xa, 0.0, 0.0, xb, h, 0.96, skip=("bottom",))
        # team graphics on the inner side walls
        inner = xb if xa < -0.5 else xa
        m.box("suit", inner - 0.001, 0.18, 0.25, inner + 0.001, 0.30, 0.85)
    m.box("graphite", -1.0, h - 0.06, -0.10, 0.0, h, 0.96, skip=("bottom",))              # roof slab, overhanging
    m.box("cabinet_grey", -0.97, h - 0.061, 0.0, -0.03, h - 0.06, 0.96, skip=("top",))   # ceiling
    m.box("epoxy", -0.97, 0.0, 0.0, -0.03, 0.004, 0.955, skip=("bottom",))              # floor
    m.box("stripe_yellow", -0.97, 0.004, 0.02, -0.03, 0.005, 0.035, skip=("bottom",))   # door line
    # the fascia over the door: dark band, sponsor panel, light strip
    m.box("dark", -0.97, door, -0.03, -0.03, h - 0.06, 0.0, skip=("top",))
    m.panel(2 * 7, -0.5, (door + h - 0.06) / 2 + 0.006, -0.032, 0.36, 0.09, (0, -1))
    m.box("dark", -0.95, door + 0.008, -0.04, -0.05, door + 0.018, -0.03, kind="glow")
    # back wall: tool cabinets and a monitor wall
    for k in range(6):
        cx = -0.88 + k * 0.15
        m.box("cabinet_red" if k % 2 == 0 else "cabinet_grey", cx - 0.06, 0.0, 0.86, cx + 0.06, 0.16, 0.955, skip=("bottom",))
        m.box("steel_light", cx - 0.05, 0.13, 0.858, cx + 0.05, 0.135, 0.86)
    for k in range(4):
        cx = -0.80 + k * 0.20
        m.box("black", cx - 0.085, 0.27, 0.94, cx + 0.085, 0.38, 0.955)
        m.box("screen" if k % 2 == 0 else "screen_dark", cx - 0.078, 0.277, 0.9395, cx + 0.078, 0.373, 0.94)
    # tyre sets in blankets on stands along one side wall, bare stacks on the other
    for k in range(3):
        cz = 0.30 + k * 0.17
        for j in range(4):
            m.cyl("blanket", -0.90, 0.03 + j * 0.032, cz, 0.044, 0.03, n=12)
        m.cyl("tyre", -0.10, 0.015, cz, 0.044, 0.03, n=12)
        m.cyl("tyre", -0.10, 0.047, cz, 0.044, 0.03, n=12)
        m.cyl("stripe_yellow" if k == 0 else "stripe_white", -0.10, 0.063, cz, 0.032, 0.002, n=12, caps=True)
    # a data gantry hanging over the car: a beam with screens and a lit underside
    m.box("steel", -0.85, h - 0.14, 0.45, -0.15, h - 0.11, 0.50)
    for k in range(3):
        m.box("black", -0.75 + k * 0.25 - 0.06, h - 0.22, 0.44, -0.75 + k * 0.25 + 0.06, h - 0.14, 0.45)
        m.box("screen", -0.75 + k * 0.25 - 0.055, h - 0.215, 0.4395, -0.75 + k * 0.25 + 0.055, h - 0.145, 0.44)
    for cz in (0.25, 0.65):
        m.box("dark", -0.80, h - 0.075, cz, -0.20, h - 0.061, cz + 0.10, kind="glow", skip=("top",))
    return m


def garage_office():
    """The pit building's end block: glazed ground floor, a sponsor band, the lit race-control room above with
    mullions, a rooftop terrace with a railing and plant units."""
    m = Model("garageOffice")
    h = 0.85
    m.box("graphite", -1.0, 0.0, 0.06, 0.0, h, 1.0, skip=("bottom",))
    m.box("glass", -0.96, 0.02, 0.03, -0.04, 0.34, 0.06, skip=("bottom", "back"))
    for mx in (-0.75, -0.5, -0.25):
        m.box("steel", mx - 0.008, 0.02, 0.025, mx + 0.008, 0.34, 0.031, skip=("bottom", "back"))
    m.box("dark", -1.0, 0.34, 0.0, 0.0, 0.46, 0.06, skip=("bottom", "back"))
    m.panel(2 * 1, -0.5, 0.40, -0.002, 0.44, 0.11, (0, -1))
    m.box("dark", -0.96, 0.48, 0.035, -0.04, 0.78, 0.06, kind="glow", skip=("bottom", "back"))   # lit control room
    for mx in (-0.80, -0.6, -0.4, -0.2):
        m.box("dark", mx - 0.008, 0.48, 0.028, mx + 0.008, 0.78, 0.034, skip=("bottom", "back"))
    m.box("dark", -1.02, 0.78, -0.03, 0.02, 0.80, 0.06)                                  # canopy over the window
    m.box("dark", -1.03, h, -0.04, 0.03, h + 0.03, 1.02)                                  # roof slab
    for k in range(11):                                                                    # terrace railing
        x = -1.0 + k * 0.1
        m.box("steel_light", x - 0.004, h + 0.03, -0.02, x + 0.004, h + 0.10, -0.012)
    m.box("steel_light", -1.0, h + 0.095, -0.022, 0.0, h + 0.105, -0.01)
    m.box("cabinet_grey", -0.85, h + 0.03, 0.55, -0.60, h + 0.13, 0.85)                   # plant units
    m.box("cabinet_grey", -0.45, h + 0.03, 0.60, -0.25, h + 0.11, 0.85)
    m.cyl("steel", -0.15, h + 0.20, 0.8, 0.006, 0.34, n=6)                                # antenna mast
    return m


def crew():
    """crew_stop: a 20-strong pit-stop crew round a car at the origin (nose to -z): a front and rear jack, three per
    wheel (gun, off, on), a lollipop at the front, stabilisers at the sidepods. crew_idle: three engineers on headsets."""
    m = Model("crew")
    m.group = "crew_stop"
    wheels = [(0.40, -0.47), (-0.40, -0.47), (0.40, 0.42), (-0.40, 0.42)]   # car model wheels x 0.2, y 0.45/-0.40, x1.05
    for wx, wz in wheels:
        side = 1 if wx > 0 else -1
        person(m, "suit", wx + side * 0.08, wz, -90 * side, pose="kneel")            # wheel gun
        person(m, "suit", wx + side * 0.16, wz - 0.13, -60 * side, pose="crouch")    # tyre off
        person(m, "suit", wx + side * 0.16, wz + 0.13, -120 * side, pose="crouch")   # tyre on
        m.cyl("tyre", wx + side * 0.24, 0.046, wz + 0.24, 0.046, 0.045, axis="x", n=14)   # the new tyre waiting
    person(m, "suit", 0.0, -1.0, 180, pose="crouch")      # front jack
    m.box("steel", -0.012, 0.0, -0.95, 0.012, 0.03, -0.75)
    person(m, "suit", 0.0, 0.95, 0, pose="crouch")        # rear jack
    m.box("steel", -0.012, 0.0, 0.72, 0.012, 0.03, 0.92)
    for side in (-1, 1):
        person(m, "suit", side * 0.30, 0.0, -90 * side, pose="crouch")   # stabilisers
    person(m, "suit", -0.48, -0.85, 140, pose="lollipop")   # lollipop
    m.group = "crew_idle"
    for k, yaw in enumerate((10, -20, 160)):
        person(m, "suit_dark", -0.25 + k * 0.25, 0.0, yaw, helmet=False)
    return m


def boards():
    """board0..board7: a free-standing hoarding per brand, 2.4 x 0.6 on a steel frame; both faces print the brand
    the right way round (the back in the brand's reverse colours)."""
    m = Model("boards")
    for b in range(8):
        m.group = "board%d" % b
        m.box("steel", -1.22, 0.0, -0.03, 1.22, 0.06, 0.03, skip=("bottom",))
        for x in (-1.15, 0.0, 1.15):   # posts inside the panel's thickness, so none crosses the lettering
            m.box("steel", x - 0.02, 0.0, -0.008, x + 0.02, 0.76, 0.008, skip=("bottom",))
        m.box("dark", -1.22, 0.14, -0.012, 1.22, 0.76, 0.012)
        m.panel(2 * b, 0.0, 0.45, -0.013, 2.4, 0.6, (0, -1))
        m.panel(2 * b + 1, 0.0, 0.45, 0.013, 2.4, 0.6, (0, 1))
    return m


def pitwall():
    """Two units of pit wall: the concrete wall (track at -z), a debris fence on it, and on the pit-lane side a team
    stand: a desk with monitors under an awning that carries sponsor panels facing both ways, engineers on stools."""
    m = Model("pitwall")
    rng = random.Random(5)
    m.box("concrete", -1.0, 0.0, -0.06, 1.0, 0.26, 0.06, skip=("bottom",))
    m.box("stripe_white", -1.0, 0.0, -0.061, 1.0, 0.05, -0.06)
    for k in range(9):                                     # fence posts and wires
        x = -1.0 + k * 0.25
        m.box("fence", x - 0.008, 0.26, -0.008, x + 0.008, 0.80, 0.008)
    for y in (0.36, 0.48, 0.60, 0.72, 0.795):
        m.box("fence", -1.0, y - 0.003, -0.002, 1.0, y + 0.003, 0.002)
    # the stand on the lane side
    m.box("steel", -0.7, 0.0, 0.07, 0.7, 0.20, 0.30, skip=("bottom",))              # desk
    m.box("dark", -0.72, 0.20, 0.06, 0.72, 0.215, 0.32)                            # desk top
    for k in range(6):
        cx = -0.55 + k * 0.22
        m.push(T(cx, 0.27, 0.12) @ RX(-12))
        m.cbox("black", 0, 0, 0, 0.16, 0.10, 0.012)
        m.cbox("screen" if k % 3 else "screen_dark", 0, 0, 0.0065, 0.15, 0.09, 0.001)
        m.xf = Matrix.Identity(4)
        m.cyl("steel", cx, 0.09, 0.42, 0.006, 0.18, n=6)                        # stool
        m.cbox("dark", cx, 0.185, 0.42, 0.07, 0.015, 0.07)
        if rng.random() < 0.75:
            person(m, "suit_dark", cx, 0.42, rng.uniform(-12, 12), pose="work", helmet=False, s=0.9)
    for x in (-0.7, 0.7):
        m.box("steel", x - 0.015, 0.0, 0.42, x + 0.015, 0.80, 0.45)
    m.box("awning", -0.78, 0.80, 0.0, 0.78, 0.83, 0.52)
    m.box("dark", -0.78, 0.83, 0.0, 0.78, 0.95, 0.02)
    m.panel(2 * 3, 0.0, 0.89, -0.002, 0.46, 0.115, (0, -1))
    m.box("dark", -0.78, 0.83, 0.50, 0.78, 0.95, 0.52)
    m.panel(2 * 3 + 1, 0.0, 0.89, 0.522, 0.46, 0.115, (0, 1))
    m.box("dark", -0.72, 0.785, 0.10, 0.72, 0.80, 0.14, kind="glow", skip=("top",))
    return m


def marshal():
    """A marshal post: a raised booth with a roof and a flag rack, an orange-suited marshal at the rail."""
    m = Model("marshal")
    m.box("concrete", -0.35, 0.0, -0.25, 0.35, 0.12, 0.25, skip=("bottom",))
    m.box("marshal_orange", -0.30, 0.12, -0.20, 0.30, 0.135, 0.20)
    for x in (-0.30, 0.30):
        for z in (-0.20, 0.20):
            m.box("steel", x - 0.012, 0.12, z - 0.012, x + 0.012, 0.78, z + 0.012)
    m.box("roof", -0.36, 0.78, -0.26, 0.36, 0.80, 0.26)
    m.box("marshal_orange", -0.36, 0.72, -0.26, 0.36, 0.78, -0.24)
    m.box("steel_light", -0.30, 0.38, -0.205, 0.30, 0.395, -0.19)                    # rail
    m.box("cabinet_grey", 0.10, 0.135, 0.05, 0.28, 0.35, 0.18)                     # flag locker
    for k, c in enumerate(("flag_yellow", "flag_blue", "flag_green", "flag_red", "stripe_white")):
        m.cyl("steel_light", 0.12 + k * 0.035, 0.42, 0.10, 0.004, 0.18, n=5)
        m.cbox(c, 0.12 + k * 0.035 + 0.03, 0.47, 0.10, 0.05, 0.05, 0.003)
    m.push(T(0, 0.135, 0))
    person(m, "marshal_orange", -0.08, -0.06, 0, helmet=False)
    m.xf = Matrix.Identity(4)
    m.panel(2 * 6, 0.0, 0.06, -0.252, 0.48, 0.10, (0, -1))
    return m


def bridge():
    """A sponsor bridge over the track: lattice towers at x = +-4.6, a box deck 2.6 clear with sponsor banners on both
    faces (three a side), a light strip under each edge."""
    m = Model("bridge")
    span, clear, deck = 4.6, 2.6, 0.7
    for side in (-1, 1):
        x = side * span
        for dx in (-0.18, 0.18):
            for dz in (-0.18, 0.18):
                m.box("steel", x + dx - 0.03, 0.0, dz - 0.03, x + dx + 0.03, clear + deck, dz + 0.03)
        for y in (0.5, 1.1, 1.7, 2.3):
            m.box("steel", x - 0.21, y, -0.21, x + 0.21, y + 0.04, 0.21)
        m.box("concrete", x - 0.3, 0.0, -0.3, x + 0.3, 0.12, 0.3, skip=("bottom",))
    m.box("dark", -span - 0.25, clear, -0.25, span + 0.25, clear + deck, 0.25)
    for k in range(3):
        x = (k - 1) * 2.9
        cell = 2 * [0, 7, 4][k]
        m.panel(cell, x, clear + deck / 2, -0.252, 2.6, 0.65, (0, -1))
        m.panel(cell + 1, x, clear + deck / 2, 0.252, 2.6, 0.65, (0, 1))
    for z in (-0.26, 0.26):
        m.box("dark", -span, clear - 0.02, z - 0.01, span, clear, z + 0.01, kind="glow")
    return m


def podium():
    """Three steps (2nd, 1st, 3rd from the viewer's left) with gold, silver and bronze fronts, and a sponsor backdrop."""
    m = Model("podium")
    for x, hgt, c in ((-0.55, 0.22, "silver"), (0.0, 0.32, "gold"), (0.55, 0.14, "bronze")):
        m.box("podium", x - 0.27, 0.0, -0.25, x + 0.27, hgt, 0.25, skip=("bottom",))
        m.box(c, x - 0.27, hgt - 0.03, -0.252, x + 0.27, hgt, -0.25)
    m.box("dark", -1.0, 0.0, 0.32, 1.0, 1.25, 0.38, skip=("bottom",))
    for row in range(2):
        for col in range(3):
            m.panel(2 * ((row * 3 + col) % 8), -0.64 + col * 0.64, 0.50 + row * 0.42, 0.318, 0.60, 0.15, (0, -1))
    m.box("dark", -0.98, 1.20, 0.30, 0.98, 1.22, 0.32, kind="glow")
    return m


MODELS = [grandstand, terrace, garage, garage_office, crew, boards, pitwall, marshal, bridge, podium]


# ---- textures ---------------------------------------------------------------------------------------------------
def make_palette(path):
    img = bpy.data.images.new("env", PAL_TEX, PAL_TEX, alpha=True)
    px = [0.0] * (PAL_TEX * PAL_TEX * 4)
    for name, (r, g, b) in COLOURS.items():
        i = BLOCK[name]
        cx, cy = (i % PAL_COLS) * PAL_CELL, PAL_TEX - ((i // PAL_COLS) + 1) * PAL_CELL
        for y in range(cy, cy + PAL_CELL):
            for x in range(cx, cx + PAL_CELL):
                k = (y * PAL_TEX + x) * 4
                px[k:k + 4] = [r / 255.0, g / 255.0, b / 255.0, 1.0]
    img.pixels = px
    img.filepath_raw = path
    img.file_format = "PNG"
    img.save()


def srgb(c):
    """8-bit sRGB to the linear value Blender's materials take, so the render gives the colour back exactly."""
    def ch(v):
        v /= 255.0
        return v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4
    return (ch(c[0]), ch(c[1]), ch(c[2]), 1.0)


def make_sponsors(path):
    """Renders the atlas in its own scene: per cell a background plane, the brand in its font, a sub-line and an
    emblem, flat-lit with an orthographic camera. Odd cells are the same brand in reverse colours (board backs)."""
    scene = bpy.data.scenes.new("sponsors")
    cell_w, cell_h = 4.0, 1.0
    mats = {}

    def mat(c):
        if c not in mats:
            mm = bpy.data.materials.new("ad%d_%d_%d" % c)
            mm.diffuse_color = srgb(c)
            mats[c] = mm
        return mats[c]

    def add(ob, c):
        ob.data.materials.append(mat(c))
        scene.collection.objects.link(ob)

    def plane(name, x, y, w, h, z, c, rot=0.0):
        me = bpy.data.meshes.new(name)
        bm = bmesh.new()
        vs = [bm.verts.new((-w / 2, -h / 2, 0)), bm.verts.new((w / 2, -h / 2, 0)), bm.verts.new((w / 2, h / 2, 0)),
              bm.verts.new((-w / 2, h / 2, 0))]
        bm.faces.new(vs)
        bm.to_mesh(me)
        bm.free()
        ob = bpy.data.objects.new(name, me)
        ob.location = (x, y, z)
        ob.rotation_euler = (0, 0, rot)
        add(ob, c)

    def text(name, body, font, size, x, y, c, spacing=1.0):
        cu = bpy.data.curves.new(name, "FONT")
        cu.body = body
        cu.font = bpy.data.fonts.load(os.path.join(FONTS, font), check_existing=True)
        cu.size = size
        cu.align_x, cu.align_y = "CENTER", "CENTER"
        cu.space_character = spacing
        ob = bpy.data.objects.new(name, cu)
        ob.location = (x, y, 0.02)
        add(ob, c)
        return ob

    for i in range(AD_COLS * AD_ROWS):
        b = i // 2
        name, sub, bg, fg, accent, font, emblem = BRANDS[b]
        if i % 2:
            bg, fg = fg, bg
            accent = fg
        col, row = i % AD_COLS, i // AD_COLS
        cx, cy = (col + 0.5) * cell_w, (AD_ROWS - row - 0.5) * cell_h
        plane("bg%d" % i, cx, cy, cell_w, cell_h, 0.0, bg)
        ex = cx - cell_w / 2 + 0.55
        if emblem == "bolt":
            for k, (dx, dy) in enumerate(((0.0, 0.18), (0.1, -0.18))):
                plane("e%d_%d" % (i, k), ex + dx, cy + dy, 0.16, 0.42, 0.01, accent, rot=-0.5)
        elif emblem == "ring":
            for k in range(16):
                a = 2 * math.pi * k / 16
                plane("e%d_%d" % (i, k), ex + 0.28 * math.cos(a), cy + 0.28 * math.sin(a), 0.14, 0.08, 0.01, accent, rot=a + math.pi / 2)
        elif emblem == "chevrons":
            for k in range(3):
                for s in (-1, 1):
                    plane("e%d_%d_%d" % (i, k, s), ex - 0.18 + k * 0.17, cy + s * 0.11, 0.08, 0.30, 0.01, accent, rot=s * 0.6)
        else:
            for k in range(4):
                plane("e%d_%d" % (i, k), ex - 0.2 + k * 0.13, cy - 0.1 + k * 0.05, 0.08, 0.3 + k * 0.1, 0.01, accent)
        text("t%d" % i, name, font, 0.56, cx + 0.38, cy + 0.08, fg, 1.05)
        text("s%d" % i, sub, "TitilliumWeb-Bold.ttf", 0.20, cx + 0.38, cy - 0.32, accent if accent != bg else fg, 1.3)
    cam = bpy.data.objects.new("adcam", bpy.data.cameras.new("adcam"))
    cam.data.type = "ORTHO"
    cam.data.ortho_scale = AD_COLS * cell_w if AD_COLS * cell_w >= AD_ROWS * cell_h else AD_ROWS * cell_h
    cam.location = (AD_COLS * cell_w / 2, AD_ROWS * cell_h / 2, 10)
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "FLAT"
    scene.display.shading.color_type = "MATERIAL"
    scene.view_settings.view_transform = "Standard"
    scene.render.resolution_x = scene.render.resolution_y = ADS_TEX
    scene.render.filepath = path
    scene.render.image_settings.file_format = "PNG"
    bpy.ops.render.render(write_still=True, scene=scene.name)


# ---- export ----------------------------------------------------------------------------------------------------
GLOW = {"grandstand": "FFF4DC", "terrace": "FFF4DC", "garage": "CFF6FF", "garageOffice": "BFD2E4", "pitwall": "FFF4DC", "bridge": "FFF4DC",
        "podium": "FFF4DC"}


def material(name, image=None, colour=(1, 1, 1)):
    mt = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    mt.use_nodes = True
    bsdf = mt.node_tree.nodes.get("Principled BSDF")
    if image is not None:
        tex = mt.node_tree.nodes.new("ShaderNodeTexImage")
        tex.image = image
        tex.interpolation = "Closest"
        mt.node_tree.links.new(tex.outputs["Color"], bsdf.inputs["Base Color"])
    else:
        bsdf.inputs["Base Color"].default_value = (*colour, 1)
        bsdf.inputs["Emission Color"].default_value = (*colour, 1)
        bsdf.inputs["Emission Strength"].default_value = 2.0
    return mt


def export(model, pal_img, ad_img):
    objs = []
    for (group, kind), bm in model.parts.items():
        name = group if kind == "palette" else group + ("_glow" if kind == "glow" else "_ads")
        me = bpy.data.meshes.new(name)
        bm.to_mesh(me)
        bm.free()
        ob = bpy.data.objects.new(name, me)
        bpy.context.scene.collection.objects.link(ob)
        glow = GLOW.get(model.name, "FFF4DC")
        if kind == "palette":
            ob.data.materials.append(material("palette", pal_img))
        elif kind == "glow":
            ob.data.materials.append(material(model.name + "_glow", colour=tuple(int(glow[i:i + 2], 16) / 255 for i in (0, 2, 4))))
        else:
            ob.data.materials.append(material("sponsors", ad_img))
        objs.append(ob)
    bpy.ops.object.select_all(action="DESELECT")
    for ob in objs:
        ob.select_set(True)
    path = os.path.join(OUT, model.name + ".obj")
    bpy.ops.wm.obj_export(filepath=path, export_selected_objects=True, forward_axis="NEGATIVE_Z", up_axis="Y",
                          export_uv=True, export_normals=True, export_materials=True, export_triangulated_mesh=True,
                          path_mode="STRIP", export_object_groups=True)
    with open(os.path.join(OUT, model.name + ".mtl"), "w") as f:
        f.write("# Generated by tools/make_env.py (Evogen Racing, CC0)\n")
        f.write("newmtl palette\nKd 1 1 1\nKa 0 0 0\nKs 0.12 0.12 0.12\nNs 20\nmap_Kd env.png\n\n")
        f.write("newmtl sponsors\nKd 1 1 1\nKa 0 0 0\nKs 0.2 0.2 0.2\nNs 30\nmap_Kd sponsors.png\n\n")
        g = GLOW.get(model.name, "FFF4DC")
        r, gg, b = (int(g[i:i + 2], 16) / 255 for i in (0, 2, 4))
        f.write("newmtl %s_glow\nKd %.3f %.3f %.3f\nKa 0 0 0\nKs 0 0 0\nNs 1\n" % (model.name, r, gg, b))
    tris = sum(len(p.vertices) - 2 for ob in objs for p in ob.data.polygons)
    lo, hi = Vector((1e9,) * 3), Vector((-1e9,) * 3)
    for ob in objs:
        for v in ob.data.vertices:
            p = Vector((v.co.x, v.co.z, -v.co.y))   # back to OBJ space for the report
            lo = Vector(min(a, c) for a, c in zip(lo, p))
            hi = Vector(max(a, c) for a, c in zip(hi, p))
    print(f"{path}: {tris} triangles, {len(objs)} groups, OBJ x {lo.x:.2f}..{hi.x:.2f} y {lo.y:.2f}..{hi.y:.2f} z {lo.z:.2f}..{hi.z:.2f}")
    return objs


VIEWS = {  # model: (camera location in OBJ space, look at, lens)
    "grandstand": ((0.9, 0.9, -1.6), (-0.5, 0.55, 0.45), 35),
    "garage": ((-0.2, 0.45, -1.3), (-0.5, 0.3, 0.6), 30),
    "terrace": ((0.9, 0.8, -1.5), (-0.5, 0.35, 0.45), 35),
    "garageOffice": ((0.6, 0.7, -1.6), (-0.5, 0.45, 0.5), 35),
    "crew": ((1.4, 1.3, -2.0), (0, 0.1, 0), 35),
    "boards": ((1.5, 0.8, -2.8), (0, 0.4, 0), 35),
    "pitwall": ((1.6, 1.2, 2.2), (0, 0.4, 0.2), 35),
    "marshal": ((0.9, 0.8, -1.4), (0, 0.4, 0), 35),
    "bridge": ((5.0, 2.0, -9.0), (0, 1.8, 0), 35),
    "podium": ((0.8, 0.9, -2.6), (0, 0.6, 0.2), 35),
}


def preview(path, groups):
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "STUDIO"
    scene.display.shading.color_type = "TEXTURE"
    scene.display.shading.show_cavity = True
    scene.view_settings.view_transform = "Standard"
    scene.render.resolution_x, scene.render.resolution_y = 900, 560
    scene.world = bpy.data.worlds.new("w")
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    scene.collection.objects.link(cam)
    scene.camera = cam
    for name, objs in groups.items():
        for other, os_ in groups.items():
            for ob in os_:
                ob.hide_render = other != name
        loc, target, lens = VIEWS[name]
        cam.data.lens = lens
        cam.data.clip_start = 0.01
        cam.location = to_blender(loc)
        cam.rotation_euler = (to_blender(target) - cam.location).to_track_quat("-Z", "Y").to_euler()
        scene.render.filepath = path.replace(".png", "-" + name + ".png")
        bpy.ops.render.render(write_still=True)


if __name__ == "__main__":
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    for ob in list(bpy.context.scene.objects):   # the factory scene's cube, light and camera
        bpy.data.objects.remove(ob)
    pal_path, ad_path = os.path.join(OUT, "env.png"), os.path.join(OUT, "sponsors.png")
    make_palette(pal_path)
    make_sponsors(ad_path)
    pal_img = bpy.data.images.load(pal_path, check_existing=True)
    ad_img = bpy.data.images.load(ad_path, check_existing=True)
    groups = {}
    for build in MODELS:
        model = build()
        groups[model.name] = export(model, pal_img, ad_img)
    if "--preview" in argv:
        preview(os.path.abspath(argv[argv.index("--preview") + 1]), groups)
    if "--save" in argv:
        bpy.ops.wm.save_as_mainfile(filepath=os.path.abspath(argv[argv.index("--save") + 1]))
