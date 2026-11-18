# 07 · Task cards — Evogen Racing

One card = one Claude Code session: start it with `/implement-task <id>`, run `/clear` before the
next card. Each card lists what to read, the exact files, the steps, and how to prove it works.
Gradle commands use `./gradlew`; on Windows use `gradlew.bat`.

**Card legend:** 🧑 = a step only the human can do (second machine, Wireshark, looking at the screen).

**Wire rule for every card:** new message codes come from free ranges (`0x17–0x1F` session,
`0x27–0x2F` events, `0x33–0x3F` realtime, `0x59–0x5F` TCP lobby). The retired codes **0x12,
0x20–0x24 and 0x26** must never be reused (an old client would misread them). Every new message
gets an entry in `docs/03-PROTOCOL.md` §5, `MsgType.name()`, `tools/evogen.lua` and a round-trip
codec test. Never change `CarSim` constants or `FixedTrig` without updating `CarSimTest`'s expected
hash on purpose and recording why in `docs/STATUS.md`.

---

## Phase 1 — Mini Party (done, 2026-10-07 … 2026-10-15)

The original five-minigame party game. The cards were completed and are kept here as history only;
their bodies referenced games that no longer exist. See `docs/STATUS.md` → Log for what each built.

- T00 · Repository and project skeleton
- T01 · `common`: protocol foundation and codecs
- T02 · Conditioner, metrics, CSV
- T03 · Server core: UDP, TCP lobby, session FSM, stub game
- T04 · `netclient`: ClientSession and headless bots
- T05 · libGDX client shell: services, splash, connect, overlays
- T06 · Session flow screens
- T07 · Russian Roulette *(removed in E00)*
- T08 · Gold Rush Lite *(removed in E00)*
- T09 · Neon Race I — sim, server, prediction, reconciliation
- T10 · Neon Race II — interpolation, dead reckoning, delta snapshots
- T11 · Polish and audio pass
- T12 · Diagnostics complete: TCP toggle, CSV, plotting, Wireshark
- T13 · Games 4 and 5 *(removed in E00)*
- T14 · Packaging, scripts, README, clean-clone test

---

## E00 · Evogen pivot (done, 2026-10-22)

Branch `evogen-racing`. Turned Mini Party into **Evogen Racing**, a racing-only championship game.

- **Race only.** Removed Roulette, Gold Rush, King of the Hill and Shadow Hunt (shared code, server
  games, client views, bots, tests, assets, docs) and the minigame plug-in framework.
- **Race weekend.** `Session` is now LOBBY → COUNTDOWN → (STANDINGS → qualifying → CLASSIFICATION
  (grid) → race → CLASSIFICATION) per calendar track → FINAL. `RaceGame` (was `NeonRaceGame`) runs
  either part: qualifying = ghost cars, unlimited laps, best-lap ranking; race = grid from
  qualifying, F1 points 25/18/15/12/… Lap times are broadcast as `EVENT 2 LAP`.
- **Wire.** `WeekendPart` byte replaces the game id on channels 2 and 3; `STANDINGS` (0x11),
  `PART_START` (0x13), `PART_END` (0x14) replace the board/intro/minigame messages; 0x12, 0x20–0x24,
  0x26 retired. `--calendar`, `--quali-seconds` replace `--playlist`/`--rounds`.
- **Client.** `StandingsScreen`, `ClassificationScreen`, qualifying HUD (session clock, best-lap
  tower, lap callouts), calendar chips on the host screen, championship podium.
- **Rename.** Packages `party.*` → `evogen.*`, `EvogenGame`, artifacts `EvogenRacing` /
  `EvogenRacingServer`, systemd `evogen-server`, invite scheme `evogen://`, dissector `tools/evogen.lua`.
- **Assets.** New logo and icons, Titillium Web fonts, CC0 engine loop pitched by speed, CC0 tyre
  squeal when cornering, team cars on turntables in the menu.

---

## Phase 2 — Evogen Racing roadmap

### Recommended order

Networking first: this is a networks course, and every later card is easier to measure once the
transport can carry 16 cars and the experiment runner exists.

1. **E-NET-1** 16 cars · 2. **E-TOOL-2** experiment runner · 3. **E-NET-2** priority snapshots ·
4. **E-NET-3** redundant inputs · 5. **E-NET-4** adaptive interpolation · 6. **E-NET-13** LAN discovery ·
7. **E-TOOL-1** dissector polish · 8. **E-NET-5** input buffer + time dilation · 9. **E-NET-6**
contact prediction · 10. **E-NET-7** congestion control · 11. **E-NET-8** HMAC + challenge ·
12. **E-TOOL-3** soak test · 13. **E-TOOL-5** replays · 14. **E-TOOL-7** cheat check ·
15. **E-TOOL-6** ghost / time trial · 16. **E-GAME-1** fastest-lap point · 17. **E-GAME-2**
slipstream · 18. **E-GAME-11** spectator mode · 19. **E-NET-10** fragmentation · 20. **E-NET-9** MTU
discovery · 21. **E-TOOL-4** web dashboard · 22. **E-GAME-10** reverse-grid sprint · 23. **E-GAME-8**
elimination · 24. **E-GAME-9** teams · 25. **E-GAME-3** handling · 26. **E-GAME-4** tyres + pits ·
27. **E-GAME-6** track loader/editor · 28. **E-GAME-5** weather · 29. **E-GAME-7** kart mode ·
30. **E-NET-11** IPv6 · 31. **E-NET-12** NAT hole punching · 32. **E-PLAT-1** gamepad ·
33. **E-PLAT-3** split-screen · 34. **E-PLAT-4** browser spectator · 35. **E-PLAT-2** Android.
Polish cards fit anywhere: **E-POL-1** prediction toggle (do it before running experiment 1),
**E-POL-2** layered engine, **E-POL-3** helmets.

