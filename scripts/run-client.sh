#!/bin/sh
# Evogen Racing client. Usage: run-client.sh [host] [extra options]   e.g. run-client.sh 192.168.1.23 --name=Ana
cd "$(dirname "$0")/.." || exit 1
HOST=${1:-127.0.0.1}
[ $# -gt 0 ] && shift
exec java --enable-native-access=ALL-UNNAMED -jar lwjgl3/build/libs/evogen-racing.jar --host="$HOST" "$@"
