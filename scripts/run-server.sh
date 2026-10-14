#!/bin/sh
# Mini Party headless server. Extra options pass through, e.g. --playlist=1,2,3 --conditioner=wifi
cd "$(dirname "$0")/.." || exit 1
exec java -jar server/build/libs/server-all.jar "$@"