Cut order if time runs short: Android → browser spectator → kart mode → NAT punching → weather.
Never cut E-NET-1, E-NET-2, E-TOOL-2.

---

## E-NET · Networking

### E-NET-1 · Up to 16 cars

**Depends on:** E00 · **Read:** `docs/03-PROTOCOL.md` §5–§6, §10; `docs/race/race-netcode.md` §3–§4; `docs/04-RACE-WEEKEND.md`

**Why:** with 4 cars a snapshot is ~70 bytes and nothing interesting happens on the wire. 16 cars
makes the 1200-byte budget, delta encoding and priority (E-NET-2) matter.

**Files**
- modify `common/src/main/java/evogen/common/game/GameConstants.java` — `MAX_PLAYERS = 16`; add `MAX_GRID = 16`
- modify `common/src/main/java/evogen/common/game/race/Track.java`, `Tracks.java` — 16 start slots per track (two-by-two staggered grid behind the line); `TracksTest` checks every slot is on the road
- modify `common/src/main/java/evogen/common/game/race/RaceCodec.java` — `MAX_PLAYERS` from `GameConstants`; remote-car id stays `u8`; assert the full 15-remote quantised snapshot fits `Connection.MAX_PAYLOAD`
- modify `server/src/main/java/evogen/server/games/RaceGame.java` — arrays sized by `MAX_PLAYERS`; `drsZone` initialised with `Arrays.fill`
- modify `server/src/main/java/evogen/server/session/Session.java` — 16 `PlayerSlot`s; REJECT "Game full" at 17
- modify `core/src/main/java/evogen/client/screens/LobbyScreen.java` — 16 seats as a 4×4 grid of compact cards (avatar, name, ready); scroll not needed at 960×540
- modify `core/src/main/java/evogen/client/games/race/BroadcastHud.java`, `RaceView.java` — tower shows 16 rows at 18 px; `PLACES` array generated
- modify `core/src/main/java/evogen/client/services/Palette.java` — 16 team colours (keep the 4 colour-blind-safe originals first), seat → colour + badge shape
- modify `core/src/main/java/evogen/client/screens/StandingsScreen.java`, `ClassificationScreen.java`, `FinalScreen.java` — two columns past 8 rows
- modify `docs/03-PROTOCOL.md` §10 — bandwidth table for 16 cars

**Steps**
1. Raise the constant, fix every array that assumed 4 (`grep -rn "MAX_PLAYERS\|\[4\]\|{-1, -1, -1, -1}"`).
2. Grid slots: generate from the start line, 2 abreast, 24 px apart sideways, 36 px apart backwards.
3. UI: lay out for 16 first, then check 2 and 4 still look right.

**Acceptance**
- [ ] `./gradlew build` green; `TracksTest` checks 16 slots on every track.
- [ ] New `RaceCodecTest.sixteenCarQuantisedSnapshotFitsOnePacket` — full snapshot with 15 remotes ≤ 1188 bytes.
- [ ] `./gradlew :server:run --args="--calendar=monza --quali-seconds=20"` + `./gradlew :netclient:runBot --args="127.0.0.1 16"`: a full weekend completes; log shows no exception.
- [ ] Record snapshot bytes (full / delta) and kB/s per viewer at 16 cars in `docs/STATUS.md` → Measurements.
- [ ] 🧑 Client + 15 bots: lobby, tower, classification and podium readable.

### E-NET-2 · Priority snapshots with a byte budget (interest management)

**Depends on:** E-NET-1 · **Read:** `docs/race/race-netcode.md` §3–§4; Glenn Fiedler, "State Synchronization" (priority accumulator)

**Why:** send what matters to each viewer: nearby cars every tick, far cars less often, inside a
fixed byte budget per snapshot.

**Files**
- create `server/src/main/java/evogen/server/games/SnapshotPriority.java` — per viewer × car accumulator (`int`, no floats needed): each tick `acc += weight(viewer, car)`; pick cars by highest `acc` until the budget is used; reset picked cars to 0
- modify `server/src/main/java/evogen/server/games/RaceGame.java` — `writeSnapshotFor` writes only the chosen remotes; a car not sent this tick stays in the viewer's baseline
- modify `server/src/main/java/evogen/server/ServerConfig.java` — `--snapshot-budget=<bytes>` (default 400), `--priority=on|off`
- modify `common/src/main/java/evogen/common/game/race/RaceCodec.java` — remote count may be < present cars; reader keeps the previous value for missing cars (already per-id)
- modify `netclient/src/main/java/evogen/netclient/race/SnapshotBuffer.java` — interpolate per car between that car's own samples (cars now update at different rates)
- create `server/src/test/java/evogen/server/games/SnapshotPriorityTest.java`

