# Mini Party

A 2–4 player LAN party game in 3D whose real subject is a hand-written reliable-UDP protocol.
Java 25, libGDX client, headless pure-Java server, no networking or serialisation libraries.

Five minigames, each showing off one networking idea:

| Game | Networking idea |
|---|---|
| **Buckshot Roulette** | commit–reveal: shell order and item deals are provably fair; the magnifier peek is sent only to you |
| **Gold Rush** | per-viewer hidden information: you only receive the values you dug |
| **Neon Race** | client prediction, reconciliation, interpolation, delta snapshots; F1 tracks, DRS, broadcast HUD |
| **King of the Hill** | server-side physics with lag compensation (shoves judged against what the shover saw) |
| **Shadow Hunt** | interest management: the server never sends what a player cannot see |

## Build

Requires **JDK 25** (the repo pins Temurin 25 in `mise.toml`; any JDK 25 works).

```bash
./gradlew build                 # compile + all tests
./gradlew :server:serverJar     # server/build/libs/server-all.jar
./gradlew :lwjgl3:jar           # lwjgl3/build/libs/mini-party.jar (assets and natives included)
```
On Windows use `gradlew.bat`.

## Download and play

From the repo's **Releases** page, download the zip for your system and unzip it. No Java needed.

- **Windows:** run `MiniParty\MiniParty.exe`. If SmartScreen warns, click *More info* -> *Run anyway*
  (the app is not code-signed).
- **macOS (Apple silicon):** move `MiniParty.app` to Applications, then once in Terminal run
  `xattr -dr com.apple.quarantine /Applications/MiniParty.app` (unsigned apps from the internet are
  blocked otherwise).
- **Linux:** run `MiniParty/bin/MiniParty`.

## Quick start: play with bots

```bash
./gradlew :lwjgl3:run
```
1. Type a name, pick an animal, click **HOST GAME**.
2. In the lobby, click **Add bot** (or press **F8**) up to three times.
3. Click **I'M READY**. The five games play in order, then the podium.

## Play with friends (same Wi-Fi or switch)

- **Host:** run the client, click **HOST GAME**, then **COPY INVITE** and send the link or the code
  (for example `0A1A1-VFDWS` or `miniparty://192.168.1.23:47001`).
- **Friends:** run the client, paste the code, link or IP into **Address or invite**, click **JOIN**.
- Open the ports first on Windows (see *Network setup* below).
- **Friends elsewhere:** everyone installs [Tailscale](https://tailscale.com) and joins the host's tailnet.
  When the host runs Tailscale, the invite carries both addresses (a longer code such as
  `0A18X-WHE8B-1J4ZMG5`, lobby label "WI-FI + TAILSCALE"); joiners try the Wi-Fi address first, then
  the Tailscale one, so the same code works for everybody.

## Run (all commands)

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

Example: `./gradlew :server:run --args="--playlist=1,2,3,4,5 --track=monaco"`.

Client launcher options: `--host=IP[:port] --join=<invite> --name=N --autoconnect --autohost --autoready
--preset=wifi --debug --title=T` (`--debug` opens the netgraph and debug overlays at start). With Gradle:
`./gradlew :lwjgl3:run --args="--join=0A1A1-VFDWS --name=Ana"`.

## Dedicated server (your PC or a free cloud VM)

Instead of one player clicking HOST GAME, run the server on its own; everyone (you too) clicks JOIN.
It keeps running when a game window closes, and needs no screen.

**Linux, as an always-on service** (home PC, Raspberry Pi 5, or a cloud VM):
```bash
unzip MiniPartyServer-<version>-linux-<arch>.zip      # from Releases, or ./gradlew :server:zipApp
sudo ./install-server.sh                                # installs, starts at boot, opens ufw/firewalld
journalctl -u miniparty-server -f                       # live log
```
Players join the machine's address (LAN IP, Tailscale IP, or the VM's public IP).

**Just run it** (any OS): `MiniPartyServer/bin/MiniPartyServer` (Windows: `MiniPartyServer.exe`), or
`./gradlew :server:run` from a checkout. Stop it with Ctrl+C.

**Free cloud VMs** that work (they allow UDP): Oracle Cloud *Always Free* (Arm, best), Google Cloud
e2-micro (US regions), AWS free tier (12 months). Pick the region nearest your players, open
**UDP 47000** and **TCP 47001** in the provider's firewall (on Oracle also in the VM:
`sudo iptables -I INPUT -p udp --dport 47000 -j ACCEPT && sudo iptables -I INPUT -p tcp --dport 47001 -j ACCEPT`),
use the `linux-arm64` zip on Arm machines, then install as above.

## Keys

| Key | Action |
|---|---|
| F1 or the **?** button (bottom-left) | how to play: rules, items and controls for the current game |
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

### In the games

| Game | Controls |
|---|---|
| Buckshot Roulette | 1–4 or click a player to aim, **S** aim at yourself, **SPACE** fire, **Q W E R T** use items |
| Gold Rush | click a tile or **1–9** (numpad layout) |
| Neon Race | **W/A/D** or arrows, **SPACE** (or S) brakes, you need it in corners, **E** or **Shift** DRS, **C** chase / TV camera |
| King of the Hill | **W/A/S/D** move, **SPACE** dash |
| Shadow Hunt | **W/A/S/D** move, **SPACE** scan (hunter) |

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

## Packaging (share it without Java)

```bash
./gradlew packageAll        # build/dist/MiniParty-<ver>-<os>-<arch>.zip and MiniPartyServer-....zip
./gradlew :lwjgl3:zipApp    # only the game
./gradlew :server:zipApp    # only the headless server (for a cloud VM)
```
Each zip carries its own trimmed Java runtime (jpackage + jlink), so players need nothing installed.
`jpackage` builds for the OS it runs on only; the GitHub workflow (`.github/workflows/release.yml`)
builds Windows, macOS and Linux:

- **Release:** `git tag v0.2.0 && git push origin v0.2.0`. The zips appear on the repo's Releases page.
- **Test build:** Actions -> Package -> *Run workflow*. The zips are attached to the run as artifacts.

Icons come from `packaging/miniparty.{ico,icns,png}` (made from `assets/brand`).

## Assets

Fonts (Google Fonts, OFL), Kenney 3D/2D art and sounds (CC0) and CC0 music (Juhani Junkala, congusbongus) are included under `assets/`; see
`assets/CREDITS.md`. Every asset is still optional: missing files get generated placeholders. Kenney OBJ
models need `python3 tools/split_obj_groups.py <files>` once (libGDX loads one material per group).

## Documents

`docs/01-PRD.md` (requirements) · `docs/02-ARCHITECTURE.md` · `docs/03-PROTOCOL.md` (every byte) ·
`docs/04-MINIGAME-FRAMEWORK.md` · `docs/games/` · `docs/05-CLIENT-UX.md` · `docs/08-TESTING.md` ·
`docs/STATUS.md` (progress log, decisions, measurements).
