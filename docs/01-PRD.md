# 01 · Product Requirements Document — Mini Party

| | |
|---|---|
| Product | Mini Party — LAN party game, 2–4 players |
| Context | Computer Networks Lab project, 2026. Submission Sat 31 Oct; code freeze Wed 28 Oct |
| Real deliverable | A hand-written UDP transport with reliability, prediction, interpolation and per-viewer state |
| Platform | Desktop (Windows primary; Linux/macOS should work). Java 25 LTS |
| Client tech | libGDX 1.14.2, LWJGL3 backend |
| Server tech | Pure Java, headless, no third-party runtime dependencies |
| Source of truth for intent | https://mini-party-site.vercel.app (plan, roadmap, milestones, stack) |

## 1. Problem and goal

A networks lab must demonstrate transport-layer understanding with evidence. A party game is the
vehicle: each minigame is the smallest playable thing that forces one networking problem. The game
must work reliably on a LAN under injected loss and latency, look polished enough to demo proudly,
and expose the network through live diagnostics so an examiner can *see* the protocol working.

**Goal:** ship three minigames (Russian Roulette, Gold Rush Lite, Neon Race) on a framework that
already carries all five (King of the Hill and Shadow Hunt as specced skeletons running in stub mode),
with instrumentation good enough to produce the report's five experiments.

## 2. Users

| User | Needs |
|---|---|
| **Players** (2–4 on a LAN) | Join quickly by IP, pick an avatar, ready up, play 3 short games (~6–8 min total), see who won. Readable at a glance, fun, never stuck. |
| **Examiner** | Sees the protocol: netgraph, server ghost vs predicted car, fairness verification, hidden-state proof, TCP-vs-UDP toggle. Can ask "what happens at 10 % loss?" and you press F5. |
| **Developer (you + the agent)** | Small modules, clear specs, unit tests, bots to fill seats, CSV logs for graphs. |

## 3. Scope

### In scope (MVP, must ship by 28 Oct)
- Dedicated authoritative server (headless) + libGDX client + headless bot client.
- TCP lobby (join by IP, avatar, ready, countdown) and UDP gameplay.
- Reliable-UDP transport: seq/ack bitfield, RTT/RTO (RFC 6298), resend with Karn's rule, ordered and
  unordered reliable channels, unreliable realtime channel, heartbeat, timeout, reconnection.
- Network conditioner (delay, jitter, loss, duplication, reordering) with four presets.
- Session flow: Lobby → Board → Intro → Minigame → Results (×N rounds) → Final podium → Lobby.
- Minigames: **Russian Roulette** (turn authority + commit–reveal), **Gold Rush Lite** (asymmetric
  state), **Neon Race** (prediction, reconciliation, interpolation, delta snapshots).
- Minigame framework with all five ids registered; games 4 and 5 run as stubs.
- Diagnostics: F1 help, F2 screenshot, F3 netgraph, F4 debug ghosts, F5 conditioner preset,
  F6 TCP transport toggle, F7 CSV capture, F8 spawn bot.
- Polished visuals and audio with procedural fallbacks for every asset.

### Out of scope
- Internet play through NAT, P2P, STUN/TURN, matchmaking servers, accounts, persistence.
- Mobile / web builds. Controllers. Localisation. Settings menus beyond volume and name.
- King of the Hill and Shadow Hunt gameplay (specs + skeletons only; build only if ahead on 18 Oct).
- 3D. Physics engines. Any networking/serialisation library.

## 4. Functional requirements

### 4.1 Connection and lobby
- **FR-1** The connect screen accepts a player name (1–16 chars), server IP/host and an avatar
  (8 animals). A **Host** button starts an in-process server and connects to it.
- **FR-2** The client connects to the server's TCP lobby port (47001), sends HELLO, receives WELCOME
  (player id 0–3, session token, UDP port), then establishes UDP (JOIN_REQ/JOIN_ACK on 47000).
- **FR-3** The server accepts up to 4 players. A 5th receives REJECT "Game full". A join during a
  running session receives REJECT "Game in progress" unless it carries a known token (reconnect).
- **FR-4** The lobby shows four seats with avatar, name, seat colour + shape badge, ready state,
  connection state and a "BOT" tag. Players toggle Ready. Any player can add a bot to an empty seat.
- **FR-5** When ≥ 2 players are present and all are ready, a 3-second countdown starts; un-readying
  cancels it. At zero the session starts.

### 4.2 Session
- **FR-6** A session plays a playlist of minigames (default: Roulette, Gold Rush, Neon Race). The
  playlist and round count are server CLI options.
- **FR-7** Between games the **Board** shows cumulative scores (animated bars) and the next game for
  5 s; the **Intro** shows the game's title, rules (≤ 3 lines) and controls for 6 s; **Results** shows
  placements and points for 5 s; the **Final** podium shows for 8 s, then everyone returns to Lobby.
- **FR-8** Points per minigame by placement: 1st 5, 2nd 3, 3rd 1, 4th 0. Ties share the placement
  and its points.
- **FR-9** A player whose UDP connection is silent for 5 s is marked disconnected (greyed in UI).
  They keep their seat for the whole session. Their turns auto-resolve; in realtime games they idle.