**Steps**
1. Weight = base 1 + closeness (track-distance within 600 px → +4) + on-screen ahead of the viewer (+2) + the car directly ahead/behind in the race (+4). Integers only.
2. Budget counts bytes after delta encoding; always include the viewer's own car (it is not a remote).
3. Starvation guard: every car must be sent at least every 10 ticks.

**Acceptance**
- [ ] `SnapshotPriorityTest`: with a 100-byte budget and 15 cars, every car is sent at least once in any 10 ticks; the two nearest cars are sent every tick.
- [ ] Experiment (E-TOOL-2): kB/s per viewer at 16 cars, budget off vs 400 vs 200 bytes; interpolation error of near and far cars (F4 readout / CSV). Record in Measurements.
- [ ] 🧑 At 200 bytes the nearest cars still look smooth; far cars may step.

### E-NET-3 · Redundant inputs: measure and tune

**Depends on:** E-TOOL-2 · **Read:** `docs/race/race-netcode.md` §5–§6

**Why:** `INPUT_CMD` already carries the last 3 inputs (`RaceCodec.MAX_INPUTS`). Prove what that buys.

**Files**
- modify `common/src/main/java/evogen/common/game/race/RaceCodec.java` — `MAX_INPUTS` becomes a parameter (1..8); keep the wire format (`count u8`)
- modify `netclient/src/main/java/evogen/netclient/race/RacePredictor.java` — `recentInputs(…, n)`
- modify `core/src/main/java/evogen/client/EvogenGame.java` — launcher flag `--input-redundancy=N`; netgraph shows it
- modify `server/src/main/java/evogen/server/games/RaceGame.java` — expose `skipped`/`starved` per player in the log every 10 s
- add tests in `server/src/test/java/evogen/server/games/RaceGameTest.java` — with 20 % random packet loss and redundancy 3, `skipped` stays 0

**Acceptance**
- [ ] Table in Measurements: redundancy 1/2/3/5 × loss 0/5/10/20 % → skipped inputs per minute, max correction px, upload bytes/s.
- [ ] Default chosen from the data and written in Decisions.

### E-NET-4 · Adaptive interpolation delay

**Depends on:** E-TOOL-2 · **Read:** `docs/race/race-netcode.md` §7; RFC 3550 §A.8 (jitter)

**Files**
- create `netclient/src/main/java/evogen/netclient/race/InterpDelayController.java` — target delay = one tick + 2 × snapshot inter-arrival jitter + loss allowance (one extra tick per 5 % loss); change by at most 1 tick per second; clamp 1..12 ticks
- modify `core/src/main/java/evogen/client/games/race/RaceView.java` — use the controller unless `[` `]` was pressed (manual override shown in the netgraph)
- create `netclient/src/test/java/evogen/netclient/race/InterpDelayControllerTest.java`

**Acceptance**
- [ ] Test: steady 33 ms arrivals → delay settles at ≤ 3 ticks; ±40 ms jitter → rises to ≥ 5 within 5 s; drops back within 15 s after jitter stops.
- [ ] Experiment: per preset, % of frames extrapolating and average delay, fixed 100 ms vs adaptive.

### E-NET-5 · Server input buffer and client time dilation

**Depends on:** E-NET-3 · **Read:** Overwatch GDC 2017 netcode talk notes; `docs/race/race-netcode.md` §3

**Why:** keep 1–2 inputs waiting on the server for each player so `starved` stays near zero without
adding fixed lag: the client runs its prediction clock slightly fast or slow.

**Files**
- modify `server/src/main/java/evogen/server/games/RaceGame.java` — report each player's buffered input count in the snapshot own-car block (new field `inputBuffer u8`; bump the own-car flags in `RaceCodec`)
- modify `common/src/main/java/evogen/common/game/race/RaceCodec.java`, `RaceSnapshot.java` — the field + test
- modify `core/src/main/java/evogen/client/screens/GameScreen.java` — tick length = `TICK × (1 ± 0.03)` steered toward a buffer target of 2; visible in netgraph
- modify `netclient/src/main/java/evogen/netclient/bot/BotClient.java` — same dilation for bots

**Acceptance**
- [ ] `RaceCodecTest` round-trips the new field.
- [ ] At `wifi` preset, `starved` per minute drops by ≥ 80 % versus no dilation; extra input latency ≤ 1 tick. Numbers in Measurements.

### E-NET-6 · Predicting car-to-car contact

**Depends on:** E-NET-4 · **Read:** `docs/race/race-netcode.md` §12 (Collisions)

**Why:** today the client does not predict contact with other cars, so every bump is a visible
correction (`pred` in the netgraph).

**Files**
- modify `netclient/src/main/java/evogen/netclient/race/RacePredictor.java` — during replay, run `CarCollisions.resolve` against remote cars extrapolated to each replayed tick from `SnapshotBuffer`
- modify `netclient/src/main/java/evogen/netclient/race/SnapshotBuffer.java` — `poseAtTick(id, tick)` (extrapolate with speed and heading)
- add `netclient/src/test/java/evogen/netclient/race/RacePredictorTest.java` cases with a scripted remote car

