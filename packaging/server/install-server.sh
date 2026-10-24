#!/usr/bin/env bash
# Installs the Evogen Racing server as an always-on service on a Linux machine (home PC or cloud VM).
#
#   unzip EvogenRacingServer-<version>-linux-<arch>.zip && sudo ./install-server.sh
#   (or, from a checkout: sudo packaging/server/install-server.sh path/to/EvogenRacingServer-....zip)
#
# Unpacks to /opt/evogen-server, runs it as the unprivileged user "evogen", starts it at boot
# and opens UDP 47000 / TCP 47001 (+ UDP 47002 for LAN discovery) in ufw or firewalld when one of them is active. Run it again with
# a newer zip to upgrade. To remove: sudo systemctl disable --now evogen-server
# WITH_RENDEZVOUS=1 sudo ./install-server.sh also runs the optional NAT rendezvous helper (UDP+TCP 47010).
set -euo pipefail

ZIP="${1:-}"
APP_DIR=/opt/evogen-server
DATA_DIR=/var/lib/evogen-server
SERVICE=evogen-server
HERE="$(cd "$(dirname "$0")" && pwd)"

if [[ $EUID -ne 0 ]]; then echo "Run with sudo." >&2; exit 1; fi
command -v systemctl >/dev/null || { echo "This script needs systemd." >&2; exit 1; }

id evogen >/dev/null 2>&1 || useradd --system --home "$DATA_DIR" --shell /usr/sbin/nologin evogen

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if [[ -n "$ZIP" ]]; then
    [[ -f "$ZIP" ]] || { echo "No such file: $ZIP" >&2; exit 1; }
    command -v unzip >/dev/null || { echo "Please install unzip first (apt install unzip / dnf install unzip)." >&2; exit 1; }
    unzip -q "$ZIP" -d "$tmp"
elif [[ -d "$HERE/EvogenRacingServer" ]]; then
    # run from the unzipped release: the app sits next to this script
    cp -a "$HERE/EvogenRacingServer" "$tmp/"
else
    echo "Usage: sudo $0 [EvogenRacingServer-<version>-linux-<arch>.zip]" >&2
    exit 1
fi
[[ -x "$tmp/EvogenRacingServer/bin/EvogenRacingServer" ]] || { echo "That is not a EvogenRacingServer package." >&2; exit 1; }

systemctl stop "$SERVICE" 2>/dev/null || true
rm -rf "$APP_DIR"
mv "$tmp/EvogenRacingServer" "$APP_DIR"
mkdir -p "$DATA_DIR/logs"
chown -R evogen:evogen "$DATA_DIR"

install -m 644 "$HERE/evogen-server.service" "/etc/systemd/system/$SERVICE.service"
systemctl daemon-reload
systemctl enable --now "$SERVICE"

RV_PORTS=""
if [[ "${WITH_RENDEZVOUS:-0}" == "1" ]]; then
    install -m 644 "$HERE/evogen-rendezvous.service" /etc/systemd/system/evogen-rendezvous.service
    systemctl daemon-reload
    systemctl enable --now evogen-rendezvous
    RV_PORTS=1
fi

if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
    ufw allow 47000/udp && ufw allow 47001/tcp && ufw allow 47002/udp
    if [[ -n "$RV_PORTS" ]]; then ufw allow 47010/udp && ufw allow 47010/tcp; fi
elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
    firewall-cmd --permanent --add-port=47000/udp --add-port=47001/tcp --add-port=47002/udp
    if [[ -n "$RV_PORTS" ]]; then firewall-cmd --permanent --add-port=47010/udp --add-port=47010/tcp; fi
    firewall-cmd --reload
fi

sleep 2
systemctl --no-pager --lines=5 status "$SERVICE" || true
echo
echo "Evogen Racing server is running. Players join one of these addresses:"
hostname -I 2>/dev/null | tr ' ' '\n' | grep -E '^[0-9]+\.' | sed 's/^/  /'
echo "  (on a cloud VM use its public IP, and open UDP 47000 + TCP 47001 in the provider's firewall too)"
