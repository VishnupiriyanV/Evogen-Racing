"""Generate the race car (a generic modern ground-effect open-wheeler with a halo) in Blender.

    blender --background --factory-startup --python tools/make_car.py [-- --preview out.png] [--save car.blend]

Writes assets/models/race/evo26/{evo26.obj, evo26.mtl, livery.png}. It is an original design built from lofted
sections, not a copy of any team's car. Conventions match the f2002 car it replaces, so the game needs no other
change:
  * one material "livery" whose texture is a palette of flat colour blocks; the red blocks are the paint that
    Models.teamCar recolours per team (red dominant: r > 110, g and b < r / 2), everything else keeps its colour;
  * nose towards -z in the OBJ (Blender +y), wheels on the ground at y = 0, about 1.4 long and 0.48 wide;
  * six objects: the body, one per wheel (centred on its axle, so RaceScene3D finds the front wheels by position
    and turns them about their centre) and the brake lights with their own material "brakelight", which the game
    lights while the car brakes: six draw calls a car, not fifty.
Real proportions (5.6 m long, 2.0 m wide, 0.72 m wheels) at 0.241 game units per metre. Deterministic.
"""
import math
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "assets", "models", "race", "evo26")
NAME = "evo26"

# ---- texture: flat colour blocks on the left half, the livery map on the right half ----------------------------
TEX, CELL, COLS = 256, 16, 8          # 8 x 16 blocks of 16 px on the left 128 px
COLOURS = {
    "paint": (225, 24, 30),       # team colour (Models.teamCar recolours red-dominant pixels)
    "paint_dark": (150, 16, 20),  # team colour, darker
    "carbon": (30, 31, 36),
    "tyre": (25, 25, 27),
    "rim": (150, 152, 160),
    "white": (236, 236, 238),
    "helmet": (238, 238, 240),
    "halo": (66, 68, 74),
    "cockpit": (12, 12, 14),
    "stripe": (245, 210, 40),     # tyre sidewall band (yellow, like a medium compound)
    "padding": (20, 20, 22),      # cockpit rim and headrest
    "visor": (40, 60, 90),
    "glove": (236, 236, 238),
    "display": (60, 200, 255),    # steering wheel screen (cyan, not red, so it is never recoloured)
}
BLOCK = {name: i for i, name in enumerate(COLOURS)}
# the livery map: u = place along the car (0 rear .. 1 nose), v = height within the body section (0 .. 1)
Y_REAR, Y_NOSE = -0.66, 0.73


def livery_colour(along, height):
    """The livery: darker lower bodywork, a white swoosh that rises from the nose to the engine cover with a dark
    pinstripe under it, and carbon-black upper bodywork behind the cockpit. Paint is recoloured per team."""
    if height < 0.26:
        return "paint_dark"
    centre = 0.30 + 0.62 * (1.0 - along)
    d = height - centre
    if abs(d) < 0.050:
        return "white"
    if -0.085 < d <= -0.050:
        return "carbon"
    if d > 0.050 and along < 0.56:
        return "carbon"
    return "paint"


