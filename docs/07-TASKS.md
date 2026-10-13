# 07 · Task cards

One card = one Claude Code session: start it with `/implement-task Txx`, run `/clear` before the next card. Do them in order. Each card lists what to read, the exact files,
the steps, and how to prove it works. "Copy (R)" means copy from `docs/reference/` verbatim.
Gradle commands use `./gradlew`; on Windows use `gradlew.bat`.

**Card legend:** 🧑 = a step only the human can do (GUI tool, second machine, looking at the screen).

---

## T00 · Repository and project skeleton

**Depends on:** nothing · **Read:** `CLAUDE.md`, `docs/02-ARCHITECTURE.md` §2, `docs/00-START-HERE.md`

🧑 **Generate the libGDX project** with gdx-liftoff 1.14.2.3 (https://github.com/libgdx/gdx-liftoff/releases):
| Field | Value |
|---|---|
| Project name | `mini-party` |
| Package | `party.client` |
| Main class | `MiniPartyGame` |
| Destination | the repo root (or an empty folder, then move the contents in) |
| Platforms | **Core** and **LWJGL3** only (untick Android, iOS, HTML, Headless) |
| Languages | Java only |
| Extensions | **FreeType** (official). Nothing else |
| Third-party | none |
| Template | **Game** (a `Game` subclass with a first screen) |
| Advanced | libGDX version `1.14.2`; Java version **25** (if not offered, the highest available; the agent fixes it below); "Generate skin" off |

🧑 **If you already have code** from earlier weeks: move it to `legacy/` (not included in Gradle).
Tell Claude in this session whether your old transport tests pass. Default decision: use
`docs/reference/` (record the decision in `docs/STATUS.md`).

**Agent files:**
- modify `settings.gradle` — add `include 'common', 'server', 'netclient'`
- create `common/build.gradle`, `server/build.gradle`, `netclient/build.gradle` — exactly as docs/02 §2.1
- modify `core/build.gradle` — add `api project(':netclient')` and `api project(':server')`; ensure Java release 25
- modify `lwjgl3/src/main/java/party/client/lwjgl3/Lwjgl3Launcher.java` — title "Mini Party", windowed 1280 × 720, resizable, vsync on, `setForegroundFPS(refreshRate + 1)`
- modify `core/src/main/java/party/client/MiniPartyGame.java` — clear to `#0E0B16` each frame (temporary)
- create `common/src/main/java/party/common/util/Log.java` — `static void info/warn/error(String fmt, Object... args)`, format `[HH:mm:ss.SSS][thread][LVL] msg`, `static void toFile(Path)` to also append to a file
- create `common/src/main/java/party/common/game/GameConstants.java` — `TICK_HZ = 30`, `TICK_NS = 33_333_333L`, `MAX_PLAYERS = 4`, `MIN_PLAYERS = 2`
- create `server/src/main/java/party/server/ServerMain.java` — temporary: `Log.info("server ok")`
- create `netclient/src/main/java/party/netclient/bot/BotMain.java` — temporary: prints usage `BotMain <host> <count>`
- modify `.gitignore` — add `build/`, `.gradle/`, `logs/`, `reports/`, `*.iml`, `.idea/`, `out/`
- ensure `docs/STATUS.md` exists (it ships with the pack)
- add `CLAUDE.local.md` and `.claude/settings.local.json` to `.gitignore` (personal Claude Code files)

**Acceptance**
- [ ] `./gradlew build` succeeds.
- [ ] `./gradlew :server:run` prints `server ok`.
- [ ] `./gradlew :lwjgl3:run` opens a 1280 × 720 dark window titled "Mini Party". 🧑
- [ ] `grep -rn "com.badlogic" common server netclient` prints nothing.
- Tag: `v0.1-skeleton`

---

## T01 · `common`: protocol foundation and codecs

**Depends on:** T00 · **Read:** `docs/03-PROTOCOL.md` (all), `docs/04-MINIGAME-FRAMEWORK.md` §1, `docs/reference/README.md`

**Copy (R)** into `common/src/main/java/party/common/...` (keep packages): `net/Header`, `net/Seq`,
`net/AckTracker`, `net/RttEstimator`, `net/Connection`, `math/Fixed`, `math/FixedTrig`,
`game/race/{Buttons,Track,Tracks,CarState,CarSim}`, `game/roulette/RouletteRng`.
**Copy (R)** all files in `docs/reference/tests/` into `common/src/test/java/` under the package each
file declares (e.g. `SeqTest` → `common/src/test/java/party/common/net/SeqTest.java`).

**Create** (`common/src/main/java/party/common/`):
- `net/MsgType.java` — every code from docs/03 §5.1 and §5.2 as `public static final int`, plus
  `static String name(int code)` (switch) for logs.
- `net/Ports.java` — `UDP = 47000`, `TCP = 47001`.
- `net/ByteIO.java` — `putU8, getU8, putU16, getU16, putI16, getI16, getU32 (long), putString(buf, s, maxBytes)` (u8 length + UTF-8, truncating on a character boundary), `getString`.
- `net/TcpFrames.java` — `write(DataOutputStream, int type, byte[] payload, int len)` (synchronise on the stream), `Frame read(DataInputStream)` (record `Frame(int type, byte[] payload)`), max 4096, throws `IOException` on bad length.
- `game/MinigameId.java` — enum per docs/04 §1.
- `game/PlayerInfo.java` — record + `write(ByteBuffer)` / `static read(ByteBuffer)` per docs/03 §5.1.
- `game/Scoring.java` — `pointsFor(placement)` (1→5, 2→3, 3→1, else 0); `Map<Integer,Integer> placementsFromScores(Map<Integer,Integer> scoreById)` — higher is better, ties share placement, next placement skips (competition ranking 1,1,3,4).
- `game/LobbyCodec.java` — static encode/decode for HELLO, WELCOME, LOBBY_STATE, SET_READY, SET_AVATAR, REJECT, SET_TRANSPORT. Decoders return records (`Hello`, `Welcome`, `LobbyState(phase, countdownTicks, List<LobbySeat>)`, …).
- `game/SessionCodec.java` — encode into a caller `ByteBuffer`, decode into records, for JOIN_REQ, JOIN_ACK, DISCONNECT, SESSION_START, BOARD_STATE, MINIGAME_INTRO, MINIGAME_START, MINIGAME_END, SESSION_END, PLAYER_STATUS.

**Tests:** `ByteIOTest` (unsigned edges, UTF-8 truncation), `ScoringTest` (ties, 2–4 players),
`LobbyCodecTest`, `SessionCodecTest` (every message round-trips; field values at their maxima).

**Acceptance**
- [ ] `./gradlew :common:test` green — the 29 reference tests plus the new ones.
- [ ] `grep -rnE "^[^/*]*\b(float|double)\b" common/src/main/java` prints nothing.
- Tag: `v0.2-codec`

---

## T02 · Conditioner, metrics, CSV

**Depends on:** T01 · **Read:** docs/03 §7–8, docs/05 §11 (netgraph), docs/08 §CSV

**Create:**
- `common/.../net/ConditionerProfile.java` — record `(String name, String label, int oneWayDelayMs, int jitterMs, double lossPct …)` — **use ints**: `lossPermille`, `dupPermille` (so `common` stays float-free), `boolean reorder`; constants `PERFECT, LAN, WIFI, BAD` per docs/03 §7; `ALL` array; `next()`.
- `common/.../net/Conditioner.java` — one instance per direction:
  `Conditioner(long seed)`, `volatile` profile with `setProfile`, `setTcpEmulation(boolean)`, `setRttHintNs(long)`,
  `submit(byte[] data, int len, long nowNs)` (copies; may drop/duplicate; computes release time),
  `pump(long nowNs, Sink sink)` delivering every item with release ≤ now in release order,
  `interface Sink { void deliver(byte[] data, int len); }`. PERFECT delivers on the next `pump` with no delay.
  Use `SplittableRandom`; delay/jitter in nanoseconds (`long`); FIFO when `reorder == false`;
  TCP emulation exactly as docs/03 §8.
- `netclient/.../metrics/NetSnapshot.java` — immutable record of everything the netgraph shows (docs/05 §11) plus `float[]` history copies.
- `netclient/.../metrics/NetMetrics.java` — `sample(Connection c, long nowNs)` every 250 ms: rates from counter deltas, `lossOutPct` = `(Δsent − Δacked)/Δsent` over the last 8 samples, `lossInPct` = `1 − Δreceived / Seq.diff(remoteSeqNow, remoteSeqThen)` over 8 samples, RTT/RTTVAR from `c.rtt()`, history rings of 120; `onSnapshotArrival(int serverTick, long nowNs)` → RFC 3550 jitter `J += (|D| − J)/16`; `NetSnapshot snapshot()`.
- `netclient/.../metrics/CsvLogger.java` — `start(Path)`, `row(...)`, `stop()`, header from docs/08 §CSV; buffered writer, flush every 30 rows.

**Tests:** `ConditionerTest` (100,000 packets at LAN: loss 1.0 % ± 0.2; delay within bounds; FIFO
preserved when reorder=false; BAD reorders some; dup rate; TCP emulation holds later packets
behind a dropped one), `NetMetricsTest` (fake counters → expected rates and losses).

**Acceptance:** `./gradlew :common:test :netclient:test` green. Tag `v0.3-instrumentation`.

---

## T03 · Server core: UDP, TCP lobby, session FSM, stub game

**Depends on:** T02 · **Read:** docs/02 §3.2, §4.1, §5–7; docs/03 §4–5; docs/04 §2, §5, §6; `.claude/rules/server.md`

**Create** (`server/src/main/java/party/server/`):
- `ServerConfig.java` (record, `static ServerConfig parse(String[] args)` per docs/02 §6), `ServerMain.java`
  (`main`, and `static ServerHandle startInBackground(ServerConfig)` returning the bound ports and a `stop()`;
  port 0 binds an ephemeral port and the handle reports the real one).
- `net/UdpServer.java` — non-blocking `DatagramChannel` + `Selector`; `select(long ms)`, `hasPending()`,
  `receiveAll(now)`, `pollAllOutgoing(now)`; address → seat map; unknown-address rule from docs/03 §4;
  inbound and outbound `Conditioner`; preallocated direct receive buffer (1500 B).
- `net/TcpLobbyServer.java`, `net/LobbyHandler.java`, `net/LobbyEvent.java` (sealed: `Hello`, `SetReady`, `SetAvatar`, `SetTransport`, `Closed`).
- `session/ServerOutbox.java` — interface: `lobby(playerId, type, byte[], len)`, `reliable(playerId, ch, type, byte[], len)`, `int unreliable(playerId, type, ByteBuffer, tag)`; production `NetOutbox` implements it over `UdpServer` + `LobbyHandler`.
- `session/PlayerSlot.java`, `session/Session.java` (FSM docs/02 §5, reconnection docs/04 §6, timeouts → PLAYER_STATUS), `session/ServerLoop.java` (docs/02 §4.1).
- `games/Minigame.java`, `games/GameContext.java` (docs/04 §2), `games/MinigameRegistry.java` (all five ids → `StubGame` for now), `games/StubGame.java`.

Session must catch exceptions from minigames (docs/02 §7). Session never touches sockets — only
`ServerOutbox`.

**Tests** (`server/src/test/java`): `SessionTest` with a `RecordingOutbox`:
two hellos → WELCOMEs; both ready → countdown → after 90 ticks SESSION_START + BOARD_STATE;
ticks advance through INTRO → MINIGAME (stub) → RESULTS (+ correct points) → … → FINAL → LOBBY;
a third/fourth/fifth hello (fifth → REJECT "Game full"); un-ready during countdown cancels it;
timeout marks disconnected and sends PLAYER_STATUS; reconnect with token sends the catch-up set.

**Acceptance:**
- [ ] `./gradlew :server:test` green.
- [ ] `./gradlew :server:run` logs `UDP 47000 / TCP 47001 listening` and stays up.
- Tag `v0.4-server`.

---

## T04 · `netclient`: ClientSession and headless bots

**Depends on:** T03 · **Read:** docs/02 §3.3, §4.2–4.3; docs/03 §4; docs/04 §4

**Create** (`netclient/src/main/java/party/netclient/`):
- `NetEvent.java` (sealed records per docs/02 §3.3, plus `ConnectFailed(String)`).
- `ClientSession.java`: `connect(host, tcpPort, name, avatarIdx, isBot, prevToken)` (non-blocking:
  spawns threads, 5 s timeout → `ConnectFailed`); TCP reader thread; net thread (docs/02 §4.2) with
  `Connection`, conditioners and `NetMetrics`; JOIN_REQ after WELCOME (resent by `Connection` until
  JOIN_ACK); `pollEvent()`; `sendReliable(ch, type, byte[])`, `sendInput(byte[])` (unreliable ch 3),
  `setReady`, `setAvatar`, `setPreset(ConditionerProfile)`, `setTransportTcp(boolean)` (stub until T12),
  `metrics()` (volatile `NetSnapshot`), `close()` (BYE + DISCONNECT, pump 200 ms). Before enqueuing a
  delivered SNAPSHOT, call `metrics.onSnapshotArrival(tick, now)` (tick = `getInt(1)`).
  All render-thread calls only enqueue commands to the net thread.
- `ClientModel.java` (my id, token, players, scores, phase/state, current game, playlist, round) with
  `apply(NetEvent)` used by both the libGDX client and bots.
- `ServerClock.java` (docs/games/30 §7).
- `bot/BotBrain.java`, `bot/BotActions.java` (docs/04 §4), `bot/StubBotBrain.java`,
  `bot/BotClient.java` (ClientSession + 30 Hz thread; auto-ready in lobby after 0.5–1.5 s; picks a
  random free avatar; routes game messages to the brain for the running game id; brains registered
  in a map — only the stub for now), `bot/BotMain.java` (`<host> <count> [--reconnect-test]`).

**Tests:** `ClientServerIT` — start `ServerMain.startInBackground` on port 0, connect 2 `BotClient`s,
assert the session reaches BOARD within 10 s and returns to LOBBY after a full stub session (use a
config with `--playlist=1 --rounds=1`; may take ~30 s — mark with `@Tag("slow")` but keep it in `build`).

**Acceptance:**
- [ ] `./gradlew build` green.
- [ ] Terminal 1 `./gradlew :server:run`; terminal 2 `./gradlew :netclient:runBot --args="127.0.0.1 4"` →
      server log shows 4 joins, countdown, stub rounds, final, lobby, and it repeats.
- [ ] Kill the bot process → server logs 4 timeouts after ~5 s.
- [ ] `--reconnect-test`: one bot drops its sockets for 3 s mid-session, reconnects with its token, and
      the server logs `reconnected` and keeps the seat.
- Tag `v0.5-netclient`.

---

## T05 · libGDX client shell: services, splash, connect, overlays

**Depends on:** T04 · **Read:** docs/05 §1–7, §8.1–8.2, §9–12; docs/06 §6; `.claude/rules/libgdx-client.md`

**Create** (`core/src/main/java/party/client/`):
- `services/Palette.java`, `AssetPaths.java`, `Assets.java` (AssetManager for existing files + placeholders),
  `Fonts.java` (FreeType per docs/05 §4, fallbacks), `Audio.java` + `Sfx.java`, `UiSkin.java` (docs/05 §6),
  `Settings.java` (Preferences "miniparty": name, host, avatar, volumes, lastToken, lastTokenHost).
- `fx/TextureFactory.java` (docs/05 §5), `fx/PartyBackground.java`, `fx/Particles.java`, `fx/ScreenShake.java`, `fx/Flash.java`, `fx/BadgeRenderer.java`.
- `overlay/Toast.java`, `overlay/HelpOverlay.java`, `overlay/NetGraphOverlay.java`, `overlay/DebugFlags.java`.
- `input/GlobalKeys.java` (F1, F2, F3, F4, F5, F7, F8, F11; F6 shows "TCP mode arrives in T12" toast for now).
- `screens/BaseScreen.java` (stage on the shared viewport, background, overlays, input multiplexer with
  GlobalKeys first), `screens/SplashScreen.java`, `screens/ConnectScreen.java`.
- `MiniPartyGame.java` — creates services in `create()`, owns `ClientSession`, `ClientModel`,
  `setScreenWithFade(Screen)`, drains events every `render()` and routes them (for now: WELCOME →
  temporary "Connected as player N" label on the Connect screen).

**Acceptance:**
- [ ] With an **empty** `assets/` folder the client starts, shows the splash and the connect screen,
      and logs missing assets once each. 🧑
- [ ] With the fonts installed, titles render in Lilita One, crisp at 1920 × 1080 fullscreen (F11). 🧑
- [ ] HOST starts an in-process server and connects; F3 shows RTT near 0; F5 → "150 ms / 5 %" and the
      RTT line rises to ~150 ms within 2 s. 🧑
- [ ] F2 writes a PNG under `reports/shots/`.
- [ ] JOIN to a wrong IP shows the error within 5 s and the screen stays usable.
- Tag `v0.6-client-shell`.

---

## T06 · Session flow screens (lobby → board → intro → game → results → final)

**Depends on:** T05 · **Read:** docs/05 §8.3–8.8, docs/04 §3, §5, §6

**Create:** `screens/LobbyScreen`, `BoardScreen`, `IntroScreen`, `GameScreen` (accumulator,
pause overlay), `ResultsScreen`, `FinalScreen`; `games/ClientMinigame`, `ClientMinigameRegistry`
(all five ids → `StubView` + `IntroCard`s from docs/05 §8.5), `games/GameRenderContext`,
`games/StubView`. **Modify:** `MiniPartyGame` routing: LOBBY_STATE → Lobby; SESSION_START/BOARD_STATE →
Board; MINIGAME_INTRO → Intro; MINIGAME_START → Game; MINIGAME_END → Results; SESSION_END → Final;
PLAYER_STATUS → toast; game-channel messages → the active view (check gameId).
Reconnect: if the session drops while not in the lobby, show "Reconnecting…" and retry HELLO with
the saved token every 2 s for 30 s; on success the catch-up messages restore the screen. Lobby
"Add bot" and F8 start a `BotClient` in this JVM (keep references; close them on exit).

**Acceptance:**
- [ ] You (HOST) + 3 bots (F8 ×3) → Ready → full session with stub games → Final → Lobby. 🧑
- [ ] Each screen matches docs/05 §8 (layout, animations, avatars or fallbacks, seat colours + badges). 🧑
- [ ] Second machine joins by IP (firewall rules from docs/08). 🧑
- [ ] Close the client mid-session and relaunch → it rejoins the same seat within 10 s. 🧑
- Tag `v0.7-flow`.

---

## T07 · Russian Roulette

**Depends on:** T06 · **Read:** `docs/games/10-russian-roulette.md` (all), docs/04, `.claude/skills/add-minigame`

**Create:** `common/.../game/roulette/RouletteCodec.java`; `server/.../games/RouletteGame.java`
(register it); `netclient/.../roulette/RouletteVerifier.java`; `netclient/.../bot/RouletteBotBrain.java`
(register); `core/.../games/roulette/RouletteView.java` (register); server flag `--tamper-roulette`.
**Tests:** `RouletteCodecTest`, `RouletteGameTest`, `RouletteVerifierTest` (spec §9).

**Acceptance:**
- [ ] `./gradlew build` green.
- [ ] `--playlist=1`: you + 3 bots play a full game; all four clients show the same eliminations; each
      shows VERIFIED after every bang. 🧑
- [ ] `--tamper-roulette` → every client shows TAMPER DETECTED and logs which check failed. 🧑
- [ ] At preset `wifi` the game still completes; a disconnected player's turn auto-pulls after 2 s. 🧑
- [ ] Visual checklist in the spec ticked. 🧑
- Tag `v0.8-playable` (**first playable**).

---

## T08 · Gold Rush Lite

**Depends on:** T07 · **Read:** `docs/games/20-gold-rush.md` (all)

**Create:** `common/.../game/goldrush/GoldRushRules.java`, `GoldRushCodec.java`;
`server/.../games/GoldRushGame.java`; `netclient/.../bot/GoldRushBotBrain.java`;
`core/.../games/goldrush/GoldRushView.java`; register all three. **Tests:** spec §7, including the
"no value in any broadcast before SHOWDOWN" scan.

**Acceptance:**
- [ ] `./gradlew build` green; `--playlist=2` playable with bots; totals and placements correct. 🧑
- [ ] Wireshark proof per spec §8 captured and saved to `reports/`. 🧑
- [ ] Reconnect during phase 2 restores my own results and the public board. 🧑
- Tag `v0.9-goldrush`.

---

## T09 · Neon Race I — sim, server, prediction, reconciliation

**Depends on:** T08 · **Read:** `docs/games/30-neon-race.md` §1–6, §8–10; `.claude/rules/common-determinism.md`

**Create:** `common/.../game/race/RemoteCar.java`, `RaceCodec.java` (full + delta + naive formats, and
INPUT_CMD); `server/.../games/NeonRaceGame.java` (send **full quantised** snapshots only for now:
treat mode as `quant`); `netclient/.../race/RacePredictor.java`; `netclient/.../bot/RaceBotBrain.java`;
`core/.../games/race/NeonRaceView.java`, `TrackRenderer.java`, `CarRenderer.java` — remote cars drawn
at the **latest** snapshot for now. Debug overlay (F4) with the server ghost. Register everything.
**Tests:** `RaceCodecTest`, `RacePredictorTest`, `NeonRaceGameTest`.

**Acceptance:**
- [ ] `./gradlew build` green (including `CarSimTest.matchesKnownHash`).
- [ ] `--playlist=3`, preset `wifi`: the local car responds on the key-press frame; F4 ghost trails
      behind and the Δ readout stays < 2 px while driving straight. 🧑
- [ ] 4 bots finish; all clients show the same placements. 🧑
- [ ] Full default playlist (1,2,3) runs end to end → **MVP**. Write the cut-line decision in
      `docs/STATUS.md` (date 18 Oct). Tag `v1.0-mvp`.

---

## T10 · Neon Race II — interpolation, dead reckoning, delta snapshots

**Depends on:** T09 · **Read:** `docs/games/30-neon-race.md` §4, §7, §8, §11; docs/03 §6

**Create/modify:** `netclient/.../race/SnapshotBuffer.java` (+ test); `NeonRaceView` uses
`ServerClock` + `SnapshotBuffer` for remote cars, `[`/`]` delay keys, dashed outline when
extrapolating (F4), buffer bars; `NeonRaceGame` delta encoding per `--snapshot-mode`, history ring,
`onSnapshotAcked`; netgraph shows `buf`, `delay`, `extrap`, `undec`, snapshot mode; trails, dust,
finish confetti.

**Acceptance:**
- [ ] `SnapshotBufferTest`, `RaceCodecTest` delta cases green.
- [ ] At `wifi` remote cars move smoothly; at `bad` they stay smooth with occasional dashed outlines. 🧑
- [ ] Delta mode: netgraph `BW in` lower than quant mode (note both numbers in STATUS log). 🧑
- [ ] Unplug/disable the network for 2 s mid-race → remote cars freeze (FROZEN) then snap back
      smoothly via a full snapshot; `undec` stays 0. 🧑
- Tag `v1.1-interp`.

---

## T11 · Polish and audio pass

**Depends on:** T10 · **Read:** docs/05 (all), each game's "Visual checklist", docs/06 §4

Walk every screen and game against docs/05 and the checklists; implement what is missing: button
feel, transitions, toasts, all `Sfx` hooks, music crossfades, particles, the podium, the
comic BANG burst, Gold Rush flip sequence, race countdown. Performance: run a race with
`-Xlog:gc:file=logs/gc.log` (add to `lwjgl3` run `jvmArgs`) and confirm no pause > 20 ms; no per-frame
allocation in HUD text (StringBuilder reuse, 4 Hz refresh).

**Acceptance:** every visual checklist item ticked 🧑; 60 fps with 4 cars and particles; gc log clean. Tag `v1.2-polish`.

---

## T12 · Diagnostics complete: TCP toggle, CSV, plotting, Wireshark

**Depends on:** T11 · **Read:** docs/03 §8, §11; docs/08 §CSV, §Experiments

**Create/modify:** `SET_TRANSPORT` + `TUNNEL` handling on both sides (`ClientSession.setTransportTcp`,
`UdpServer`/`NetOutbox` route a seat's packets through its `LobbyHandler`); conditioner TCP emulation
wired; F6 toggle + netgraph label; CSV columns complete (docs/08); copy `docs/reference/tools/plot.py`
to `tools/plot.py` and `docs/reference/tools/miniparty.lua` to `tools/miniparty.lua`.
Optional stretch: fragmentation (docs/03 §9) with a 4 KB round-trip test.

**Acceptance:**
- [ ] F6 during a race at 3–5 % loss: TCP mode visibly stutters/rubber-bands; UDP stays smooth. 🧑
- [ ] F7 produces a CSV; `python tools/plot.py logs/<file>.csv` writes PNGs into `reports/figures/`. 🧑
- [ ] Wireshark with the dissector shows message names. 🧑
- Tag `v1.3-diagnostics`.

---

## T13 · Games 4 and 5: skeletons in the pipeline

**Depends on:** T12 (or T10 if time is short) · **Read:** `docs/games/40-*.md`, `docs/games/50-*.md`, docs/04 §5

**Create** compiling skeletons with the real class names and Javadoc pointing to the spec:
`common/.../game/hill/{ArenaSim,HillCodec}`, `common/.../game/hunt/{HuntMap,Visibility,HuntCodec}`
(Visibility may be fully implemented + tested: it is small and integer-only),
`server/.../games/{HillGame,HuntGame}` (each `isComplete()` after 150 ticks with random placements
until built), `netclient/.../bot/{HillBotBrain,HuntBotBrain}` (no-op), `core/.../games/{hill/HillView,hunt/HuntView}`
(render the stub art plus the game's arena outline so the intro looks right). Registries point to them.

**Acceptance:** `--playlist=1,2,3,4,5` runs a full five-round session with bots and no errors. Tag `v1.4-pipeline`.

---

## T14 · Packaging, scripts, README, clean-clone test

**Depends on:** T13 · **Read:** docs/08 §Demo

**Create/modify:** `README.md` (build, run, keys, ports, firewall commands, credits pointer);
`scripts/run-server.bat` / `.sh` (`java -jar server-all.jar %*`), `scripts/run-client.bat` / `.sh`
(passes `--host=`); confirm `./gradlew :server:serverJar` and the liftoff desktop jar task
(`./gradlew :lwjgl3:jar` → `lwjgl3/build/libs/*.jar`). If liftoff added a native packaging task
(e.g. `packageWinX64`), use it; otherwise document a `jpackage` command bundling a runtime.

**Acceptance:**
- [ ] Fresh clone on another machine → `./gradlew build` → server jar and client jar run. 🧑
- [ ] The bundle runs on a lab PC without a JDK installed (if you need that). 🧑
- [ ] **Code freeze Wed 28 Oct.** Tag `v2.0-submission`.
