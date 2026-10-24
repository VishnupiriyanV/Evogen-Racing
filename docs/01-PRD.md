# 01 · Product Requirements Document — Evogen Racing

| | |
|---|---|
| Product | Evogen Racing — LAN racing championship, 2–4 drivers |
| Context | Computer Networks Lab project, 2026 |
| Real deliverable | A hand-written UDP transport with reliability, prediction, interpolation and per-viewer delta snapshots |
| Platform | Desktop (Windows, Linux, macOS). Java 25 LTS |
| Client tech | libGDX 1.14.2, LWJGL3 backend, 3D view of a 2D fixed-point simulation |
| Server tech | Pure Java, headless, no third-party runtime dependencies |
| History | Phase 1 shipped *Mini Party* (five minigames). On 2026-10-22 the project became race-only (branch `evogen-racing`) |

## 1. Problem and goal

A networks lab must demonstrate transport-layer understanding with evidence. A racing game is the
hardest honest test of a game protocol: inputs must feel instant, other cars must move smoothly
through loss and jitter, and every client must agree on the finish order. The game must work on a
LAN under injected loss and latency, look good enough to demo, and expose the network through live
diagnostics so an examiner can see the protocol working.

**Goal:** a championship of race weekends (qualifying + race on each track of a calendar) on top of
the Phase 1 transport, then a Phase 2 of networking features measured with the existing tooling.

## 2. Users

| User | Needs |
|---|---|
| **Drivers** (2–4 on a LAN or a tailnet) | Join by invite code or IP, pick a portrait, ready up, race a short championship (about 4 min per track), see who is champion. Never stuck. |
| **Examiner** | Sees the protocol: netgraph, server ghost vs predicted car, interpolation buffer, delta snapshot sizes, TCP-vs-UDP toggle. Asks "what happens at 10 % loss?" and you press F5. |
| **Developer (you + the agent)** | Small modules, clear specs, unit tests, bots that race properly, CSV logs for graphs. |

## 3. Scope

### In scope (built)
- Dedicated authoritative server (headless) + libGDX client + headless bot client.
- TCP lobby (join by IP or invite code, portrait, ready, countdown) and UDP racing.
- Reliable-UDP transport: seq/ack bitfield, RTT/RTO (RFC 6298), resend with Karn's rule, ordered and
  unordered reliable channels, unreliable realtime channel, heartbeat, timeout, reconnection.
- Network conditioner (delay, jitter, loss, duplication, reordering) with four presets.
- Championship flow: Lobby → (Standings → Qualifying → Grid → Race → Classification) × rounds →
  Podium → Lobby.
- Nine tracks: Neon Loop, Monza, Spa, Silverstone, Spielberg, Hungaroring, Barcelona, Melbourne, Austin (the last eight are real circuit layouts).
- On track: prediction, reconciliation, interpolation, delta snapshots, DRS, car contact in races.
- Diagnostics keys F1–F8 and F11.
- 3D presentation, broadcast-style HUD, engine and tyre audio, with fallbacks for every asset.
- Packaged builds for Windows, macOS and Linux; a dedicated-server kit with a systemd service.

### Out of scope
- Accounts, persistence between championships, matchmaking servers.
- Web builds. Localisation.
- Physics engines. Any networking or serialisation library.
- Everything listed under Phase 2 (§6) until its card is done.

## 4. Functional requirements

### 4.1 Connection and lobby
- **FR-1** The connect screen accepts a driver name (1–16 chars), a server address or invite code,
  and a portrait (8). **HOST GAME** starts an in-process server; **JOIN** connects to one.
- **FR-2** The host picks the **calendar** with four track chips on the connect screen (at least one
  stays ticked; the choice is saved). A dedicated server takes `--calendar`.
- **FR-3** The client connects to TCP 47001, sends HELLO, receives WELCOME (player id 0–3, token,
  UDP port), then joins UDP 47000 (JOIN_REQ/JOIN_ACK). Only a JOIN_REQ with a valid token creates a
  connection.
- **FR-4** Up to 4 drivers. A 5th gets REJECT "Game full"; a join during a championship gets
  "Game in progress" unless it carries a known token (reconnect).
- **FR-5** The lobby shows four seats with portrait, name, team colour + shape badge, ready state,
  connection state and a BOT tag. Any player can add a bot (button or F8). The lobby shows an invite
  code that carries the LAN address and, if present, the Tailscale address.
