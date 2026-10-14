# Mini Party

A 2–4 player LAN party game whose real subject is a hand-written reliable-UDP protocol. Java 25,
libGDX client, headless pure-Java server, no networking or serialisation libraries.

Five minigames are in the playlist pipeline: **Russian Roulette** (commit–reveal fairness),
**Gold Rush** (per-viewer hidden information), **Neon Race** (client prediction, reconciliation,
interpolation, delta snapshots, F1-inspired tracks), and **King of the Hill** / **Shadow Hunt**
(skeletons that play as stubs).

## Build

Requires **JDK 25** (the repo pins Temurin 25 in `mise.toml`; any JDK 25 works).

```bash
./gradlew build                 # compile + all tests
./gradlew :server:serverJar     # server/build/libs/server-all.jar
./gradlew :lwjgl3:jar           # lwjgl3/build/libs/mini-party.jar (assets and natives included)
```
On Windows use `gradlew.bat`.

## Run

```bash
./gradlew :server:run                              # server on UDP 47000 / TCP 47001
./gradlew :lwjgl3:run                              # the client (HOST starts a server in-process)
./gradlew :netclient:runBot --args="127.0.0.1 3"   # three headless bots
```
Or from the jars: `scripts/run-server.sh` / `.bat` and `scripts/run-client.sh <host>` / `.bat <host>`.

Useful server options (`--key=value`): `--playlist=1,2,3,4,5`, `--rounds=N`, `--laps=N`,
`--track=random|neon|monza|monaco|silverstone`, `--conditioner=perfect|lan|wifi|bad`,
`--snapshot-mode=naive|quant|delta`, `--seed=N`, `--tamper-roulette`, `--log-dir=logs`,
`--udp-port`, `--tcp-port`.

Client launcher options: `--host=IP --name=N --autoconnect --autoready --preset=wifi --debug`
(`--debug` opens the netgraph and debug overlays at start).

## Keys

| Key | Action |
|---|---|
| F1 | help |
| F2 | screenshot → `reports/shots/` |
| F3 | netgraph (RTT, loss, bandwidth, prediction, buffers) |
| F4 | per-game debug view (server ghost, "what the server told me", fairness checks) |
| F5 | next network preset: perfect → 50 ms / 1 % → 150 ms / 5 % → 250 ms / 10 % + reorder |
| F6 | UDP ↔ TCP transport (head-of-line blocking demo) |
| F7 | CSV capture on/off → `logs/client-*.csv` |
| F8 | add a bot (lobby) |
| F11 | fullscreen |
| `[` `]` | interpolation delay (Neon Race) |
| Esc | pause / back |

In games: Roulette SPACE pull, S spin & pull · Gold Rush click or 1–9 · Neon Race W/A/S/D or arrows.

## Network setup (two machines)

Ports: **UDP 47000** (game) and **TCP 47001** (lobby). On Windows, in an elevated prompt on both machines:
```
netsh advfirewall firewall add rule name="MiniParty UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
netsh advfirewall firewall add rule name="MiniParty TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
```
The lobby shows the host's LAN address. If joining fails, follow the diagnosis order in
`docs/08-TESTING.md` §3 (ping, firewall, then a headless bot from the client machine).

## Diagnostics

- `tools/plot.py logs/<file>.csv` draws the report figures into `reports/figures/`
  (needs `pip install matplotlib`).
- `tools/miniparty.lua` is a Wireshark dissector: copy it to Wireshark's personal plugins folder and
  filter with `miniparty`.

## Without a JDK on the target machine

`jpackage` (part of JDK 25) bundles a runtime with the client jar:
```bash
jpackage --name MiniParty --input lwjgl3/build/libs --main-jar mini-party.jar \
         --java-options --enable-native-access=ALL-UNNAMED --type app-image
```

## Assets

Every asset is optional; missing files get generated placeholders. What to download and the licences
are in `docs/06-ASSETS.md`; credits go in `assets/CREDITS.md`.

## Documents

`docs/01-PRD.md` (requirements) · `docs/02-ARCHITECTURE.md` · `docs/03-PROTOCOL.md` (every byte) ·
`docs/04-MINIGAME-FRAMEWORK.md` · `docs/games/` · `docs/05-CLIENT-UX.md` · `docs/08-TESTING.md` ·
`docs/STATUS.md` (progress log, decisions, measurements).
