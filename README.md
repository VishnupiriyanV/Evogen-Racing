# Evogen Racing

A 2–16 driver LAN racing championship in 3D whose real subject is a hand-written reliable-UDP protocol.
Java 25, libGDX client, headless pure-Java server, no networking or serialisation libraries.

Every track on the calendar is a **race weekend**: qualifying (ghost cars, best lap sets the grid),
then the race (contact on, DRS, F1 points 25/18/15/12…). Most points after the last round is champion.

| What you see | Networking idea behind it |
|---|---|
| Your car reacts instantly, even at 250 ms | client-side prediction + reconciliation (replay unacknowledged inputs) |
| Other cars glide smoothly at 5 % loss | interpolation 100 ms in the past, dead reckoning, freeze |
| ~2 kB/s per player | per-viewer, quantised, delta-encoded snapshots against the last acked tick |
| Lap times, grid and points never disagree | authoritative server; reliable ordered/unordered channels over UDP |
| F6 makes the race stutter | the same packets tunnelled over TCP: head-of-line blocking |

## Build

Requires **JDK 25** (the repo pins Temurin 25 in `mise.toml`; any JDK 25 works).

```bash
./gradlew build                 # compile + all tests
./gradlew :server:serverJar     # server/build/libs/server-all.jar
./gradlew :lwjgl3:jar           # lwjgl3/build/libs/evogen-racing.jar (assets and natives included)
```
On Windows use `gradlew.bat`.

## Download and play

From the repo's **Releases** page, download the zip for your system and unzip it. No Java needed.

- **Windows:** run `EvogenRacing\EvogenRacing.exe`. If SmartScreen warns, click *More info* → *Run anyway*
  (the app is not code-signed).
- **macOS (Apple silicon):** move `EvogenRacing.app` to Applications, then once in Terminal run
  `xattr -dr com.apple.quarantine /Applications/EvogenRacing.app`.
- **Linux:** run `EvogenRacing/bin/EvogenRacing`.

## Quick start: race against bots

```bash
./gradlew :lwjgl3:run
```
1. **PLAY** → type a name, pick a driver.
2. Under **Calendar (host)** tick the tracks you want (Neon Loop, Monza, Spa, Silverstone, Spielberg, Hungaroring, Barcelona, Melbourne, Austin), then
   **HOST GAME**.
3. In the lobby click **Add bot** (or **F8**) up to three times, then **I'M READY**.

## Play with friends (same Wi-Fi or switch)

- **Host:** HOST GAME, then **COPY INVITE** and send the code or link
  (for example `0A1A1-VFDWS` or `evogen://192.168.1.23:47001`).
