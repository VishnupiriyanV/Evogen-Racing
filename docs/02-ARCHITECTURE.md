# 02 · Architecture — Evogen Racing

## 1. The shape in one picture

```
  ┌──────────────────────── CLIENT JVM ────────────────────────┐        ┌──────────── SERVER JVM (headless) ────────────┐
  │ lwjgl3  Lwjgl3Launcher                                     │        │ server  ServerMain                             │
  │ core    EvogenGame (libGDX Game)                        │        │   ServerLoop thread (30 Hz)                    │
  │   render thread: screens, input, 30 Hz prediction tick,    │  UDP   │     UdpServer ── Connection per player ──┐     │
  │   interpolation, drawing, overlays                         │ 47000  │     Session FSM  ── RaceGame (quali/race)│     │
  │        ▲ pollEvents()        │ send*() (queued)            │◄──────►│     per-viewer snapshot writer           │     │
  │ netclient ClientSession                                    │        │   TcpLobbyServer threads ─► lobby queue ─┘     │
  │   net thread: DatagramChannel + Connection + Conditioner   │  TCP   │                                                │
  │   tcp thread: lobby frames                                 │ 47001  │ common (shared, pure Java, float-free)          │
  │ common  protocol, codecs, fixed math, CarSim               │◄──────►│                                                │
  └────────────────────────────────────────────────────────────┘        └────────────────────────────────────────────────┘
       Bots: netclient BotClient = ClientSession + RaceBotBrain, no libGDX. Run in the client JVM (F8) or standalone (BotMain).
```

Intent goes up (inputs); views come down (snapshots, events). No client-to-client traffic.
The server decides everything: lap times, the grid, positions, points.

## 2. Gradle modules

| Module | Plugin | Depends on | Contains | Must never contain |
|---|---|---|---|---|
| `common` | java-library | — | wire format, `Connection`, conditioner, codecs, fixed math, deterministic sims, ids | libGDX, float/double in `src/main` |
| `server` | application | `common` | `ServerMain`, loop, UDP/TCP servers, race-weekend FSM, `RaceGame` | libGDX, any UI |
| `netclient` | java-library | `common` | `ClientSession`, prediction, interpolation, metrics, CSV, bots | libGDX |
| `core` | (liftoff) java-library | `netclient`, `server`, libGDX, gdx-freetype | screens, views, rendering, fx, audio, overlays | sockets (use `ClientSession`) |
| `lwjgl3` | (liftoff) application | `core` | desktop launcher | game logic |

`core` depends on `server` only so the **Host** button can start an in-process server.

### 2.1 Build files for the three pure-Java modules (Groovy, liftoff style)

Add to `settings.gradle` (liftoff created it with `include 'lwjgl3', 'core'`):
```groovy
include 'common', 'server', 'netclient'
```

`common/build.gradle`:
```groovy
apply plugin: 'java-library'

tasks.withType(JavaCompile).configureEach { options.release = 25; options.encoding = 'UTF-8' }

dependencies {
    testImplementation platform('org.junit:junit-bom:5.11.3')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}
test { useJUnitPlatform(); testLogging { events 'failed'; exceptionFormat 'full' } }
```

`server/build.gradle`:
```groovy
apply plugin: 'application'

tasks.withType(JavaCompile).configureEach { options.release = 25; options.encoding = 'UTF-8' }

dependencies {
    implementation project(':common')
    testImplementation platform('org.junit:junit-bom:5.11.3')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}
application { mainClass = 'evogen.server.ServerMain' }
run { workingDir = rootProject.projectDir; standardInput = System.in }
test { useJUnitPlatform(); testLogging { events 'failed'; exceptionFormat 'full' } }

// fat jar: java -jar server/build/libs/server-all.jar
tasks.register('serverJar', Jar) {
    archiveBaseName = 'server-all'
    manifest { attributes 'Main-Class': 'evogen.server.ServerMain' }
    from sourceSets.main.output
    dependsOn configurations.runtimeClasspath
    from { configurations.runtimeClasspath.findAll { it.name.endsWith('jar') }.collect { zipTree(it) } }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
```

