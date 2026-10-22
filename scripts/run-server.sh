#!/bin/sh
# Evogen Racing headless server. Extra options pass through, e.g. --calendar=monza,monaco --conditioner=wifi
cd "$(dirname "$0")/.." || exit 1
exec java -jar server/build/libs/server-all.jar "$@"