- **Friends:** paste the code, link or IP into **Address or invite**, click **JOIN** (not HOST GAME).
- Open the ports first (see *Network setup*).
- **Friends elsewhere:** everyone installs [Tailscale](https://tailscale.com) and joins the host's
  tailnet. When the host runs Tailscale the invite carries both addresses (a longer code such as
  `0A18X-WHE8B-1J4ZMG5`, lobby label "WI-FI + TAILSCALE"); joiners try the Wi-Fi address first, then
  the Tailscale one, so one code works for everybody.
- Campus and guest Wi-Fi often block devices from reaching each other (client isolation). If a friend
  cannot even `ping` you, use a phone hotspot or Tailscale.

## Run (all commands)

```bash
./gradlew :server:run                              # server on UDP 47000 / TCP 47001
./gradlew :lwjgl3:run                              # the client (HOST GAME starts a server in-process)
./gradlew :netclient:runBot --args="127.0.0.1 3"   # three headless bots
```
Or from the jars: `scripts/run-server.sh` / `.bat` and `scripts/run-client.sh <host>` / `.bat <host>`.

Server options (`--key=value`):

| Option | Default | Meaning |
|---|---|---|
| `--calendar` | `monza,spa,silverstone` | tracks in order: `neon`, `monza`, `spa`, `silverstone`, `spielberg`, `hungaroring`, `barcelona`, `melbourne`, `austin` or ids 0–8, comma separated; `all`; `random`. `--track` is an alias |
| `--laps` | 3 | race laps (1–99) |
| `--quali-seconds` | 60 | qualifying length; `0` skips qualifying (grid = seat order) |
| `--tracks-dir` | `tracks` | folder of custom `*.trk` circuits (E-GAME-6); they join the calendar by name |
| `--weather` | `dry` | `wet`, or `random` (35 % wet per track, from the seed): rain cuts grip and traction |
| `--damage` | off | `on`: hard hits on barriers and cars cost top speed and acceleration for the rest of the race (E-GAME-12) |
| `--mode` | race | `elimination`: the last car is out at the end of every lap from lap 2 |
| `--sprint` | off | `on`: a reverse-grid sprint (half the laps, points 8…1) between qualifying and the race |
| `--conditioner` | `perfect` | server-side network preset: `perfect`, `lan`, `wifi`, `bad` |
| `--snapshot-mode` | `delta` | `naive`, `quant`, `delta` (bandwidth experiment) |
| `--seed` | time | seed for non-secure randomness (reproducible runs) |
| `--log-dir` | `logs` | log folder |
| `--udp-port` / `--tcp-port` | 47000 / 47001 | ports |

Example: `./gradlew :server:run --args="--calendar=monza,monaco --laps=5 --quali-seconds=90"`.

Client launcher options: `--host=IP[:port] --join=<invite> --name=N --autoconnect --autohost --autoready
--preset=wifi --debug --title=T --autoshot=SECONDS` (`--debug` opens the netgraph and debug overlays at start; `--autoshot` saves an in-game screenshot to `reports/shots/` every N seconds while on track). With Gradle:
`./gradlew :lwjgl3:run --args="--join=0A1A1-VFDWS --name=Ana"`.

## Dedicated server (your PC or a free cloud VM)

Instead of one player hosting, run the server on its own; everyone (you too) clicks JOIN. It keeps
running when a game window closes, and needs no screen. A client that is hosting holds the same
ports, so close it (or leave its lobby) before starting a separate server.

**Linux, as an always-on service** (home PC, Raspberry Pi 5, or a cloud VM):
```bash
unzip EvogenRacingServer-<version>-linux-<arch>.zip    # from Releases, or ./gradlew :server:zipApp
sudo ./install-server.sh                                # installs to /opt/evogen-server, starts at boot, opens ufw/firewalld
journalctl -u evogen-server -f                          # live log
```
Players join the machine's address (LAN IP, Tailscale IP, or the VM's public IP).

**Just run it** (any OS): `EvogenRacingServer/bin/EvogenRacingServer` (Windows:
`EvogenRacingServer.exe`), or `./gradlew :server:run` from a checkout. Stop it with Ctrl+C.

**Free cloud VMs** that allow UDP: Oracle Cloud *Always Free* (Arm, best), Google Cloud e2-micro
(US regions), AWS free tier (12 months). Open **UDP 47000** and **TCP 47001** in the provider's
firewall (on Oracle also in the VM:
`sudo iptables -I INPUT -p udp --dport 47000 -j ACCEPT && sudo iptables -I INPUT -p tcp --dport 47001 -j ACCEPT`),
use the `linux-arm64` zip on Arm machines, then install as above.

**Watch in a browser** (phones too): start the server with `--spectator-port=47002` (any free TCP port)
and open `http://<server-address>:47002/` — a live top-down map and timing tower, pushed over a
hand-written WebSocket at 10 Hz. Spectators are read-only; open that TCP port in the firewall like
the others. Example: `./gradlew :server:run --args="--calendar=monza --spectator-port=47002"`.

## Keys

| Key | Action |
|---|---|
| F1 or the **?** button (bottom-left) | how to play: championship, qualifying or race rules and controls |
| F2 | screenshot → `reports/shots/` |
| F3 | netgraph (RTT, loss, bandwidth, prediction, buffers) |
| F4 | debug view (server ghost of your car, correction Δ, interpolation buffers) |
| F5 | next network preset: perfect → 50 ms / 1 % → 150 ms / 5 % → 250 ms / 10 % + reorder |
| F6 | UDP ↔ TCP transport (head-of-line blocking demo) |
| F7 | CSV capture on/off → `logs/client-*.csv` |
| F8 | add a bot (lobby) |
| F9 | split-screen: add / remove a second local driver (lobby; WASD vs arrows or two pads; driver 2 votes with Enter) |
| F11 | fullscreen |
| `[` `]` | interpolation delay |
| P | prediction on/off (on track; experiment 1) |
| Esc | menu / back (the race keeps running) |

**Driving:** **W** or **Up** throttle, **A/D** or **Left/Right** steer, **SPACE** (or S / Down) brake —
you need it in the corners, **E** or **Shift** opens DRS in a DRS zone, **C** cycles chase / close / TV camera, hold **B** to look behind.