`netclient/build.gradle`:
```groovy
apply plugin: 'java-library'

tasks.withType(JavaCompile).configureEach { options.release = 25; options.encoding = 'UTF-8' }

dependencies {
    api project(':common')
    testImplementation platform('org.junit:junit-bom:5.11.3')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}
test { useJUnitPlatform(); testLogging { events 'failed'; exceptionFormat 'full' } }

tasks.register('runBot', JavaExec) {
    group = 'application'
    classpath = sourceSets.main.runtimeClasspath
    mainClass = 'evogen.netclient.bot.BotMain'
    workingDir = rootProject.projectDir
}
```

In `core/build.gradle` (generated) add inside `dependencies { }`:
```groovy
    api project(':netclient')
    api project(':server')
```
and make sure its Java level is 25 (liftoff's "Java version" field; otherwise add the same
`tasks.withType(JavaCompile)` line).

## 3. Packages and classes

Paths: `<module>/src/main/java/<package path>/<Class>.java`. Tests mirror under `src/test/java`.
**(R)** = copy from `docs/reference/` verbatim.

### 3.1 `common`

| Package | Class | Responsibility |
|---|---|---|
| `evogen.common.net` | `Header` (R) | 12-byte header read/write |
| | `Seq` (R) | wrap-safe 16-bit compare/diff |
| | `AckTracker` (R) | received-seq window → ack/ackBits |
| | `RttEstimator` (R) | RFC 6298 SRTT/RTTVAR/RTO, integer µs |
| | `Connection` (R) | reliability engine for one peer (channels, resend, ordering, heartbeat) |
| | `MsgType` | `public static final int` message codes from docs/03 + `name(int)` for logs |
| | `Ports` | `UDP = 47000`, `TCP = 47001` |
| | `ByteIO` | `putString/getString` (u8 length + UTF-8), `putU8/getU8`, `putU16/getU16`, `putI16`, `getU32` |
| | `TcpFrames` | length-prefixed lobby framing over `DataInputStream/DataOutputStream` |
| | `ConditionerProfile` | record: name, oneWayDelayMs, jitterMs, lossPct, dupPct, reorder; presets PERFECT/LAN/WIFI/BAD |
| | `Conditioner` | delays/drops/duplicates/reorders datagrams in each direction; `pump(now, …)` releases due ones |
| `evogen.common.math` | `Fixed` (R), `FixedTrig` (R) | Q16.16 helpers, integer trig |
| `evogen.common.util` | `Log` | levels, `[hh:mm:ss.SSS][thread][LVL] msg`, optional file |
| `evogen.common.game` | `GameConstants` | `TICK_HZ = 30`, `TICK_NS = 33_333_333L`, `MAX_PLAYERS = 4`, `MIN_PLAYERS = 2` |
| | `PlayerInfo` | record (id, name, avatarIdx, colorIdx, isBot) + `write/read(ByteBuffer)` |
| | `Scoring` | `pointsFor(placement)` → 25/18/15/12/10/8/6/4/2/1; `placementsFromScores(Map<Integer,Integer>)` with ties |
| | `SessionCodec` | encode/decode JOIN_REQ/ACK, DISCONNECT, SESSION_START, STANDINGS, PART_START, PART_END, SESSION_END, PLAYER_STATUS |
| | `LobbyCodec` | encode/decode HELLO, WELCOME, LOBBY_STATE, SET_READY, SET_AVATAR, REJECT |
| | `WeekendPart` | enum with explicit wire `code`: QUALIFYING(1), RACE(2); first byte of every game message |
| `evogen.common.game.race` | `Buttons` (R), `Track` (R), `Tracks` (R), `CarState` (R), `CarSim` (R) | deterministic car sim; four circuits |
| | `CarCollisions` | integer-only car-to-car contact (every part) |
| | `Paddock` | the qualifying paddock beside the start straight: strip and garage slots (`Track.withPaddock()`) |
| | `RaceCodec` | snapshot write/read (own car full precision, remote quantised + delta), INPUT_CMD, EV_TRACK, EV_LAP |
| | `RemoteCar`, `RaceSnapshot` | quantised remote car fields; decoded snapshot |