def uv_of(colour):
    i = BLOCK[colour]
    return ((i % COLS) + 0.5) * CELL / TEX, 1.0 - ((i // COLS) + 0.5) * CELL / TEX


def livery_uv(y, ratio):
    along = (y - Y_REAR) / (Y_NOSE - Y_REAR)
    return 0.5 + 0.5 * min(0.996, max(0.004, along)), min(0.996, max(0.004, ratio))


def make_livery(path):
    img = bpy.data.images.new("livery", TEX, TEX, alpha=True)
    px = [0.0] * (TEX * TEX * 4)
    half = TEX // 2
    for y in range(TEX):   # Blender images are bottom-up: row y is height ratio (y + 0.5) / TEX
        for x in range(half, TEX):
            r, g, b = COLOURS[livery_colour((x - half + 0.5) / half, (y + 0.5) / TEX)]
            k = (y * TEX + x) * 4
            px[k:k + 4] = [r / 255.0, g / 255.0, b / 255.0, 1.0]
    for name, (r, g, b) in COLOURS.items():
        i = BLOCK[name]
        cx, cy = (i % COLS) * CELL, TEX - ((i // COLS) + 1) * CELL
        for y in range(cy, cy + CELL):
            for x in range(cx, cx + CELL):
                k = (y * TEX + x) * 4
                px[k:k + 4] = [r / 255.0, g / 255.0, b / 255.0, 1.0]
    img.pixels = px
    img.filepath_raw = path
    img.file_format = "PNG"
    img.save()
    return img


# ---- mesh helpers -----------------------------------------------------------------------------------------
parts = []   # (object, is_wheel_name or None)


def finish(bm, name, colour, smooth, band=None):
    """band: y -> (z bottom, z top) of the section: the part takes the livery map by place and height."""
    me = bpy.data.meshes.new(name)
    uv = bm.loops.layers.uv.verify()
    u, v = uv_of(colour)
    for f in bm.faces:
        f.smooth = smooth
        for loop in f.loops:
            if band:
                lo, hi = band(loop.vert.co.y)
                loop[uv].uv = livery_uv(loop.vert.co.y, (loop.vert.co.z - lo) / max(1e-6, hi - lo))
            else:
                loop[uv].uv = (u, v)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    bm.to_mesh(me)
    bm.free()
    ob = bpy.data.objects.new(name, me)
    bpy.context.scene.collection.objects.link(ob)
    return ob


def body_part(name, colour, bm, smooth=True, band=None):
    parts.append(finish(bm, name, colour, smooth, band))


lights = []   # the brake lights: their own object and material, lit by the game while the car brakes


def light_part(name, bm):
    lights.append(finish(bm, name, "carbon", False))


def band_of(stations):
    """Height range of a loft at y, interpolated between its stations (for the livery band)."""
    st = sorted(stations, key=lambda t: t[0])

    def at(y):
        if y <= st[0][0]:
            return st[0][4], st[0][3]
        for a, b in zip(st, st[1:]):
            if y <= b[0]:
                k = (y - a[0]) / (b[0] - a[0])
                return a[4] + (b[4] - a[4]) * k, a[3] + (b[3] - a[3]) * k
        return st[-1][4], st[-1][3]
    return at


def ring(bm, y, xc, hw, zt, zb, n, exp):
    """A superellipse cross-section in the x-z plane at y (exp 2 = ellipse, higher = boxier)."""
    zc, hh = (zt + zb) / 2, (zt - zb) / 2
    out = []
    for k in range(n):
        a = 2 * math.pi * k / n
        c, s = math.cos(a), math.sin(a)
        x = xc + hw * math.copysign(abs(c) ** (2 / exp), c)
        z = zc + hh * math.copysign(abs(s) ** (2 / exp), s)
        out.append(bm.verts.new((x, y, z)))
    return out


def loft(stations, n=20, exp=3.0, mirror_x=False):
    """stations: (y, xc, hw, zt, zb) front to back; closed at both ends."""
    bm = bmesh.new()
    rings = []
    for (y, xc, hw, zt, zb) in stations:
        rings.append(ring(bm, y, -xc if mirror_x else xc, hw, zt, zb, n, exp))
    for a, b in zip(rings, rings[1:]):
        for k in range(n):
            bm.faces.new((a[k], a[(k + 1) % n], b[(k + 1) % n], b[k]))
    for r, flip in ((rings[0], False), (rings[-1], True)):
        c = bm.verts.new(sum((v.co for v in r), Vector()) / len(r))
        for k in range(n):
            f = (r[k], r[(k + 1) % n], c) if not flip else (r[(k + 1) % n], r[k], c)
            bm.faces.new(f)
    return bm


def box(cx, cy, cz, sx, sy, sz, pitch_deg=0.0, yaw_deg=0.0, roll_deg=0.0):
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    m = (Matrix.Translation((cx, cy, cz))
         @ Matrix.Rotation(math.radians(yaw_deg), 4, "Z")
         @ Matrix.Rotation(math.radians(roll_deg), 4, "Y")
         @ Matrix.Rotation(math.radians(pitch_deg), 4, "X")
         @ Matrix.Diagonal((sx, sy, sz, 1)))
    bmesh.ops.transform(bm, matrix=m, verts=bm.verts)
    return bm


def tube(points, radius, n=8):
    """A tube along a polyline of (x, y, z) points, capped."""
    bm = bmesh.new()
    pts = [Vector(p) for p in points]
    rings = []
    for i, p in enumerate(pts):
        d = (pts[min(i + 1, len(pts) - 1)] - pts[max(i - 1, 0)]).normalized()
        side = d.cross(Vector((0, 0, 1)))
        if side.length < 1e-4:
            side = d.cross(Vector((1, 0, 0)))
        side.normalize()
        up = side.cross(d).normalized()
        rings.append([bm.verts.new(p + radius * (math.cos(2 * math.pi * k / n) * side + math.sin(2 * math.pi * k / n) * up))
                      for k in range(n)])
    for a, b in zip(rings, rings[1:]):
        for k in range(n):
            bm.faces.new((a[k], a[(k + 1) % n], b[(k + 1) % n], b[k]))
    bm.faces.new(rings[0][::-1])
    bm.faces.new(rings[-1])
    return bm


def cylinder_x(cx, cy, cz, radius, width, n=32):
    """A closed cylinder whose axis is the x axis."""
    bm = bmesh.new()
    bmesh.ops.create_cone(bm, cap_ends=True, segments=n, radius1=radius, radius2=radius, depth=width)
    bmesh.ops.transform(bm, matrix=Matrix.Translation((cx, cy, cz)) @ Matrix.Rotation(math.radians(90), 4, "Y"), verts=bm.verts)
    return bm


def cylinder_y(cx, cy, cz, radius, length, n=16):
    """A closed cylinder whose axis is the y axis (front to back)."""
    bm = bmesh.new()
    bmesh.ops.create_cone(bm, cap_ends=True, segments=n, radius1=radius, radius2=radius, depth=length)
    bmesh.ops.transform(bm, matrix=Matrix.Translation((cx, cy, cz)) @ Matrix.Rotation(math.radians(90), 4, "X"), verts=bm.verts)
    return bm


def torus_x(cx, cy, cz, major, minor, n=32, m=6):
    bm = bmesh.new()
    rings = []
    for i in range(n):
        a = 2 * math.pi * i / n
        rings.append([bm.verts.new((cx + minor * math.sin(2 * math.pi * j / m),
                                    cy + (major + minor * math.cos(2 * math.pi * j / m)) * math.cos(a),
                                    cz + (major + minor * math.cos(2 * math.pi * j / m)) * math.sin(a))) for j in range(m)])
    for i in range(n):
        a, b = rings[i], rings[(i + 1) % n]
        for j in range(m):
            bm.faces.new((a[j], a[(j + 1) % m], b[(j + 1) % m], b[j]))
    return bm


def merge(*bms):
    out = bmesh.new()
    for b in bms:
        me = bpy.data.meshes.new("tmp")
        b.to_mesh(me)
        b.free()
        out.from_mesh(me)
        bpy.data.meshes.remove(me)
    return out


# ---- the car ------------------------------------------------------------------------------------------------
WHEEL_R = 0.087                       # 720 mm wheels
FRONT_Y, REAR_Y = 0.45, -0.40         # 3.6 m wheelbase
FRONT_X, REAR_X = 0.200, 0.192
FRONT_W, REAR_W = 0.074, 0.096        # 305 / 405 mm tyres
RIM_R = 0.058


def chassis():
    # nose tip to gearbox: (y, xc, hw, top, bottom)
    mono = [
        (0.700, 0, 0.016, 0.052, 0.034),
        (0.660, 0, 0.026, 0.060, 0.032),
        (0.560, 0, 0.040, 0.074, 0.030),
        (0.440, 0, 0.054, 0.090, 0.028),
        (0.300, 0, 0.070, 0.110, 0.026),
        (0.160, 0, 0.082, 0.124, 0.026),
        (0.020, 0, 0.088, 0.128, 0.026),
        (-0.100, 0, 0.086, 0.140, 0.026),
        (-0.250, 0, 0.070, 0.130, 0.026),
        (-0.400, 0, 0.050, 0.110, 0.030),
        (-0.540, 0, 0.032, 0.088, 0.036),
        (-0.630, 0, 0.018, 0.072, 0.042),
    ]
    body_part("monocoque", "paint", loft(mono, n=24, exp=3.2), band=band_of(mono))
    # a white nose tip and the T-camera on the airbox
    body_part("nose_tip", "white", loft([(0.726, 0, 0.008, 0.047, 0.037), (0.700, 0, 0.0165, 0.0525, 0.0335)], n=24, exp=3.2))
    body_part("tcam", "white", box(0, -0.050, 0.216, 0.040, 0.010, 0.006), smooth=False)
    body_part("tcam_post", "white", box(0, -0.050, 0.209, 0.006, 0.008, 0.010), smooth=False)
    # cooling louvres on both sides of the engine cover
    for side in (1, -1):
        for k in range(5):
            y = -0.150 - k * 0.030
            body_part("louvre", "carbon", box(side * 0.058, y, 0.122 - k * 0.004, 0.028, 0.004, 0.006, roll_deg=side * 35), smooth=False)
    # airbox above the driver's head running into the engine cover, ending in a low fin
    airbox = [
        (-0.020, 0, 0.026, 0.198, 0.118),
        (-0.070, 0, 0.038, 0.210, 0.118),
        (-0.190, 0, 0.034, 0.184, 0.110),
        (-0.330, 0, 0.018, 0.154, 0.100),
        (-0.470, 0, 0.006, 0.128, 0.088),
    ]
    body_part("airbox", "paint", loft(airbox, n=16, exp=2.6), band=band_of(airbox))
    body_part("airbox_intake", "carbon", loft([(-0.012, 0, 0.018, 0.196, 0.160), (-0.030, 0, 0.020, 0.198, 0.158)], n=12, exp=2.4))
    cockpit()


def cockpit():
    """The tub, its padded rim and headrest, and the driver: suit (team colour), HANS, arms, gloves, wheel, helmet.
    The monocoque is solid, so the tub is a dark floor just above its top and the driver sits on it."""
    body_part("tub", "cockpit", loft([(0.135, 0, 0.040, 0.1300, 0.110), (0.060, 0, 0.056, 0.1310, 0.110),
                                      (-0.030, 0, 0.050, 0.1330, 0.110)], n=16, exp=3.0))
    rim = [(0.058 * math.cos(math.radians(a)), 0.052 + 0.086 * math.sin(math.radians(a)), 0.1325)
           for a in range(0, 361, 15)]
    body_part("rim", "padding", tube(rim, 0.0055, 8))
    for side in (1, -1):   # headrest pads either side of the helmet and behind it
        body_part("headrest", "padding", loft([(0.040, side * 0.043, 0.010, 0.150, 0.128),
                                               (-0.020, side * 0.044, 0.012, 0.154, 0.128)], n=10, exp=3.0))
    body_part("headrest_back", "padding", box(0, -0.028, 0.142, 0.075, 0.014, 0.024), smooth=False)
    # the driver: shoulders in the team's suit, HANS collar, arms to the wheel, white gloves
    shoulders = bmesh.new()
    bmesh.ops.create_uvsphere(shoulders, u_segments=16, v_segments=8, radius=1.0)
    bmesh.ops.transform(shoulders, matrix=Matrix.Translation((0, 0.004, 0.130)) @ Matrix.Diagonal((0.046, 0.026, 0.011, 1)),
                        verts=shoulders.verts)
    body_part("suit", "paint", shoulders)
    body_part("hans", "carbon", box(0, 0.010, 0.140, 0.050, 0.020, 0.008, pitch_deg=-10), smooth=False)
    for side in (1, -1):
        body_part("arm", "paint", tube([(side * 0.038, 0.010, 0.134), (side * 0.034, 0.060, 0.136), (side * 0.026, 0.100, 0.140)], 0.0065, 8))
        glove = bmesh.new()
        bmesh.ops.create_uvsphere(glove, u_segments=8, v_segments=6, radius=0.0075)
        bmesh.ops.transform(glove, matrix=Matrix.Translation((side * 0.025, 0.104, 0.141)), verts=glove.verts)
        body_part("glove", "glove", glove)
    body_part("wheel", "carbon", box(0, 0.108, 0.143, 0.050, 0.006, 0.022, pitch_deg=-25), smooth=False)
    body_part("wheel_screen", "display", box(0, 0.1045, 0.145, 0.018, 0.0012, 0.010, pitch_deg=-25), smooth=False)
    # the helmet: white shell, a team-colour stripe round it, a dark tinted visor
    helmet = bmesh.new()
    bmesh.ops.create_uvsphere(helmet, u_segments=20, v_segments=12, radius=0.028)
    bmesh.ops.transform(helmet, matrix=Matrix.Translation((0, 0.022, 0.160)) @ Matrix.Diagonal((0.95, 1.08, 1.0, 1)), verts=helmet.verts)
    body_part("helmet", "helmet", helmet)
    stripe = torus_x(0, 0, 0, 0.0262, 0.0042, 24, 6)
    bmesh.ops.transform(stripe, matrix=Matrix.Translation((0, 0.022, 0.168)) @ Matrix.Rotation(math.radians(90), 4, "Y")
                        @ Matrix.Diagonal((1.0, 1.08, 0.95, 1)), verts=stripe.verts)
    body_part("helmet_stripe", "paint", stripe)
    visor = bmesh.new()
    bmesh.ops.create_uvsphere(visor, u_segments=20, v_segments=12, radius=0.0285)
    bmesh.ops.delete(visor, geom=[v for v in visor.verts if not (v.co.y > 0.012 and -0.004 < v.co.z < 0.011)], context="VERTS")
    bmesh.ops.transform(visor, matrix=Matrix.Translation((0, 0.022, 0.160)) @ Matrix.Diagonal((0.95, 1.08, 1.0, 1)), verts=visor.verts)
    body_part("visor", "visor", visor)


def sidepods():
    for side in (1, -1):
        # short, high-waisted pods that drop into a tight "coke bottle" ahead of the rear wheels
        st = [(0.170, 0.128, 0.044, 0.100, 0.054),
              (0.110, 0.146, 0.062, 0.112, 0.044),
              (0.000, 0.146, 0.062, 0.106, 0.040),
              (-0.120, 0.124, 0.046, 0.090, 0.038),
              (-0.240, 0.096, 0.026, 0.072, 0.038),
              (-0.330, 0.080, 0.012, 0.058, 0.040)]
        pod = [(y, side * xc, hw, zt, zb) for (y, xc, hw, zt, zb) in st]
        body_part("sidepod", "paint", loft(pod, n=20, exp=3.4), band=band_of(pod))
        # the undercut below the pod and the dark inlet mouth
        body_part("undercut", "carbon", loft([(y, side * (xc - 0.006), hw * 0.88, zb + 0.010, 0.026)
                                              for (y, xc, hw, zt, zb) in st[1:5]], n=12, exp=4.0))
        # the inlet mouth: a dark rounded recess set into the pod's front face
        body_part("inlet", "cockpit", loft([(0.1712, side * 0.128, 0.036, 0.095, 0.061), (0.1690, side * 0.128, 0.036, 0.095, 0.061)],
                                           n=16, exp=3.6))
        mirror(side)


MIRROR_Y, MIRROR_X, MIRROR_Z = 0.140, 0.130, 0.148


def mirror(side):
    """A rounded mirror pod on two stalks: one down into the sidepod's top, one in to the cockpit side (the first
    version was a slab on a single stalk that ended in the air ahead of the sidepod). Glass faces the driver."""
    y, x, z = MIRROR_Y, side * MIRROR_X, MIRROR_Z
    body_part("mirror", "paint", loft([(y + 0.016, x, 0.012, z + 0.004, z - 0.004),
                                       (y + 0.007, x, 0.023, z + 0.009, z - 0.009),
                                       (y - 0.002, x, 0.024, z + 0.0095, z - 0.0095),
                                       (y - 0.003, x, 0.023, z + 0.009, z - 0.009)], n=16, exp=2.6))
    body_part("mirror_glass", "visor", loft([(y - 0.0029, x, 0.021, z + 0.0075, z - 0.0075),
                                             (y - 0.0034, x, 0.021, z + 0.0075, z - 0.0075)], n=16, exp=2.6))
    body_part("mirror_stalk", "carbon", merge(
        tube([(x, y + 0.004, z - 0.006), (x - side * 0.002, y - 0.002, 0.098)], 0.0032, 6),
        tube([(x - side * 0.020, y + 0.002, z - 0.002), (side * 0.050, y + 0.004, 0.098)], 0.0026, 6)))


def floor_and_diffuser():
    body_part("floor", "carbon", box(0, -0.120, 0.022, 0.440, 0.800, 0.010), smooth=False)
    for side in (1, -1):
        body_part("floor_edge", "carbon", box(side * 0.222, -0.100, 0.030, 0.008, 0.560, 0.022), smooth=False)
        body_part("bargeboard", "carbon", box(side * 0.200, 0.250, 0.050, 0.006, 0.090, 0.050, yaw_deg=side * 6), smooth=False)
        for k in range(3):   # floor fences ahead of the pods steer the air into the tunnels
            body_part("floor_fence", "carbon", box(side * (0.120 + 0.025 * k), 0.215, 0.036, 0.004, 0.070, 0.022,
                                                   yaw_deg=side * (10 + 6 * k)), smooth=False)
    body_part("diffuser", "carbon", box(0, -0.585, 0.048, 0.280, 0.120, 0.006, pitch_deg=-17), smooth=False)
    for x in (-0.10, -0.035, 0.035, 0.10):
        body_part("diffuser_fence", "carbon", box(x, -0.585, 0.040, 0.004, 0.115, 0.040, pitch_deg=-17), smooth=False)


def front_wing():
    body_part("fw_main", "carbon", box(0, 0.690, 0.022, 0.452, 0.070, 0.007, pitch_deg=4), smooth=False)
    for side in (1, -1):
        body_part("fw_flap1", "paint", box(side * 0.140, 0.648, 0.032, 0.180, 0.050, 0.005, pitch_deg=-9), smooth=False)
        body_part("fw_flap2", "paint", box(side * 0.150, 0.612, 0.042, 0.160, 0.040, 0.004, pitch_deg=-16), smooth=False)
        body_part("fw_flap3", "carbon", box(side * 0.160, 0.582, 0.051, 0.140, 0.030, 0.004, pitch_deg=-24), smooth=False)
        body_part("fw_flap4", "paint", box(side * 0.172, 0.560, 0.060, 0.110, 0.022, 0.004, pitch_deg=-32), smooth=False)
        body_part("fw_endplate", "paint_dark", box(side * 0.229, 0.650, 0.036, 0.005, 0.130, 0.040), smooth=False)
        body_part("fw_stripe", "white", box(side * 0.2318, 0.650, 0.048, 0.0012, 0.110, 0.006), smooth=False)
    body_part("nose_pylon", "carbon", box(0, 0.640, 0.030, 0.020, 0.050, 0.012), smooth=False)


def rear_wing():
    for side in (1, -1):
        # endplates sweep down and back into the beam wing, as on the ground-effect cars
        body_part("rw_endplate", "paint_dark", box(side * 0.180, -0.612, 0.196, 0.006, 0.100, 0.064), smooth=False)
        body_part("rw_endplate_low", "paint_dark", box(side * 0.160, -0.600, 0.132, 0.006, 0.070, 0.070, roll_deg=side * 16), smooth=False)
        body_part("rw_stripe", "white", box(side * 0.1834, -0.612, 0.222, 0.0012, 0.090, 0.008), smooth=False)
    body_part("rw_main", "carbon", box(0, -0.610, 0.198, 0.354, 0.072, 0.008, pitch_deg=8), smooth=False)
    body_part("rw_flap", "paint", box(0, -0.640, 0.222, 0.354, 0.050, 0.006, pitch_deg=28), smooth=False)
    body_part("gurney", "carbon", box(0, -0.6625, 0.234, 0.350, 0.002, 0.008), smooth=False)
    body_part("drs_pod", "carbon", loft([(-0.618, 0, 0.009, 0.238, 0.224), (-0.640, 0, 0.011, 0.240, 0.222),
                                          (-0.660, 0, 0.006, 0.236, 0.226)], n=10, exp=2.4))
    body_part("beam_wing", "carbon", box(0, -0.600, 0.098, 0.230, 0.050, 0.006, pitch_deg=10), smooth=False)
    body_part("rw_pylon", "carbon", box(0, -0.575, 0.150, 0.008, 0.050, 0.100, pitch_deg=-12), smooth=False)
    body_part("crash_structure", "carbon", loft([(-0.600, 0, 0.022, 0.092, 0.058), (-0.652, 0, 0.018, 0.088, 0.062)], n=12, exp=3.0))
    body_part("exhaust", "rim", cylinder_y(0, -0.600, 0.112, 0.010, 0.050, 14))
    body_part("exhaust_hole", "cockpit", cylinder_y(0, -0.6255, 0.112, 0.007, 0.002, 14))
    # brake lights, flush with the bodywork: the rain light set into the crash structure, LED strips along the
    # trailing edges of the rear-wing endplates
    light_part("rain_light", box(0, -0.6525, 0.075, 0.026, 0.002, 0.016))
    for side in (1, -1):
        light_part("endplate_led", box(side * 0.180, -0.6625, 0.196, 0.0066, 0.002, 0.056))


def halo():
    hoop = [(0.065 * math.cos(math.radians(t)), 0.030 + 0.085 * math.sin(math.radians(t)), 0.170)
            for t in range(-25, 206, 15)]
    body_part("halo_hoop", "halo", tube([(0.068, -0.040, 0.128)] + hoop + [(-0.068, -0.040, 0.128)], 0.0075, 8))
    body_part("halo_pillar", "halo", tube([(0, 0.170, 0.122), (0, 0.140, 0.160), (0, 0.112, 0.171)], 0.0075, 8))


UPRIGHT_GAP = 0.014      # from the tyre's inner face to the upright's inner face
# ball joints close to the axle line, so the wishbones run level or down to the wheel from pickups on the raised
# chassis, as on the real cars (with the upper joint high on the upright they rose outwards and crossed the push rod
# in an X across the onboard view)
LOWER_Z, UPPER_Z = WHEEL_R - 0.030, WHEEL_R + 0.020


def suspension():
    """Double wishbones: each an A of two legs from pickups set into the chassis to one ball joint on the upright
    (the upright itself is part of the wheel, so it turns with it), a push rod, and at the front a track rod."""
    arms = []
    for y, x, w, inner, lo, hi in ((FRONT_Y, FRONT_X, FRONT_W, 0.044, 0.050, 0.084),
                                   (REAR_Y, REAR_X, REAR_W, 0.042, 0.045, 0.085)):
        xu = x - w / 2 - UPRIGHT_GAP
        for side in (1, -1):
            for zi, zo in ((lo, LOWER_Z), (hi, UPPER_Z)):
                joint = (side * xu, y, zo)
                arms.append(tube([(side * inner, y + 0.055, zi), joint], 0.0028, 6))
                arms.append(tube([(side * inner, y - 0.050, zi), joint], 0.0028, 6))
            arms.append(tube([(side * xu, y - 0.004, LOWER_Z + 0.004), (side * (inner - 0.012), y - 0.012, hi - 0.008)], 0.0024, 6))
            if y > 0:
                arms.append(tube([(side * inner, y + 0.035, 0.062), (side * xu, y + 0.028, WHEEL_R)], 0.0026, 6))
    body_part("suspension", "carbon", merge(*arms))


def wheel(name, x, y, width):
    side = 1 if x > 0 else -1
    tyre = cylinder_x(x, y, WHEEL_R, WHEEL_R, width, 36)
    bmesh.ops.recalc_face_normals(tyre, faces=tyre.faces[:])
    # round the shoulders: the edges where a sidewall (cap) meets the tread
    shoulders = [e for e in tyre.edges if len(e.link_faces) == 2
                 and (abs(e.link_faces[0].normal.x) > 0.9) != (abs(e.link_faces[1].normal.x) > 0.9)]
    bmesh.ops.bevel(tyre, geom=shoulders, offset=0.016, segments=3, affect="EDGES", profile=0.5)
    out_x = x + side * (width / 2 + 0.0005)
    in_x = x - side * (width / 2 + 0.0005)
    parts_w = [
        (tyre, "tyre", True),
        (cylinder_x(out_x, y, WHEEL_R, RIM_R, 0.003, 32), "carbon", False),      # wheel cover
        (torus_x(out_x, y, WHEEL_R, RIM_R + 0.002, 0.0025, 32, 6), "rim", True),   # rim lip
        (torus_x(out_x - side * 0.0005, y, WHEEL_R, WHEEL_R - 0.019, 0.0022, 36, 6), "stripe", True),
        (cylinder_x(out_x + side * 0.002, y, WHEEL_R, 0.011, 0.004, 16), "rim", False),   # wheel nut
        (cylinder_x(in_x, y, WHEEL_R, RIM_R, 0.003, 32), "carbon", False),
        # the round brake-duct drum inside the rim and the upright the wishbones meet (ball joints at LOWER_Z/UPPER_Z)
        (cylinder_x(in_x - side * 0.006, y, WHEEL_R, 0.050, 0.012, 24), "carbon", False),
        (box(in_x - side * (UPRIGHT_GAP - 0.004), y, (LOWER_Z + UPPER_Z) / 2, 0.008, 0.018, UPPER_Z - LOWER_Z + 0.010), "halo", False),
    ]
    obs = [finish(bm, name + "_" + str(i), colour, smooth) for i, (bm, colour, smooth) in enumerate(parts_w)]
    return join(obs, name)


def join(obs, name):
    bpy.ops.object.select_all(action="DESELECT")
    for ob in obs:
        ob.select_set(True)
    bpy.context.view_layer.objects.active = obs[0]
    bpy.ops.object.join()
    ob = bpy.context.view_layer.objects.active
    ob.name = name
    ob.data.name = name
    # put the origin on the geometry's centre (the wheels' axles), as the OBJ has no transforms anyway
    return ob


def material(img):
    mat = bpy.data.materials.new("livery")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes.get("Principled BSDF")
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = img
    tex.interpolation = "Closest"
    nt.links.new(tex.outputs["Color"], bsdf.inputs["Base Color"])
    bsdf.inputs["Roughness"].default_value = 0.35
    return mat


def build():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    os.makedirs(OUT, exist_ok=True)
    img = make_livery(os.path.join(OUT, "livery.png"))
    mat = material(img)
    chassis()
    sidepods()
    floor_and_diffuser()
    front_wing()
    rear_wing()
    halo()
    suspension()
    body = join(parts, "body")
    brake = join(lights, "brakelight")
    wheels = [wheel("wheel_fl", -FRONT_X, FRONT_Y, FRONT_W), wheel("wheel_fr", FRONT_X, FRONT_Y, FRONT_W),
              wheel("wheel_rl", -REAR_X, REAR_Y, REAR_W), wheel("wheel_rr", REAR_X, REAR_Y, REAR_W)]
    for ob in [body] + wheels:
        ob.data.materials.clear()
        ob.data.materials.append(mat)
    lit = bpy.data.materials.new("brakelight")
    lit.diffuse_color = (0.75, 0.04, 0.04, 1)
    brake.data.materials.clear()
    brake.data.materials.append(lit)
    return [body] + wheels + [brake]


def export(objs):
    bpy.ops.object.select_all(action="DESELECT")
    for ob in objs:
        ob.select_set(True)
    path = os.path.join(OUT, NAME + ".obj")
    bpy.ops.wm.obj_export(filepath=path, export_selected_objects=True, forward_axis="NEGATIVE_Z", up_axis="Y",
                          export_uv=True, export_normals=True, export_materials=True, export_triangulated_mesh=True,
                          path_mode="STRIP", export_object_groups=True)
    # the game reads a plain MTL: diffuse from the palette texture, a little shine
    with open(os.path.join(OUT, NAME + ".mtl"), "w") as f:
        f.write("newmtl livery\nKd 1 1 1\nKa 0 0 0\nKs 0.5 0.5 0.5\nNs 60\nmap_Kd livery.png\n\n")
        # lit by RaceScene3D while the car brakes (emissive red); this is the unlit lens
        f.write("newmtl brakelight\nKd 0.23 0.04 0.04\nKa 0 0 0\nKs 0.6 0.6 0.6\nNs 80\n")
    tris = sum(len(p.vertices) - 2 for ob in objs for p in ob.data.polygons)
    lo = Vector((1e9,) * 3)
    hi = Vector((-1e9,) * 3)
    for ob in objs:
        for v in ob.data.vertices:
            lo = Vector(min(a, b) for a, b in zip(lo, v.co))
            hi = Vector(max(a, b) for a, b in zip(hi, v.co))
    print(f"{path}: {tris} triangles, x {lo.x:.3f}..{hi.x:.3f}, y {lo.y:.3f}..{hi.y:.3f}, z {lo.z:.3f}..{hi.z:.3f}")


VIEWS = {  # name: (camera location, lens, look at)
    "front34": ((1.6, 1.9, 0.9), 50, (0, 0.02, 0.09)),
    "rear34": ((-1.5, -1.9, 0.8), 50, (0, 0.02, 0.09)),
    "side": ((2.6, 0.02, 0.12), 50, (0, 0.02, 0.09)),
    "cockpit": ((0.30, -0.42, 0.42), 60, (0, 0.05, 0.14)),
    "frontsusp": ((0.55, 0.85, 0.28), 70, (0.12, 0.45, 0.08)),
    # the game's cockpit camera (RaceScene3D EYE_FORWARD / EYE_UP / COCKPIT_LOOK over CAR_SCALE), 68 degrees vertical
    "onboard": ((0, 0.040, 0.245), -68, (0, 6.67, 0.152)),
    "mirror": ((0.32, 0.02, 0.26), 60, (0.12, 0.14, 0.13)),
    # the driver's eye inside the helmet (the game's cockpit POV), 72 degrees vertical; the helmet is behind the near plane
    "helmet": ((0, 0.036, 0.194), -72, (0, 6.67, -0.42)),
    # the cockpit camera now: just ahead of the halo, above the nose
    "aheadhalo": ((0, 0.150, 0.172), -72, (0, 6.67, 0.10)),
}


def preview(path):
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "STUDIO"
    scene.display.shading.color_type = "TEXTURE"
    scene.display.shading.show_cavity = True
    scene.render.resolution_x, scene.render.resolution_y = 900, 560
    scene.world = bpy.data.worlds.new("w")
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    scene.collection.objects.link(cam)
    scene.camera = cam
    for name, (loc, lens, target) in VIEWS.items():
        if lens > 0:
            cam.data.sensor_fit = "AUTO"
            cam.data.lens = lens
        else:   # a negative lens is a vertical field of view in degrees, as libGDX sets it
            cam.data.sensor_fit = "VERTICAL"
            cam.data.angle_y = math.radians(-lens)
        cam.data.clip_start = 0.016 if name == "helmet" else 0.01
        cam.location = loc
        cam.rotation_euler = (Vector(target) - cam.location).to_track_quat("-Z", "Y").to_euler()
        scene.render.filepath = path.replace(".png", "-" + name + ".png")
        bpy.ops.render.render(write_still=True)


def save_blend(path, objs):
    """A scene to look at in Blender: the car on a ground plane, a sun, a camera, EEVEE, material preview."""
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_EEVEE"
    scene.render.resolution_x, scene.render.resolution_y = 1920, 1080
    world = bpy.data.worlds.new("sky")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs["Color"].default_value = (0.42, 0.52, 0.65, 1)
    world.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.8
    scene.world = world
    bpy.ops.mesh.primitive_plane_add(size=6, location=(0, 0, 0))
    ground = bpy.context.active_object
    ground.name = "ground"
    gm = bpy.data.materials.new("asphalt")
    gm.diffuse_color = (0.08, 0.08, 0.09, 1)
    gm.use_nodes = True
    gm.node_tree.nodes["Principled BSDF"].inputs["Base Color"].default_value = (0.06, 0.06, 0.07, 1)
    gm.node_tree.nodes["Principled BSDF"].inputs["Roughness"].default_value = 0.8
    ground.data.materials.append(gm)
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 3.5
    sun.rotation_euler = (math.radians(50), math.radians(10), math.radians(140))
    scene.collection.objects.link(sun)
    cam = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
    cam.data.lens = 50
    cam.location = (1.6, 1.9, 0.9)
    cam.rotation_euler = (Vector((0, 0.02, 0.09)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(cam)
    scene.camera = cam
    for screen in bpy.data.screens:
        for area in screen.areas:
            if area.type == "VIEW_3D":
                for space in area.spaces:
                    if space.type == "VIEW_3D":
                        space.shading.type = "MATERIAL"
    bpy.ops.wm.save_as_mainfile(filepath=path)
    print("saved", path)


if __name__ == "__main__":
    objs = build()
    export(objs)
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    if "--save" in argv:
        save_blend(os.path.abspath(argv[argv.index("--save") + 1]), objs)
    if "--preview" in argv:
        preview(os.path.abspath(argv[argv.index("--preview") + 1]))