**Acceptance**
- [ ] Test: two cars side by side at 150 ms RTT; mean correction per contact drops versus no contact prediction (record both).
- [ ] Experiment: correction px histogram during a 4-bot race with contact, before/after.

### E-NET-7 · Congestion control

**Depends on:** E-TOOL-2 · **Read:** RFC 8085 §3.1 (UDP guidelines), RFC 5348 (TFRC) for ideas

**Files**
- create `common/src/main/java/evogen/common/net/RateController.java` — AIMD on a send-rate budget (bytes/s): +5 % per RTT with loss < 2 %, ×0.7 on loss ≥ 5 % or SRTT rising 50 % over its minimum; floor = 1 snapshot every 3 ticks
- modify `common/src/main/java/evogen/common/net/Connection.java` — expose a loss estimate from acks; `RateController` advises
- modify `server/src/main/java/evogen/server/session/Session.java` — when a viewer's budget is low, skip snapshots for that viewer (never reliable messages) and feed the budget to E-NET-2
- create `common/src/test/java/evogen/common/net/RateControllerTest.java`

**Acceptance**
- [ ] Test: synthetic 10 % loss halves the rate within 3 RTTs; recovers within 10 s of loss stopping.
- [ ] Experiment with a bandwidth-limited conditioner profile (add `limitKbps` to `ConditionerProfile`): queueing delay with control on vs off.

### E-NET-8 · HMAC packet authentication and challenge handshake

**Depends on:** E00 · **Read:** `docs/03-PROTOCOL.md` §4

**Why:** today anyone who sniffs a token can spoof packets from another address, and nothing stops
packet tampering on the path.

**Wire changes**
- `0x05 CHALLENGE` (ch 0, S→C): `cookie bytes[16]` — sent in reply to JOIN_REQ from an unknown address; the server stores nothing (cookie = HMAC(serverSecret, address ‖ token ‖ time/10 s)).
- JOIN_REQ gains `cookie bytes[16]` (all zero on the first try).
- Every packet after JOIN_ACK carries an 8-byte truncated HMAC-SHA256 trailer over header + payload with a per-session key from the WELCOME (`sessionKey bytes[16]`, TCP). Bump `LobbyCodec.PROTO_VERSION` to 2.

**Files**
- modify `common/src/main/java/evogen/common/net/Connection.java`, `Header.java` (`FLAGS bit5 AUTH`), `MsgType.java`, `common/.../game/LobbyCodec.java`, `SessionCodec.java`
- create `common/src/main/java/evogen/common/net/PacketAuth.java` (`javax.crypto.Mac`, preallocated)
- modify `server/src/main/java/evogen/server/net/UdpServer.java`, `netclient/src/main/java/evogen/netclient/ClientSession.java`
- create `common/src/test/java/evogen/common/net/PacketAuthTest.java`

**Acceptance**
- [ ] Tests: a flipped bit fails verification; a replayed JOIN_REQ from another address without a valid cookie creates no `Connection`.
- [ ] Measured cost: µs per packet for MAC + verify; bytes added per packet (8) → % of a 16-car snapshot.
- [ ] 🧑 Wireshark: dissector shows the AUTH flag and trailer.

### E-NET-9 · Path MTU discovery

**Depends on:** E-NET-10 · **Read:** RFC 8899 (DPLPMTUD)

**Files**
- modify `common/src/main/java/evogen/common/net/Connection.java` — probe packets (PING padded to 1200, 1400, 1472) on the realtime channel; track the largest acked probe; `MAX_PACKET` becomes per-connection `pmtu`
- create `common/src/test/java/evogen/common/net/PmtuTest.java` with a conditioner that drops packets above a size

**Acceptance**
- [ ] Test: with a 1280-byte limit the connection settles at the 1200 probe and never sends larger.
- [ ] Measured: on LAN, 16-car snapshots fit in one packet at 1472.

### E-NET-10 · Fragmentation for large reliable messages

**Depends on:** E00 · **Read:** `docs/03-PROTOCOL.md` §9

**Files**
- modify `common/src/main/java/evogen/common/net/Connection.java` — split reliable bodies > `MAX_RELIABLE_BODY` with FLAGS.FRAG/FRAG_LAST and `group u16, index u8, count u8`; reassemble; drop incomplete groups after 2 s
- add `common/src/test/java/evogen/common/net/ConnectionTest.java` cases

**Acceptance**
- [ ] Test: a 4 KB message on CH_SESSION arrives intact and in order at 30 % loss; 1000 such messages interleaved with small ones.
- [ ] A 16-player `SESSION_START` (names up to 16 bytes) is sent as one message.

### E-NET-11 · IPv6

**Depends on:** E00

**Files**
- modify `server/src/main/java/evogen/server/net/UdpServer.java`, `TcpLobbyServer.java` — bind `::` dual-stack
- modify `netclient/src/main/java/evogen/netclient/JoinLink.java` — bracketed IPv6 in links `evogen://[fd7a::1]:47001`; invite codes for IPv4 only (IPv6 uses the link)
- modify `netclient/src/test/java/evogen/netclient/JoinLinkTest.java`

**Acceptance**
- [ ] `ClientServerIT` variant joins `::1`.
- [ ] 🧑 Two machines join over IPv6 link-local or Tailscale IPv6.

### E-NET-12 · NAT hole punching with a rendezvous helper

