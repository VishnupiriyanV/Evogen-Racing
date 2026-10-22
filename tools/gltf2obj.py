#!/usr/bin/env python3
"""Convert a .gltf (with external .bin) into OBJ + MTL that libGDX's ObjLoader can read.

Only what the game needs: triangle primitives with POSITION, NORMAL, TEXCOORD_0 and the base-colour
texture of each material. Node transforms are applied (translation, rotation, scale; no skins).
Usage: tools/gltf2obj.py model.gltf out.obj [--scale S] [--texture-dir textures]
"""
import argparse
import json
import math
import os
import struct

COMPONENTS = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}
FORMATS = {5120: "b", 5121: "B", 5122: "h", 5123: "H", 5125: "I", 5126: "f"}


def read_accessor(g, buffers, index):
    acc = g["accessors"][index]
    view = g["bufferViews"][acc["bufferView"]]
    data = buffers[view["buffer"]]
    count, n = acc["count"], COMPONENTS[acc["type"]]
    fmt = FORMATS[acc["componentType"]]
    size = struct.calcsize(fmt)
    stride = view.get("byteStride") or size * n
    base = view.get("byteOffset", 0) + acc.get("byteOffset", 0)
    return [struct.unpack_from("<" + fmt * n, data, base + i * stride) for i in range(count)]


def quat_rotate(q, v):
    x, y, z, w = q
    vx, vy, vz = v
    tx, ty, tz = 2 * (y * vz - z * vy), 2 * (z * vx - x * vz), 2 * (x * vy - y * vx)
    return (vx + w * tx + y * tz - z * ty, vy + w * ty + z * tx - x * tz, vz + w * tz + x * ty - y * tx)


def node_transform(node):
    t = node.get("translation", [0, 0, 0])
    r = node.get("rotation", [0, 0, 0, 1])
    s = node.get("scale", [1, 1, 1])
    def apply(p, is_normal=False):
        if is_normal:
            v = (p[0] / s[0], p[1] / s[1], p[2] / s[2])
            v = quat_rotate(r, v)
            length = math.sqrt(sum(c * c for c in v)) or 1
            return tuple(c / length for c in v)
        v = (p[0] * s[0], p[1] * s[1], p[2] * s[2])
        v = quat_rotate(r, v)
        return (v[0] + t[0], v[1] + t[1], v[2] + t[2])
    return apply


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("gltf")
    ap.add_argument("obj")
    ap.add_argument("--scale", type=float, default=1.0)
    ap.add_argument("--texture-dir", default="textures")
    a = ap.parse_args()

    src_dir = os.path.dirname(os.path.abspath(a.gltf))
    g = json.load(open(a.gltf))
    buffers = [open(os.path.join(src_dir, b["uri"]), "rb").read() for b in g["buffers"]]
    mtl_path = os.path.splitext(a.obj)[0] + ".mtl"
    out = [f"mtllib {os.path.basename(mtl_path)}"]
    mtl = []
    for mi, mat in enumerate(g.get("materials", [])):
        name = mat.get("name", f"mat{mi}").replace(" ", "_")
        mtl += [f"newmtl {name}", "Kd 1 1 1", "Ka 0 0 0", "Ks 0.04 0.04 0.04", "Ns 10"]
        tex = mat.get("pbrMetallicRoughness", {}).get("baseColorTexture")
        if tex is not None:
            uri = g["images"][g["textures"][tex["index"]]["source"]]["uri"]
            mtl.append(f"map_Kd {a.texture_dir}/{os.path.basename(uri)}")
        mtl.append("")

    v_base = 1
    for node in g["nodes"]:
        if "mesh" not in node:
            continue
        xf = node_transform(node)
        mesh = g["meshes"][node["mesh"]]
        out.append(f"g {node.get('name', mesh.get('name', 'mesh'))}")
        for prim in mesh["primitives"]:
            attrs = prim["attributes"]
            pos = [xf(p) for p in read_accessor(g, buffers, attrs["POSITION"])]
            nor = [xf(n, True) for n in read_accessor(g, buffers, attrs["NORMAL"])]
            uv = read_accessor(g, buffers, attrs["TEXCOORD_0"]) if "TEXCOORD_0" in attrs else [(0, 0)] * len(pos)
            idx = [i[0] for i in read_accessor(g, buffers, prim["indices"])] if "indices" in prim else list(range(len(pos)))
            for p in pos:
                out.append("v %.5f %.5f %.5f" % tuple(c * a.scale for c in p))
            for t in uv:
                out.append("vt %.5f %.5f" % (t[0], 1 - t[1]))
            for n in nor:
                out.append("vn %.5f %.5f %.5f" % n)
            if "material" in prim:
                out.append("usemtl " + g["materials"][prim["material"]].get("name", f"mat{prim['material']}").replace(" ", "_"))
            for k in range(0, len(idx), 3):
                f = [idx[k + m] + v_base for m in range(3)]
                out.append("f " + " ".join(f"{i}/{i}/{i}" for i in f))
            v_base += len(pos)
    open(a.obj, "w").write("\n".join(out) + "\n")
    open(mtl_path, "w").write("\n".join(mtl) + "\n")
    print(f"{a.obj}: {v_base - 1} vertices")


if __name__ == "__main__":
    main()