**Gamepad** (Xbox / PlayStation / any SDL pad): right trigger or A/Cross throttle, left trigger or B/Circle or
X/Square brake, left stick or D-pad steer, right bumper or Y/Triangle DRS, Start pauses. In menus the D-pad moves
a cyan focus ring, A/Cross clicks, B/Circle goes back.

## Network setup

Ports: **UDP 47000** (game) and **TCP 47001** (lobby). Only the machine running the server (the host)
needs them open.

- **Windows** (elevated prompt):
  ```
  netsh advfirewall firewall add rule name="Evogen UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
  netsh advfirewall firewall add rule name="Evogen TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
  ```
  Or click **Allow** on the first-run firewall popup, and set the Wi-Fi network to **Private**.
- **Linux (ufw):** `sudo ufw allow 47000/udp && sudo ufw allow 47001/tcp`.

The lobby shows the host's address. If joining fails, follow the diagnosis order in
`docs/08-TESTING.md` §3 (ping, firewall, then a headless bot from the client machine).

## Diagnostics

- `tools/plot.py logs/<file>.csv` draws the report figures into `reports/figures/`
  (needs `pip install matplotlib`).
- `tools/evogen.lua` is a Wireshark dissector for UDP 47000 (header, acks, every message body:
  snapshots with own car and per-car delta masks, inputs, lap/track events, standings, part start/end)
  and TCP 47001 (lobby frames, with `TUNNEL` frames decoded as game packets). It marks reliable
  messages resent under a new sequence number as retransmissions (expert info).

  **Install:** Wireshark → Help → About Wireshark → Folders → *Personal Lua Plugins*; copy
  `tools/evogen.lua` there (create the folder if needed) and restart, or Analyze → Reload Lua Plugins.
  For other ports use Decode As… → UDP port → `EVOGEN` (TCP: `EVOGEN_LOBBY`). On Windows, capture
  two clients on one machine with Npcap's loopback adapter.

  **Example filters:**

  | Filter | Shows |
  |---|---|
  | `evogen` / `evogen_lobby` | all game / lobby traffic |
  | `evogen.type == 0x31 && evogen.snap.delta == 1` | delta snapshots |
  | `evogen.type == 0x31 && evogen.snap.baseline == -1` | full snapshots (start, after loss) |
  | `evogen.retransmit` | reliable messages sent again |
  | `evogen.type == 0x14` | `PART_END` classifications |
  | `evogen.event.code == 2` | lap times |
  | `evogen.type == 0x30 && evogen.part == 2` | race inputs |
  | `evogen_lobby.type == 0x58` | packets tunnelled over TCP (F6 mode) |

## Packaging (share it without Java)

```bash
./gradlew packageAll        # build/dist/EvogenRacing-<ver>-<os>-<arch>.zip and EvogenRacingServer-....zip
./gradlew :lwjgl3:zipApp    # only the game
./gradlew :server:zipApp    # only the headless server (for a cloud VM)
```
Each zip carries its own trimmed Java runtime (jpackage + jlink). `jpackage` builds for the OS it
runs on only; the GitHub workflow (`.github/workflows/release.yml`) builds Windows, macOS and Linux:

- **Release:** `git tag v0.2.0 && git push origin v0.2.0`. The zips appear on the Releases page.
- **Test build:** Actions → Package → *Run workflow*. The zips are attached to the run as artifacts.

Icons come from `packaging/evogen.{ico,icns,png}` (made from `assets/brand`).

## Assets

Fonts (Titillium Web, Orbitron, JetBrains Mono — OFL), Kenney Racing Kit cars and scenery (CC0),
CC0 engine and tyre sounds, CC0 music, and the original Evogen Racing logo are under `assets/`; see
`assets/CREDITS.md`. Every asset is optional: missing files get generated placeholders or silence.

## Documents

`docs/01-PRD.md` (requirements) · `docs/02-ARCHITECTURE.md` · `docs/03-PROTOCOL.md` (every byte) ·
`docs/04-RACE-WEEKEND.md` (rules) · `docs/race/race-netcode.md` · `docs/05-CLIENT-UX.md` ·
`docs/07-TASKS.md` (roadmap) · `docs/08-TESTING.md` · `docs/STATUS.md` (progress, decisions, measurements).

## Licence

MIT, see [LICENSE](LICENSE). The third-party assets under `assets/` keep their own licences (docs/06-ASSETS.md).