**Depends on:** E-NET-8 · **Read:** RFC 5128 (P2P across NATs)

**Why:** let friends on home routers join without Tailscale or port forwarding.

**Files**
- create module `rendezvous` (pure Java, like `server`): `evogen.rendezvous.RendezvousMain` — UDP 47010; hosts register (`0x59 REGISTER` code, public address seen), joiners look up by invite code, both get each other's public address
- modify `server/src/main/java/evogen/server/net/UdpServer.java` — on `PUNCH` notice, send 3 empty PINGs to the joiner's public address
- modify `netclient/src/main/java/evogen/netclient/ClientSession.java` — ask the rendezvous, punch, then JOIN_REQ to the host's public address
- modify `netclient/src/main/java/evogen/netclient/JoinLink.java` — "online" invite codes
- modify `packaging/server/*` — optional rendezvous service

**Acceptance**
- [ ] Unit test of the rendezvous message codecs; integration test on localhost with two fake NATs simulated by the conditioner (address rewrite).
- [ ] 🧑 Two home networks join without Tailscale; record which NAT types worked (symmetric NAT is expected to fail — fall back to Tailscale message).

### E-NET-13 · LAN discovery

**Depends on:** E00

**Why:** no more typing IPs on the same Wi-Fi.

**Wire:** UDP broadcast/multicast on port 47002 (new `Ports.DISCOVERY`): client sends
`0x5A DISCOVER` (`proto u8`); servers reply `0x5B ANNOUNCE` (`tcpPort u16, players u8, maxPlayers u8, phase u8, hostName str8, trackId u8`). Separate tiny socket, not the game `Connection`.

**Files**
- create `server/src/main/java/evogen/server/net/DiscoveryResponder.java` (thread, rate-limited 10 replies/s)
- create `netclient/src/main/java/evogen/netclient/LanBrowser.java` (sends to 255.255.255.255 and every interface broadcast address; collects replies for 1 s)
- create `common/src/main/java/evogen/common/net/DiscoveryCodec.java` + test
- modify `core/src/main/java/evogen/client/screens/ConnectScreen.java` — "Games on this network" list, click to fill the address; refresh every 3 s
- modify `packaging/server/install-server.sh` — open UDP 47002

**Acceptance**
- [ ] `DiscoveryCodecTest` round-trips; `LanBrowserIT` finds a server started on `127.0.0.1`.
- [ ] 🧑 Second machine on the same Wi-Fi sees the host listed within 3 s (note: client-isolated networks will not).

---

## E-TOOL · Tools, measurement, integrity

### E-TOOL-1 · Wireshark dissector polish

**Depends on:** E00 · **Read:** `tools/evogen.lua` (exists: header, flags, names, part byte), `docs/03-PROTOCOL.md`

**Files**
- modify `tools/evogen.lua` — decode SNAPSHOT (serverTick, baselineTick, phase, ticksLeft, own car, remote count), INPUT_CMD (seqs + buttons), EVENT TRACK/LAP, STANDINGS, PART_START/END; expert info for retransmits (same msgId, new seq); register TCP 47001 for lobby frames and TUNNEL
- modify `README.md` — install + example filters

**Acceptance**
- [ ] 🧑 Capture one weekend; screenshots of a decoded SNAPSHOT and PART_END for the report.

### E-TOOL-2 · Automated experiment runner and graphs

**Depends on:** E00 · **Read:** `docs/08-TESTING.md` §Experiments, `tools/plot.py`

**Files**
- create `netclient/src/main/java/evogen/netclient/bot/ExperimentMain.java` — starts an in-process server (`ServerMain.startInBackground`) and N bots with given presets, runs one race, writes per-bot CSV (bots get the same `CsvLogger` columns as the client)
- modify `netclient/build.gradle` — task `runExperiment`
- create `tools/experiments.sh` — the standard matrix: preset × snapshot mode × redundancy, 3 repetitions each, outputs to `reports/experiments/<date>/`
- modify `tools/plot.py` — one figure per experiment (RTT, bandwidth, correction, extrapolation %), with error bars

**Acceptance**
- [ ] `./gradlew :netclient:runExperiment --args="--bots=4 --preset=wifi --snapshot-mode=delta --laps=1"` finishes headless in < 3 min and writes CSVs.
- [ ] `tools/experiments.sh` + `python3 tools/plot.py reports/experiments/<date>` produce PNGs (needs `pip install matplotlib`).

### E-TOOL-3 · One-hour soak test

**Depends on:** E-TOOL-2

**Files**
- create `netclient/src/test/java/evogen/netclient/SoakIT.java` tagged `@Tag("soak")` (excluded from `build`; run with `./gradlew :netclient:soakTest`)
- modify `netclient/build.gradle` — `soakTest` task, `-Dsoak.minutes=60`

**Steps:** 16 bots, `bad` preset, back-to-back championships, random bot drops and reconnects every 2 min.

**Acceptance**
- [ ] No exception; heap after GC stable (± 10 %); reliable messages delivered = sent per bot; `undecodable` = 0; server tick overruns < 0.1 %.
- [ ] Numbers in Measurements.

### E-TOOL-4 · Live web dashboard for the server

**Depends on:** E00