- **FR-6** When ≥ 2 drivers are present and all are ready, a 3 s countdown starts; un-readying or
  a new arrival cancels it.

### 4.2 Championship and race weekend (rules in `docs/04-RACE-WEEKEND.md`)
- **FR-7** A championship plays every track of the calendar in order. Each track is a weekend:
  qualifying, then the race.
- **FR-8** **Standings** (6 s) before every round: championship table with animated points bars and
  "+points" chips, and a card showing the next circuit.
- **FR-9** **Qualifying** (default 60 s, `--quali-seconds`, 0 skips it): all cars on track at once as
  ghosts (no contact), unlimited laps, every lap timed by the server and broadcast. Classification by
  best lap; drivers without a lap go to the back by progress. Qualifying scores nothing.
- **FR-10** The qualifying classification is the **grid**: pole starts in slot 0. Shown for 6 s as
  STARTING GRID with lap times.
- **FR-11** **Race** (default 3 laps, `--laps`): start lights during a 3 s countdown, car contact on,
  20 s for the others after the winner finishes, hard cap 150 s. Classification by finish order,
  then by progress.
- **FR-12** Race points 25, 18, 15, 12, 10, 8, 6, 4, 2, 1 by place. The race classification screen
  shows positions, best laps (fastest in violet) and the points flying into the totals.
- **FR-13** After the last round the **podium** shows the champion for 10 s; equal totals share a
  place. Then everyone returns to the lobby.
- **FR-14** A driver silent for 5 s is marked disconnected and keeps their seat and points; the car
  coasts. A reconnect with the token restores the current screen and the running session's state
  within 10 s.

### 4.3 On track (netcode in `docs/race/race-netcode.md`)
- **FR-15** The local car responds on the frame of the key press at 150 ms injected latency
  (client prediction); corrections from the server are replayed (reconciliation).
- **FR-16** Remote cars are drawn ~100 ms in the past by interpolation, with dead reckoning when
  snapshots are late; they stay smooth at 5 % loss.
- **FR-17** Snapshots are per viewer: own car at full precision, other cars quantised and
  delta-encoded against the last snapshot the viewer acknowledged.
- **FR-18** DRS: in a DRS zone, within 1 s of the car ahead from lap 2 (race) or any time
  (qualifying), E/Shift opens the flap for a higher top speed.
- **FR-19** Car contact in races is resolved on the server with integer maths; qualifying cars are
  ghosts.
- **FR-20** HUD: timing tower (race gaps or qualifying best laps), lap counter or session clock,
  start lights, lower thirds (lap, final lap, fastest lap, personal best, provisional pole),
  telemetry, DRS state, minimap on large tracks, chase and TV cameras (C).
- **FR-21** Audio: an engine loop pitched by the car's speed and a tyre squeal when cornering hard
  or sliding off track, plus UI, countdown and finish sounds and music per screen.
- **FR-22** All clients agree on every classification (the server decides; clients display).

### 4.4 Diagnostics and tooling
- **FR-23** F1 help page for the current part (qualifying or race) or the championship overview.
- **FR-24** F2 screenshot to `reports/shots/`.
- **FR-25** F3 netgraph: RTT with jitter band, loss in/out, bytes/s and packets/s, resends,
  duplicates, out-of-order, prediction error, buffer depth, interpolation delay, preset.
- **FR-26** F4 debug: server ghost for the own car with the correction in px, interpolation buffer
  bars, extrapolation markers, snapshot size and undecodable count.
- **FR-27** F5 cycles conditioner presets `perfect`, `lan` (50 ms / 1 %), `wifi` (150 ms / 5 %),
  `bad` (250 ms / 10 % + reorder).
- **FR-28** F6 toggles realtime traffic between UDP and a TCP tunnel (head-of-line blocking demo).
- **FR-29** F7 starts/stops CSV capture (one row per client tick).
- **FR-30** F8 adds a bot in the lobby; `:netclient:runBot` starts N headless bots against any server.
- **FR-31** F11 fullscreen. `[` `]` change the interpolation delay.
- **FR-32** `tools/evogen.lua` decodes the header, message names and the weekend part in Wireshark.

## 5. Non-functional requirements

