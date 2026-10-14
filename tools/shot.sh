#!/bin/bash
# Screenshot a client window by its exact title (Hyprland + grim). usage: tools/shot.sh "<title>" out.png
g=$(hyprctl clients -j | python3 -c 'import json,sys
t=sys.argv[1]
for c in json.load(sys.stdin):
    if c["title"]==t: print("%d,%d %dx%d"%(c["at"][0],c["at"][1],c["size"][0],c["size"][1]))' "$1" | head -1)
[ -n "$g" ] && grim -g "$g" "$2" && echo "shot $2" || echo "no window titled $1"