**Files**
- create `server/src/main/java/evogen/server/web/Dashboard.java` — JDK `com.sun.net.httpserver.HttpServer` on 47080 (option `--dashboard-port`, 0 = off); `/` static HTML, `/state.json` (players, RTT, loss, kB/s, state, round, part) hand-written JSON (no Gson)
- create `server/src/main/resources/dashboard/index.html` — polls every 500 ms, small charts in canvas
- metrics read on the loop thread into an immutable snapshot (`volatile`), never touching `Session` from the HTTP thread

**Acceptance**
- [ ] Unit test of the JSON writer (escaping names).
- [ ] 🧑 Dashboard updates live during a 4-bot weekend.

### E-TOOL-5 · Replays from inputs

**Depends on:** E00 · **Read:** `.claude/rules/common-determinism.md`

**Why:** the sim is deterministic, so a replay is just the inputs: a few KB per race.

**Files**
- create `common/src/main/java/evogen/common/game/race/ReplayFile.java` — header (version, trackId, laps, grid, seed), then per tick the buttons of every car (run-length encoded); write/read
- modify `server/src/main/java/evogen/server/games/RaceGame.java` — record the buttons it consumed each tick; save `replays/<date>-<track>-<part>.evr` at the end
- create `core/src/main/java/evogen/client/screens/ReplayScreen.java` — re-simulates with `CarSim` + `CarCollisions` and draws with `RaceScene3D`; play/pause/×4/scrub (scrub = re-sim from start)
- modify `core/src/main/java/evogen/client/screens/MenuScreen.java` — REPLAYS button listing files
- create `common/src/test/java/evogen/common/game/race/ReplayFileTest.java`

**Acceptance**
- [ ] Test: replaying a recorded 4-bot race reproduces every car's final `CarState.hash()` and the placements.
- [ ] File size of a 3-lap 4-car race recorded in Measurements.

### E-TOOL-6 · Ghost car and time trial

**Depends on:** E-TOOL-5

**Files**
- modify `server/src/main/java/evogen/server/ServerConfig.java` — `--mode=timetrial`
- create a time-trial path in `Session`: one driver, unlimited laps for N minutes; best lap saved as a single-car replay `ghosts/<track>.evr`
- modify `core/src/main/java/evogen/client/games/race/RaceView.java` — draw the ghost (translucent car) from the best-lap replay, re-simulated locally in step with the lap timer
- delta-to-ghost readout in `BroadcastHud`

**Acceptance**
- [ ] Ghost follows its recorded line exactly (unit test: re-sim of the ghost lap ends at the finish line at `bestTicks`).
- [ ] 🧑 Drive against your own ghost on every track.

### E-TOOL-7 · Cheat check by re-simulation

**Depends on:** E-TOOL-5

**Why:** an authoritative server already prevents most cheats; this proves it and catches a modified
client claiming impossible inputs.

**Files**
- create `server/src/main/java/evogen/server/games/InputAudit.java` — flags input streams that are physically impossible for a human (e.g. > 20 button changes per second sustained, perfect frame-exact steering on every tick)
- create `tools/verify-replay` task (`server` main `ReplayVerifier`) — re-runs a replay and compares with the logged classification
- create `server/src/test/java/evogen/server/games/InputAuditTest.java`