| Id | Requirement | How it is verified |
|---|---|---|
| NFR-1 | Server tick and client prediction tick: 30 Hz exactly. Render ≥ 60 fps on a lab PC. | netgraph + log |
| NFR-2 | Reliable delivery: 10,000 messages arrive exactly once, in order, at 30 % loss. | `ConnectionTest` |
| NFR-3 | Determinism: replaying the same inputs reaches byte-identical car state on any JVM. | `CarSimTest` (fixed hash) |
| NFR-4 | Steady-state reconciliation correction < 2 px at 150 ms / 0 % loss. | F4 readout + CSV |
| NFR-5 | Datagrams ≤ 1200 bytes. A remote car costs ≤ 10 bytes per tick with delta encoding. | `RaceCodecTest` + netgraph |
| NFR-6 | Header is exactly 12 bytes, big-endian, as specified. | `HeaderTest` |
| NFR-7 | Zero third-party runtime dependencies in `common`, `server`, `netclient`. The client may use libGDX (+freetype). | Gradle files review |
| NFR-8 | No `float`/`double` in `common/src/main`. | grep in `.claude/rules/common-determinism.md` |
| NFR-9 | The game starts and is playable with an empty `assets/` folder. | manual test |
| NFR-10 | Works between two machines on a private LAN, and over Tailscale, with the firewall rules in docs/00. | manual test per networking card |
| NFR-11 | No GC pause > 20 ms during a race (`-Xlog:gc`). | gc log |
| NFR-12 | Player identity is colour + shape badge everywhere, readable for colour-blind players. Pink `#FF6EA8` is reserved for diagnostics. | visual review |
| NFR-13 | A late packet from qualifying can never affect the race: every game message carries the weekend part. | `SessionTest` |

## 6. Phase 2 (task cards in `docs/07-TASKS.md`)

| Group | Features |
|---|---|
| **Networking** (`E-NET-*`) | redundant inputs in every INPUT_CMD; adaptive interpolation delay from measured jitter; 8–16 cars with a per-packet byte budget and priority snapshots; server input buffer with client time dilation; car-contact prediction; congestion control; packet authentication (HMAC) and a challenge handshake; LAN discovery by UDP broadcast; MTU discovery; IPv6; NAT hole punching with a small rendezvous server |
| **Game modes** (`E-GAME-*`) | fastest-lap bonus point; slipstream; richer handling (grip, drift); tyre wear and pit stops; weather; elimination races; team racing; kart mode with server-dealt items; replays and a ghost time trial from the deterministic sim; a track editor |
| **Tooling** (`E-TOOL-*`) | scripted experiments with graphs; an hour-long 16-bot soak; a live web dashboard on the server; spectator clients; a browser viewer; dissector checks |
| **Platform** (`E-PLAT-*`) | gamepad; local split-screen next to online play; Android build |

## 7. User flow

```
[Splash] -> [Menu] -> [Connect: name, address/invite, portrait, calendar chips | HOST | JOIN]
   -> [Lobby: seats, invite code, Ready, Add bot] -> countdown 3 s
   -> per track: [Standings 6 s] -> [Qualifying] -> [Grid 6 s] -> [Race] -> [Classification 6 s]
   -> [Podium 10 s] -> [Lobby]
Esc on track opens a pause overlay (Resume / volume / Leave). Leave returns to Connect.
```

## 8. Success criteria

- **Pivot done (2026-10-22):** `./gradlew build` green; two bots complete qualifying, race and
  podium over the network in `ClientServerIT`; a human + bot championship runs on screen.
- **Phase 2 networking:** each E-NET card ships with a measured before/after number in
  `docs/STATUS.md` → Measurements (e.g. correction size at 5 % loss with and without redundant inputs).
- **Report-ready:** the experiments in `docs/08-TESTING.md` produce graphs from CSVs.
- **Freeze:** clean clone → `./gradlew build packageAll` → runs on a machine that is not yours.

## 9. Risks

| Risk | Mitigation |
|---|---|
| Campus Wi-Fi blocks client-to-client traffic | phone hotspot, own switch, or Tailscale (invite codes carry both addresses) |
| Host firewall drops joins | firewall commands in docs/00 and the README; the connect screen shows the diagnosis hint |
| More cars break the 1200-byte limit | E-NET-3 adds a byte budget and priority before raising `MAX_PLAYERS` |
| Determinism drift | fixed-point `common`, expected-hash test, own car sent at full precision |
| Agent rewrites protocol code wrongly | reference code with tests is copied, not rewritten; protocol-reviewer on every diff |
| Scope creep in Phase 2 | the report-critical cards come first (docs/00 roadmap) |
