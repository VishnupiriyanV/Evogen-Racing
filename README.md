<div align="center">

<img src="assets/brand/png/evogen-symbol-512.png" alt="Evogen Racing" width="120">

# Evogen Racing

**A 2–16 driver LAN racing championship built on a reliable-UDP protocol.**

[![CI](https://github.com/VishnupiriyanV/Evogen-Racing/actions/workflows/ci.yml/badge.svg?branch=evogen-racing)](https://github.com/VishnupiriyanV/Evogen-Racing/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/VishnupiriyanV/Evogen-Racing?label=release)](https://github.com/VishnupiriyanV/Evogen-Racing/releases/latest)
![Java](https://img.shields.io/badge/Java-25-orange)
![libGDX](https://img.shields.io/badge/libGDX-1.14.2-e74a45)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

[Download](#download) · [Quick start](#quick-start) · [How it works](#how-it-works) · [Results](#measured-results) · [Build](#building-from-source)

<img src="docs/images/race.png" alt="Racing at night on Monza" width="820">

</div>

---

Every track on the calendar is a **race weekend**: qualifying sets the grid, then the race scores F1
points. The client is a 3D libGDX game; the server is headless, pure Java and authoritative over
everything that matters. There is **no networking or serialisation library** anywhere: every byte on
the wire is encoded explicitly with `ByteBuffer`, and the transport is tested under loss, jitter, reordering and
duplication.

| What you see | The networking behind it |
|---|---|
| Your car reacts instantly, even at 250 ms RTT | client-side prediction and reconciliation (unacknowledged inputs are replayed) |
| Other cars stay smooth at 5–10 % loss | interpolation with an adaptive delay that follows measured jitter |
| About 2 kB/s per player | per-viewer, quantised, delta-encoded snapshots against the last acked tick |
| Lap times, grid and points always agree | authoritative server; reliable ordered and unordered channels over UDP |
| Press F6 and the race stutters | the same packets tunnelled over TCP: head-of-line blocking, live |

## Features

**Racing**
- Championship of race weekends on nine circuits (Monza, Spa, Silverstone, Spielberg, Hungaroring,
  Barcelona, Melbourne, Austin and the short Neon Loop), from real centrelines
- Qualifying from the pit garages, reverse-grid sprints, elimination races, teams and a
  constructors' championship, fastest-lap bonus, slipstream, DRS, rain, optional damage, and
  night, dusk or day racing
- Up to 16 drivers, headless bots that race properly, local split-screen, gamepad support
- Replays and a ghost-car time trial, re-simulated bit-for-bit from recorded inputs
- A track editor and custom `.trk` circuits

**Networking**
- Reliable UDP with four channels, packet-level acks, RTT estimation (RFC 6298) and retransmission
- Redundant inputs, server input buffer with client time dilation, contact prediction
- Interest management with a per-packet byte budget, AIMD congestion control, fragmentation
- HMAC-authenticated packets, stateless join cookies, path MTU discovery (RFC 8899), IPv6
- LAN discovery, invite codes, NAT hole punching through a small rendezvous server, a TCP fallback
- Spectators, a browser live map over WebSocket, and a Wireshark dissector

<table>
  <tr>
    <td><img src="docs/images/menu.png" alt="Main menu"></td>
    <td><img src="docs/images/lobby.png" alt="Lobby with bots"></td>
  </tr>
  <tr>
    <td><img src="docs/images/race-kerbs.png" alt="Wheel-to-wheel through a chicane"></td>
    <td><img src="docs/images/netgraph.png" alt="Netgraph and debug overlay at 150 ms / 5 % loss"></td>
  </tr>
  <tr>
    <td><img src="docs/images/classification.png" alt="Race classification"></td>
    <td><img src="docs/images/podium.png" alt="Championship podium"></td>
  </tr>
</table>

## Download

Grab the zip for your system from the [latest release](https://github.com/VishnupiriyanV/Evogen-Racing/releases/latest).
Each zip ships its own Java runtime, so nothing else needs to be installed.

| System | Game | Dedicated server |
|---|---|---|
| Windows x64 | `EvogenRacing-<version>-windows-x64.zip` | `EvogenRacingServer-<version>-windows-x64.zip` |
| macOS (Apple silicon) | `EvogenRacing-<version>-macos-arm64.zip` | `EvogenRacingServer-<version>-macos-arm64.zip` |
| Linux x64 | `EvogenRacing-<version>-linux-x64.zip` | `EvogenRacingServer-<version>-linux-x64.zip` |
| Linux arm64 | `EvogenRacing-<version>-linux-arm64.zip` | `EvogenRacingServer-<version>-linux-arm64.zip` |

- **Windows:** run `EvogenRacing\EvogenRacing.exe`. The app is not code-signed, so SmartScreen may ask
  you to click *More info* → *Run anyway*.
- **macOS:** move `EvogenRacing.app` to Applications, then run
  `xattr -dr com.apple.quarantine /Applications/EvogenRacing.app` once.
- **Linux:** run `EvogenRacing/bin/EvogenRacing`.

## Quick start

1. **PLAY** → type a name, pick a helmet.
2. Under **Calendar (host)** pick the tracks, then **HOST GAME**.
3. In the lobby click **Add bot** (or press **F8**), then **READY UP**.

**Playing with friends on the same network:** the host clicks **COPY INVITE** and sends the code
(for example `0A1A1-VFDWS`) or link (`evogen://192.168.1.23:47001`). Friends paste it into
*Address or invite* and click **JOIN**. Over the internet, everyone can join the host's
[Tailscale](https://tailscale.com) network: the invite then carries both addresses, so one code works
for everybody.

The host needs **UDP 47000** and **TCP 47001** open:

```bash
# Linux (ufw)
sudo ufw allow 47000/udp && sudo ufw allow 47001/tcp
```
```bat
:: Windows (administrator prompt)
netsh advfirewall firewall add rule name="Evogen UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
netsh advfirewall firewall add rule name="Evogen TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
```

If a join fails, the game checks the connection step by step (address, lobby on TCP, game packets on
UDP) and says exactly what to fix; **CHECK CONNECTION** on the connect screen runs the same test at any
time. Campus and guest Wi-Fi often isolate devices from each other; if a friend cannot `ping` you, use a
phone hotspot or Tailscale.

### Controls

| Action | Keyboard | Gamepad |
|---|---|---|
| Throttle / brake | W, Up / Space, S, Down | right trigger, A / left trigger, B |
| Steer | A D, Left Right | left stick, D-pad |
| DRS (in a DRS zone) | E, Shift | right bumper, Y |
| Camera / look behind | C / hold B | — / left bumper |
| Menu | Esc | Start |

| Key | Diagnostics |
|---|---|
| F3 | netgraph: RTT, loss, bandwidth, prediction error, buffers |
| F4 | debug view: the server's copy of your car, corrections, interpolation buffers |
| F5 | cycle network presets: perfect → 50 ms / 1 % → 150 ms / 5 % → 250 ms / 10 % + reorder |
| F6 | switch transport UDP ↔ TCP (head-of-line blocking demo) |
| F7 | CSV capture to `logs/` · F2 screenshot · F9 split-screen · F11 fullscreen |
| `[` `]` / P | interpolation delay / prediction on-off |

## How it works

```mermaid
flowchart LR
    subgraph Client["Client (libGDX)"]
        Input[Input 30 Hz] --> Predictor[Prediction<br/>+ reconciliation]
        Snapshots[Snapshot buffer] --> Interp[Interpolation<br/>adaptive delay]
        Predictor --> View[3D view + HUD]
        Interp --> View
    end
    subgraph Server["Server (pure Java, headless)"]
        Loop[Session loop 30 Hz] --> Sim[Deterministic<br/>fixed-point sim]
        Sim --> Writer[Per-viewer<br/>delta snapshots]
    end
    Input -- "INPUT_CMD (redundant) · UDP ch 3" --> Loop
    Writer -- "SNAPSHOT · UDP ch 3" --> Snapshots
    Loop -- "events · ch 1/2 reliable" --> View
    Lobby[TCP lobby 47001] -.-> Loop
```

- **Transport.** A 12-byte header carries sequence, ack and a 32-bit ack field; acks are per packet,
  so a reliable message is resent only if the packet carrying it was lost. Channel 0–1 are reliable
  and ordered (control, session), channel 2 is reliable and unordered (race events), channel 3 is
  unreliable (inputs, snapshots).
- **Simulation.** Integer and Q16.16 fixed point at exactly 30 Hz, so the server, the client's
  predictor, bots and replays produce bit-identical states. A pinned hash test guards it.
- **Snapshots.** Written per viewer: the viewer's own car at full precision, other cars quantised
  and delta-encoded against the newest snapshot that viewer has acknowledged.
- **The part byte.** Every game message starts with the weekend part (qualifying, race, sprint), so
  a late qualifying packet can never touch the race.

The wire format is plain big-endian: a 12-byte header (protocol id, flags, type, channel, sequence,
ack and a 32-bit ack field), then message bodies written field by field with `ByteBuffer`.

### Measured results

| | |
|---|---|
| Delta snapshot, 16 cars | 121 B average (full: 210 B), ≈ 3.6 kB/s per viewer |
| 3 redundant inputs at 5 % loss | skipped inputs 86.7 → 0.5 per minute, +24 % upload |
| Adaptive interpolation delay at 150 ms / 5 % | extrapolated frames 1.6 % → 0.3 % |
| Time dilation at 150 ms / 5 % | starved inputs 0.67 → 0.04 per driver-minute |
| Contact prediction | corrections ≥ 4 px roughly halved, worst case 16.2 → 12.0 px |

## Building from source

Requires **JDK 25**.

```bash
./gradlew build                                   # compile and run all tests
./gradlew :lwjgl3:run                             # the game
./gradlew :server:run --args="--calendar=monza"   # dedicated server (UDP 47000, TCP 47001)
./gradlew :netclient:runBot --args="127.0.0.1 3"  # three headless bot drivers
./gradlew packageAll                              # self-contained zips in build/dist/
```

<details>
<summary><b>Server options</b></summary>

| Option | Default | Meaning |
|---|---|---|
| `--calendar` | `monza,spa,silverstone` | track names or ids 0–8, comma separated; `all`; `random` |
| `--laps` | 3 | race laps (1–99) |
| `--quali-seconds` | auto | qualifying length; `0` skips it (grid = seat order) |
| `--sprint` | off | `on`: a reverse-grid sprint between qualifying and the race |
| `--mode` | race | `elimination`: the last car is out every lap from lap 2 |
| `--weather` | dry | `wet` or `random` |
| `--time` | night | `day`, `dusk` or `random`: time of day on track (visual only; the host picks it with the TIME chip) |
| `--damage` | off | `on`: hard hits cost top speed and acceleration |
| `--tracks-dir` | `tracks` | folder of custom `*.trk` circuits |
| `--conditioner` | perfect | server-side network preset: `perfect`, `lan`, `wifi`, `bad` |
| `--snapshot-mode` | delta | `naive`, `quant`, `delta` (bandwidth experiment) |
| `--spectator-port` | off | serve a live browser map on this TCP port |
| `--udp-port` / `--tcp-port` | 47000 / 47001 | ports |
| `--seed`, `--log-dir` | time, `logs` | reproducible runs, log folder |

</details>

<details>
<summary><b>Client launch options</b></summary>

`--join=<invite>` · `--watch=<invite>` (spectate) · `--host=IP[:port]` · `--name=N` · `--autohost` ·
`--autoready` · `--preset=wifi` · `--debug` (netgraph and debug view on) · `--autoshot=SECONDS`

```bash
./gradlew :lwjgl3:run --args="--join=0A1A1-VFDWS --name=Ana"
```
</details>

<details>
<summary><b>Dedicated server on Linux or a cloud VM</b></summary>

```bash
unzip EvogenRacingServer-<version>-linux-<arch>.zip
sudo ./install-server.sh          # installs a systemd service and opens the firewall
journalctl -u evogen-server -f    # live log
```

Any free VM that allows UDP works (Oracle Cloud Always Free on Arm is a good fit). Open UDP 47000
and TCP 47001 in the provider's firewall, then join the VM's public IP.
</details>

<details>
<summary><b>Wireshark dissector</b></summary>

Copy `tools/evogen.lua` into Wireshark's *Personal Lua Plugins* folder (Help → About → Folders) and
restart. It decodes the header, acks and every message, and flags retransmissions.

| Filter | Shows |
|---|---|
| `evogen.type == 0x31 && evogen.snap.delta == 1` | delta snapshots |
| `evogen.retransmit` | reliable messages sent again |
| `evogen.event.code == 2` | lap times |
| `evogen_lobby.type == 0x58` | packets tunnelled over TCP (F6) |
</details>

## Project layout

```
common/      shared, pure Java: transport, codecs, deterministic car simulation
server/      headless authoritative server, session state machine, race logic
netclient/   client session, prediction, interpolation, headless bots, experiments
core/        libGDX game: screens, 3D race view, HUD, audio
lwjgl3/      desktop launcher
rendezvous/  small public helper for NAT hole punching
tools/       Wireshark dissector, experiment scripts and plots, asset generators
docs/images/ screenshots used in this README
```

## Testing

`./gradlew build` runs over 300 unit and integration tests, including a 10,000-message reliability
test at 30 % loss with duplication and reordering, a full client–server weekend with bots, replay
verification and a determinism hash. `tools/experiments.sh` reproduces the measurements above,
and `tools/plot.py` turns the CSV logs into graphs.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the ground rules (pure-Java modules, explicit wire
format, deterministic simulation).

## Credits and licence

Code is under the [MIT licence](LICENSE). Fonts (Titillium Web, Orbitron, JetBrains Mono) are OFL;
textures and models from Poly Haven, sounds and music from Kenney, OpenGameArt and BigSoundBank are
CC0; the F1 car model is CC0 by som_natalino; circuit layouts come from the TUMFTM racetrack
database (LGPL-3.0). Full details in [`assets/CREDITS.md`](assets/CREDITS.md).