### 3.2 `server`

| Package | Class | Responsibility |
|---|---|---|
| `evogen.server` | `ServerMain` | parse CLI → `ServerConfig`, start `TcpLobbyServer` + `ServerLoop`; `startInBackground()` for Host |
| | `ServerConfig` | record of all CLI options (see §6), including the calendar |
| `evogen.server.net` | `UdpServer` | one non-blocking `DatagramChannel` + `Selector`; map `InetSocketAddress → PlayerSlot`; routes datagrams; conditioner hook |
| | `TcpLobbyServer` | accept thread; one `LobbyHandler` thread per socket; pushes `LobbyEvent`s into a `ConcurrentLinkedQueue` |
| | `LobbyHandler` | reads frames, `synchronized send(type, payload)` |
| | `LobbyEvent` | sealed interface: `Hello`, `SetReady`, `SetAvatar`, `SetTransport`, `Tunnel`, `Closed` |
| `evogen.server.session` | `ServerLoop` | the 30 Hz loop (§4.1) |
| | `Session` | the championship FSM (§5) |
| | `PlayerSlot` | id, name, avatar, token, connection state, ready, championship points, isBot |
| `evogen.server.games` | `RaceGame` | one qualifying session or one race on one track: input buffers, sim, lap timing, per-viewer delta snapshots, placements |
| | `GameContext` | what `RaceGame` may use from the session: tick, send/broadcast, connection state, RTT, config, log |

### 3.3 `netclient`

| Package | Class | Responsibility |
|---|---|---|
| `evogen.netclient` | `ClientSession` | TCP connect/HELLO, UDP JOIN, owns net thread + TCP reader; `pollEvent()`, `sendInput`, `setReady`, `setAvatar`, `setPreset`, `setTransportTcp`, `close()` |
| | `NetEvent` | sealed interface: `Welcome`, `LobbyState`, `Rejected`, `Joined`, `Message(channel, type, byte[] body)`, `Disconnected(reason)`, `ConnectFailed` |
| | `ServerClock` | estimates current server tick from snapshot ticks + `nanoTime` |
| | `ClientModel` | plain data the screens read: my id, players, points, calendar, round, current part/track/grid, last classification |
| | `JoinLink` | invite codes and `evogen://` links (LAN + Tailscale address) |
| `evogen.netclient.metrics` | `NetMetrics`, `NetSnapshot`, `CsvLogger` | 250 ms samples of `Connection` counters; CSV rows per client tick |
| `evogen.netclient.race` | `RacePredictor` | prediction + reconciliation for the local car |
| | `SnapshotBuffer` | decoded remote-car snapshots by tick; interpolation / dead reckoning |
| `evogen.netclient.bot` | `BotClient`, `BotMain`, `RaceBotBrain`, `RaceDriver`, `BotActions` | headless drivers using the same codecs and predictor |

### 3.4 `core` (libGDX)

