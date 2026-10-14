#!/usr/bin/env python3
"""libGDX's ObjLoader keeps one material per group ('g'); Kenney models switch materials ('usemtl')
inside a group. This rewrites OBJ files so every material switch starts a new group.
Usage: split_obj_groups.py file.obj [...]   (files are rewritten in place, idempotent)"""
import sys

for path in sys.argv[1:]:
    out, group, n, seen_mtl_in_group = [], "g0", 0, False
    lines = open(path).read().splitlines()
    for line in lines:
        if line.startswith("g "):
            group, seen_mtl_in_group = line[2:].strip() or "g", False
            out.append(line)
            continue
        if line.startswith("usemtl "):
            if seen_mtl_in_group:
                n += 1
                out.append(f"g {group}_m{n}")
            seen_mtl_in_group = True
        out.append(line)
    open(path, "w").write("\n".join(out) + "\n")
    print(f"{path}: {n} extra groups")