- **FR-10** A disconnected client can rejoin within the session using its token and is back in the
  correct state within 10 s (current screen, scores, and the running game's full state).

### 4.3 Minigames (details in `docs/games/`)
- **FR-11 Russian Roulette** — turn-based. 6-chamber cylinder, 1 bullet. On their turn a player
  PULLs (or once per game SPINs then pulls). Click → next player; BANG → eliminated. Last alive wins.
  The chamber is decided by commit–reveal; every client verifies the reveal and shows "Verified fair"
  or "TAMPER DETECTED".
- **FR-12 Gold Rush Lite** — 3×3 grid of hidden values. 3 simultaneous dig phases. Only the digger
  learns a tile's value; others only see that it was dug. Showdown reveals everything. Highest total
  wins. The hidden values must never be transmitted to other clients until the showdown.
- **FR-13 Neon Race** — top-down race, 3 laps, 4 checkpoints, ghost cars (no car–car collision).
  Local car responds on the same frame as the key press at 150 ms injected latency. Remote cars are
  smooth at 5 % loss. All clients agree on finish order.
- **FR-14 King of the Hill / Shadow Hunt** — registered; selecting them runs the stub (intro card,
  short wait, random placements) until implemented.

### 4.4 Diagnostics and tooling
- **FR-15** F3 netgraph: RTT (smoothed) with jitter band, loss in/out %, bytes/s and packets/s in/out,
  resends, duplicates, out-of-order, prediction error (px), snapshot buffer depth, conditioner preset.
- **FR-16** F4 debug: server ghost (hollow pink outline + error line + px label) for own car;
  interpolation buffer bars; dashed outline when dead-reckoning; in Gold Rush, a "what I was told"
  panel; in Roulette, the commit hash and verification log.
- **FR-17** F5 cycles conditioner presets: `perfect`, `lan` (50 ms RTT / 1 %), `wifi`
  (150 ms / 5 %), `bad` (250 ms / 10 % + reorder). Default in development: `lan`.
- **FR-18** F6 toggles realtime traffic between the UDP stack and TCP (head-of-line demo).
- **FR-19** F7 starts/stops CSV capture (one row per client tick). F2 saves a PNG screenshot.
- **FR-20** F8 (or the lobby "Add bot" button) starts a headless bot in a free seat. A standalone bot
  launcher can start N bots against any server.

## 5. Non-functional requirements

| Id | Requirement | How it is verified |
|---|---|---|
| NFR-1 | Server tick and client prediction tick: 30 Hz exactly. Render ≥ 60 fps on a lab PC. | netgraph + log |
| NFR-2 | Reliable delivery: 10,000 messages arrive exactly once, in order, at 30 % loss. | `ConnectionTest` |
| NFR-3 | Determinism: two JVMs replaying the same 600 inputs reach byte-identical car state. | `CarSimTest` (fixed hash) |
| NFR-4 | Steady-state reconciliation correction < 2 px at 150 ms / 0 % loss. | F4 readout + CSV |
| NFR-5 | Datagrams ≤ 1200 bytes. Remote car ≤ 10 bytes per tick with delta encoding. | unit test + netgraph |
| NFR-6 | Header is exactly 12 bytes, big-endian, as specified. | `HeaderTest` |
| NFR-7 | Zero third-party runtime dependencies in `common`, `server`, `netclient`. Client may use libGDX (+freetype). | Gradle files review |
| NFR-8 | No `float`/`double` in `common/src/main`. | grep check in build docs |
| NFR-9 | The game starts and is playable with an empty `assets/` folder. | manual test T05 |
| NFR-10 | Works between two Windows machines on a private LAN through the firewall rules in docs/08. | manual test each milestone |
| NFR-11 | No GC pause > 20 ms during a race on a lab PC (log with `-Xlog:gc`). | gc log |
| NFR-12 | Every UI element readable for colour-blind players: player identity = colour + shape badge. | visual review |

## 6. User flow

```
[Splash/loading] -> [Connect: name, IP, avatar | Host | Join] -> [Lobby: seats, Ready, Add bot]
   -> countdown 3 s -> [Board 5 s] -> [Intro 6 s] -> [Minigame] -> [Results 5 s]
   -> (next round) [Board] ... -> [Final podium 8 s] -> [Lobby]
Esc on any in-game screen opens a small pause overlay (Resume / Leave). Leave returns to Connect.
```

## 7. Success criteria (the milestones from the site, re-dated)

- **First playable (target Wed 14 Oct):** you + 3 bots complete a Roulette round; all four see the
  same result; each client verifies the reveal; a tampered seed (`--tamper-roulette`) is detected.
- **MVP (target Sun 18 Oct):** three games shipped; a four-car race finishes with identical order on
  all clients; a Wireshark capture on a non-digging client contains zero bytes of another player's
  dig result.
- **Demo-ready (target Thu 22 Oct):** all diagnostics keys work; TCP-vs-UDP toggle visibly differs at
  3–5 % loss; CSVs feed `tools/plot.py`.
- **Freeze (Wed 28 Oct):** clean clone → `./gradlew build` → runs on a machine that is not yours.

## 8. Risks

| Risk | Mitigation |
|---|---|
| libGDX setup / natives on lab PCs | gdx-liftoff project; `jpackage` bundle in T14; test on lab PC by 22 Oct |
| Weak agent writes subtly wrong protocol code | reference code with 29 tests is copied, not rewritten |
| Determinism drift | fixed-point `common`, expected-hash test, own car sent at full precision |
| Scope creep into art | asset fallbacks; polish is one task (T11) after games work |
| Demo network (client isolation, UDP blocked) | own switch or phone hotspot; screen-recording fallback |
| Time | cut order in `00-START-HERE.md`; stubs keep the five-game pipeline alive |

## 9. Open questions (answer in `docs/STATUS.md` → Decisions)

1. Does your rubric award marks for graphics? (If not, T11 polish can shrink.)
2. Do you already have a working transport from earlier weeks? (T00 handles both cases.)
3. Will the demo machines allow running a JDK, or do you need the `jpackage` bundle? (Default: bundle.)