**Acceptance**
- [ ] A doctored replay (one car's finish tick changed) is reported as a mismatch.
- [ ] Bots are not flagged by `InputAudit` over a full race.

---

## E-GAME · Gameplay

### E-GAME-1 · Fastest-lap bonus point

**Depends on:** E00 · **Files:** `Session.java` (+1 to the fastest race lap if classified in the top 10), `SessionCodec` unchanged (points field), `ClassificationScreen` ("+1 FL" chip), `docs/04-RACE-WEEKEND.md` §5
**Acceptance:** [ ] `SessionTest.fastestLapScoresOneExtraPoint` · [ ] classification shows the chip.

### E-GAME-2 · Slipstream

**Depends on:** E00 · **Read:** `.claude/rules/common-determinism.md`

**Files**
- modify `common/src/main/java/evogen/common/game/race/CarSim.java` — new overload `step(s, buttons, frozen, t, drsAllowed, towFactor)`; the old overloads unchanged so `CarSimTest`'s hash still matches
- create `common/src/main/java/evogen/common/game/race/Slipstream.java` — integer: within 90 px behind another car and within ±8° of its heading → top speed +6 %
- modify `RaceGame.java` (server) and `RacePredictor.java` (client predicts tow from interpolated remotes; corrections expected and measured)

**Acceptance:** [ ] `SlipstreamTest` (geometry, integer-only) · [ ] old hash unchanged · [ ] measured extra correction px with tow on.

### E-GAME-3 · Better handling and drift

**Depends on:** E-GAME-2 · **Files:** `CarSim.java` (lateral velocity state in `CarState`, grip limit as slip not clamp), `RacePredictor`, `RaceDriver` (bots must still lap), `CarSimTest` (**new expected hash, reason in STATUS Decisions**), `TracksTest` lap times
**Acceptance:** [ ] determinism test across two JVM runs · [ ] bots still finish every track under the cap · [ ] 🧑 drifting feels controllable.

### E-GAME-4 · Tyre wear and pit stops

**Depends on:** E-GAME-3 · **Files:** `CarState` (`tyreWear u8`), `CarSim` (grip × wear), `Track` (pit lane polyline + pit box), `RaceCodec` own-car field, `BroadcastHud` tyre gauge, `RaceGame` (pit stop = 3 s stationary in the box resets wear), `--laps` default 5 when tyres on (`--tyres=on`)
**Acceptance:** [ ] wear and pit stop in unit tests · [ ] a 5-lap race where a 1-stop beats a 0-stop for the bot driver.

### E-GAME-5 · Weather

**Depends on:** E-GAME-3 · **Files:** `Track` grip multiplier, `RaceGame` (server-chosen weather per round, sent in `PART_START` → bump: new field `weather u8`), `RaceScene3D` (rain particles, wet asphalt shine), `Sfx` rain loop (CC0)
**Acceptance:** [ ] codec test for the new field · [ ] wet lap times ~8 % slower for bots.

### E-GAME-6 · Track loader and editor

**Depends on:** E00 · **Files:** `common/.../race/TrackFile.java` (text format: name, world size, half-width, centreline points, checkpoints, DRS zones, start), `Tracks.java` loads built-ins + `tracks/*.trk`, `core/.../screens/TrackEditorScreen.java` (click to place points, drag, test-drive), server sends custom track data to clients in `PART_START` (new reliable message `0x17 TRACK_DATA` on CH_SESSION; needs E-NET-10 for big tracks)
**Acceptance:** [ ] round-trip test of the file format · [ ] `TracksTest` rules applied to loaded tracks · [ ] a custom track plays end to end with bots.

### E-GAME-7 · Kart mode with server-decided item boxes

**Depends on:** E-GAME-6 · **Why:** hidden information again: only the server decides items.
**Wire:** `EVENT 3 ITEM_GOT` (private, sent with `ctx.sendTo` to the driver only), `EVENT 4 ITEM_USED` (public), `INPUT_CMD` ACTION reused for "use item" when `--mode=kart`.
**Files:** `server/.../games/ItemBoxes.java` (positions per track, respawn 3 s, item odds by race position via `SplittableRandom`), items: boost, oil (slows the car behind), shield; `RaceCodec` own-car `item u8`; `RaceView` item slot HUD
**Acceptance:** [ ] test: other viewers never receive another driver's item before it is used (scan all broadcasts) · [ ] bots use items.

### E-GAME-8 · Elimination mode

**Depends on:** E00 · **Files:** `RaceGame` (`--mode=elimination`: last car at the end of each lap from lap 2 is out; becomes a spectator), `RaceView` lower third "OUT", classification order = elimination order reversed
**Acceptance:** [ ] `RaceGameTest.eliminationRemovesLastCarEachLap`.

### E-GAME-9 · Team racing

**Depends on:** E-NET-1 · **Files:** `PlayerInfo` (team u8 in the flags byte bits 2–3 → bump proto), lobby team picker, `Scoring` team totals, `StandingsScreen` constructors' table, team colours
**Acceptance:** [ ] codec test · [ ] constructors' championship correct in `SessionTest`.

### E-GAME-10 · Reverse-grid sprint option

**Depends on:** E00 · **Files:** `ServerConfig` `--sprint=on`; `Session` adds a short sprint (laps/2) after qualifying with the top half reversed; sprint points 8-7-6-5-4-3-2-1; new `WeekendPart.SPRINT(3)`; `docs/04-RACE-WEEKEND.md`
**Acceptance:** [ ] `SessionTest` flow quali → sprint → race; [ ] grid reversal correct for 2, 3, 4 and 16 drivers.

### E-GAME-11 · Spectator mode

**Depends on:** E00 · **Wire:** HELLO flag `spectator` (proto bump); server gives no seat (ids 100+), sends snapshots for the leader's view with a larger interpolation delay; spectators cannot send INPUT_CMD
**Files:** `Session` spectator list (max 8), `LobbyScreen` spectator count, `RaceView` TV cameras only, `ConnectScreen` "Watch" button
**Acceptance:** [ ] `SessionTest.spectatorsGetSnapshotsButCannotDrive` · [ ] 🧑 watch a 4-bot weekend from a second machine.

### E-GAME-12 · Optional damage

**Depends on:** E-GAME-3 · **Why:** contact and barriers should cost something, but only for groups that want it.
**Rule:** `--damage=on` (default off), races and sprints only. `Track.damage` carries the rule like the weather does (TRACK flags bit3, replay flag bit5), so the server, the predictor, the replay and the cheat check all step the same sim. `CarState.damage` 0..100: impact above 1 px/tick adds 8 % per px/tick; costs up to 30 % of top speed and acceleration. No repair.
**Wire:** own-car extension gains `damage u8` (only when non-zero); remote flags bit2 = at least 50 % damaged.
**Files:** `Track`, `CarState`, `CarSim`, `CarCollisions`, `RemoteCar`, `RaceCodec`, `ReplayFile`, `ServerConfig`, `RaceGame`, `RacePredictor`, `RaceView`/`BroadcastHud` (damage readout), `EvogenGame` (`--damage` launch option for a hosted game), docs.
**Acceptance:** [ ] `CarSimTest.matchesKnownHash` unchanged (rule off = old sim, bit for bit) · [ ] `DamageTest` · [ ] codec round trip, old layout when undamaged · [ ] `RaceReplayTest.raceWithDamageReplaysExactly` · [ ] `RacePredictorTest.barrierDamageIsPredictedExactly`.

---

## E-PLAT · Platforms and input

### E-PLAT-1 · Gamepad support

**Depends on:** E00 · **Files:** `core/build.gradle` (`com.badlogicgames.gdx-controllers:gdx-controllers-core` + desktop), `core/.../input/GamepadInput.java` (triggers = throttle/brake, stick = steer with deadzone → still digital `Buttons` bits; analogue steering is E-GAME-3 territory), `RaceView.fixedTick` merges keyboard + pad, menu navigation with the D-pad
**Acceptance:** [ ] 🧑 Xbox and PlayStation pads drive and navigate menus.

### E-PLAT-2 · Android build

**Depends on:** E-PLAT-1 · **Files:** new `android` module (liftoff layout), touch controls overlay (left/right halves steer, buttons for throttle/brake/DRS), asset sizes, `ClientSession` on Android network threads, packaging APK in the release workflow
**Acceptance:** [ ] 🧑 phone joins a desktop host over Wi-Fi and finishes a race; [ ] APK in CI artifacts.

### E-PLAT-3 · Split-screen local + online

**Depends on:** E-PLAT-1 · **Files:** `EvogenGame` holds up to 2 `ClientSession`s (two seats from one machine), `GameScreen` renders two `RaceView`s into half viewports, keyboard (WASD vs arrows) or two pads
**Acceptance:** [ ] 🧑 two local players + one remote player race; [ ] frame time < 16 ms with two views.

### E-PLAT-4 · Browser spectator via WebSocket bridge

**Depends on:** E-GAME-11, E-TOOL-4 · **Files:** `server/.../web/SpectatorBridge.java` (JDK HTTP server upgrade to WebSocket written by hand — no library; frames per RFC 6455), sends compact JSON or the binary snapshot body at 10 Hz; `server/src/main/resources/spectator/index.html` (canvas top-down view, timing tower)
**Acceptance:** [ ] WebSocket handshake unit test (Sec-WebSocket-Accept) · [ ] 🧑 a phone browser shows the live race.

---

## E-POL · Polish and experiment helpers

### E-POL-1 · Prediction on/off debug key (experiment 1)

**Depends on:** E00 · **Read:** `docs/race/race-netcode.md` §6–§8, `docs/08-TESTING.md` §experiments

**Files:** modify `core/src/main/java/evogen/client/games/race/RaceView.java`,
`core/src/main/java/evogen/client/input/GlobalKeys.java`, `core/src/main/java/evogen/client/overlay/DebugFlags.java`.

**Steps**
1. Add `DebugFlags.predictionOff`, toggled by **P** while on track (toast in diagnostic pink).
2. When on, `RaceView` still predicts (inputs keep flowing) but draws and follows
   `predictor.lastAuthoritative` instead of `predicted`, so the driver feels the full round trip.
3. Add a `prediction` column (`on`/`off`) to the CSV row.

**Acceptance**
- [ ] `./gradlew build` green.
- [ ] 🧑 At the `wifi` preset (150 ms) the car visibly lags the key press with P on, and not with P off.
- [ ] A CSV captured with P toggled shows both values in the `prediction` column.

### E-POL-2 · Layered engine sound

**Depends on:** E00 · **Read:** `docs/06-ASSETS.md` (sounds), `core/.../services/Audio.java`

**Files:** add `assets/sfx/engine_low.ogg`, `engine_mid.ogg`, `engine_high.ogg` (domasx2 loops 0, 2, 5,
CC0), modify `Sfx.java`, `RaceView.java` (`updateEngineSound`), `assets/CREDITS.md`, `docs/06-ASSETS.md`.

**Steps**
1. Start the three loops together; crossfade by speed (low 0–40 %, mid 30–80 %, high 70 %+) and keep
   pitch within 0.8–1.3 so no layer sounds chipmunked.
2. Keep the single-file fallback: if a layer is missing, use `engine.ogg` as before.

**Acceptance**
- [ ] `./gradlew build` green; the game is silent but fine with `assets/sfx` empty.
- [ ] 🧑 Accelerating from the grid to top speed sounds continuous with no audible layer switch.

### E-POL-3 · Team helmets instead of animal portraits

**Depends on:** E00 · **Read:** `docs/05-CLIENT-UX.md` (identity), `core/.../fx/AvatarRenderer.java`

**Files:** modify `core/src/main/java/evogen/client/fx/AvatarRenderer.java`,
`core/src/main/java/evogen/client/fx/TextureFactory.java`; optionally `assets/avatars/helmet_*.png`.

**Steps**
1. Draw a helmet procedurally (shell + visor + stripe) in the player's colour with the shape badge
   kept, so identity is still colour + shape (NFR colour-blind rule).
2. The avatar index picks the stripe pattern (8 patterns) instead of the animal.
3. If `avatars/helmet_<i>.png` exists, use it, tinted; otherwise the procedural helmet.

**Acceptance**
- [ ] `./gradlew build` green.
- [ ] 🧑 Lobby, standings, classification and podium show helmets; two players with the same colour
  are still told apart by the badge shape.