| Package | Class | Responsibility |
|---|---|---|
| `evogen.client` | `EvogenGame` | `Game` subclass: creates services, owns `ClientSession`, routes messages to screens, fades |
| `evogen.client.services` | `Assets`, `Fonts`, `Audio`, `Sfx`, `UiSkin`, `Palette`, `Settings`, `AssetPaths` | asset access with fallbacks; looping engine/tyre sounds; generated skin; prefs |
| `evogen.client.screens` | `SplashScreen`, `MenuScreen`, `ConnectScreen`, `LobbyScreen`, `StandingsScreen`, `GameScreen`, `ClassificationScreen`, `FinalScreen` | the flow in docs/05 |
| `evogen.client.games` | `GameRenderContext` | everything a view needs to draw (batch, 3D scene, fonts, audio, particles, model, session) |
| `evogen.client.games.race` | `RaceView`, `RaceScene3D`, `BroadcastHud`, `RaceTiming`, `TrackRenderer`, `CircuitGeometry`, `TrackDressing`, `RaceTextures`, `CarRenderer` | the on-track view for qualifying and the race |
| `evogen.client.three` | `Scene3D`, `Models`, `Avatars3D` | 3D camera, lights, shadows; procedural + OBJ models; team cars and podium drivers |
| `evogen.client.fx` | `Particles`, `ScreenShake`, `Flash`, `Banner`, `MenuBackground`, `TextureFactory`, `AvatarRenderer`, `BadgeRenderer` | juice; procedural textures |
| `evogen.client.overlay` | `NetGraphOverlay`, `HelpOverlay`, `HowToPlay`, `DebugFlags`, `Toast` | F-key overlays |
| `evogen.client.input` | `GlobalKeys` | F1–F8, F11, Esc handling |

## 4. Threads and loops

### 4.1 Server loop (`ServerLoop.run`, one thread)

```java
long next = System.nanoTime();
int tick = 0;
while (running) {
    long now = System.nanoTime();
    long wait = next - now;
    if (wait > 2_000_000L) udp.select(Math.max(1, (wait - 2_000_000L) / 1_000_000L)); // wakes early on a packet
    else while (System.nanoTime() < next && !udp.hasPending()) Thread.onSpinWait();
    now = System.nanoTime();
    udp.receiveAll(now);              // -> Connection.onPacket -> Session.onMessage (same thread)
    session.drainLobbyEvents(now);    // TCP threads only enqueue
    if (now >= next) {
        session.tick(tick++, now);    // FSM + RaceGame.tick + snapshots
        next += GameConstants.TICK_NS;
        if (now - next > 5 * GameConstants.TICK_NS) next = now + GameConstants.TICK_NS; // never chase a huge backlog
    }
    udp.pollAllOutgoing(now);         // Connection.pollOutgoing for every slot; conditioner pump
    session.checkTimeouts(now);
}
```

### 4.2 Client (render thread + net thread + TCP reader)

- **Net thread** (`ClientSession.netLoop`): every iteration `selector.select(2)`; receive all datagrams →
  conditioner inbound → `Connection.onPacket`; delivered messages are copied into
  `NetEvent.Message` and pushed to `inbox` (`ConcurrentLinkedQueue`). Then drain `outbox`
  (commands queued by the render thread), call `connection.pollOutgoing(now)`, pump conditioner
  outbound, sample `NetMetrics` every 250 ms and publish it through a `volatile` field.
- **TCP reader thread**: blocking `DataInputStream` frame reads → `NetEvent.Welcome/LobbyState/Rejected`.
- **Render thread** (`EvogenGame.render()` → current screen):
  1. `for (NetEvent e; (e = session.pollEvent()) != null; ) route(e);` (update `ClientModel`, switch screens, forward game messages to the `RaceView` on `GameScreen`)
  2. `acc += min(delta, 0.25f); while (acc >= TICK) { raceView.fixedTick(); acc -= TICK; }` — samples input, predicts, sends `INPUT_CMD`
  3. draw layers 0–7 (docs/05 §3) with `alpha = acc / TICK`.

### 4.3 Bots

`BotClient` = one `ClientSession` + a bot thread running at 30 Hz: drain events, update a
`ClientModel`, and while on track feed a `RaceBotBrain` (one per qualifying session or race), which
sends inputs. Bots use exactly the same codecs and the same `RacePredictor` as the real client, so
they exercise the real protocol.

## 5. Session state machine (server)

The full rules are in `docs/04-RACE-WEEKEND.md`. In short:

```
            all ready & >=2 players            countdown 90 ticks done
  LOBBY ───────────────────────────► COUNTDOWN ─────────────────────────► STANDINGS (180 ticks)
    ▲   ◄─────── anyone un-readies ───────┘                                   │
    │                                                                          ▼
    │                        ┌──────────── ON_TRACK (qualifying) ◄─────────────┘
    │                        ▼
    │                CLASSIFICATION (grid, 180) ──► ON_TRACK (race) ──► CLASSIFICATION (points, 180)
    │                                                                          │
  FINAL (300 ticks) ◄────────── last round ────────────────────────────────────┤
                                                 more rounds ──► STANDINGS ────┘
```

| State | On enter (server sends) | Leaves when |
|---|---|---|
| LOBBY | TCP `LOBBY_STATE` (ready flags reset, points reset) | all ready and ≥ 2 players |
| COUNTDOWN | TCP `LOBBY_STATE` with countdownTicks | 90 ticks, or someone un-readies/leaves (→ LOBBY) |
| STANDINGS | `SESSION_START` (first time only), then `STANDINGS` | 180 ticks |
| ON_TRACK | `PART_START` (part, track, laps, countdown, duration, grid); `RaceGame.onStart` | `isComplete()` or its max duration |
| CLASSIFICATION | `PART_END` (placements, points, totals, best laps) | 180 ticks; after qualifying the race starts, after a race the next round or FINAL |
| FINAL | `SESSION_END` | 300 ticks → LOBBY |

If the number of *connected humans* drops to 0, the session returns to LOBBY immediately.

## 6. Configuration

Server CLI (`ServerConfig`), `--key=value`:

| Option | Default | Meaning |
|---|---|---|
| `--udp-port` / `--tcp-port` | 47000 / 47001 | ports (0 = any free port, used by tests) |
| `--calendar` | `monza,spa,silverstone` | tracks in order: names (`neon`, `monza`, `spa`, `silverstone`, `spielberg`, `hungaroring`, `barcelona`, `melbourne`, `austin`) or ids 0–8, comma separated; `all`; `random` |
| `--track` | — | alias of `--calendar` (one track) |
| `--laps` | 3 | race laps (1–99) |
| `--quali-seconds` | 60 | qualifying length; `0` skips qualifying (grid = seat order) |
| `--tracks-dir` | `tracks` | folder of custom `*.trk` circuits (E-GAME-6); they join the calendar by name |
| `--weather` | `dry` | `wet`, or `random` (35 % wet per track, from the seed): rain cuts grip and traction |
| `--damage` | off | `on`: hard hits on barriers and cars cost top speed and acceleration for the rest of the race (E-GAME-12) |
| `--mode` | race | `elimination`: last car out at the end of every lap from lap 2 (E-GAME-8, docs/04 §4b) |
| `--sprint` | off | `on`: reverse-grid sprint after qualifying (E-GAME-10, docs/04 §4a) |
| `--bots` | 0 | parsed but ignored by the headless server; use `:netclient:runBot` |
| `--conditioner` | `perfect` | server-side preset (client has its own, F5) |
| `--snapshot-mode` | `delta` | `naive`, `quant`, `delta` (experiment 3) |
| `--seed` | time-based | `SplittableRandom` seed for non-secure randomness |
| `--log-dir` | `logs` | log/CSV output folder |

Client: name, last host, avatar, volumes and the host's calendar are saved in libGDX `Preferences`
(`"evogen-racing"`). Launcher args `--host=IP --join=CODE --watch=CODE --name=N --autoconnect --autohost
--autoready --preset=lan --debug --title=T` for scripted demos.

## 7. Error handling policy

- Malformed packet or message → count it (`badPackets`, `invalidMessages`), log at most once per
  second per peer, ignore. Never throw out of a receive path.
- Unknown `MsgType` → ignore + count.
- `RaceGame` throwing during `tick` → log the stack trace, end that session with current placements
  (or grid order), keep the championship running. (Calls are wrapped in `try/catch` in `Session`.)
- Client cannot connect within 5 s → error toast on Connect screen with the diagnosis order from
  docs/08 §Network.
