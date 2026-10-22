# 02 · Architecture

## 1. The shape in one picture

```
  ┌──────────────────────── CLIENT JVM ────────────────────────┐        ┌──────────── SERVER JVM (headless) ────────────┐
  │ lwjgl3  Lwjgl3Launcher                                     │        │ server  ServerMain                             │
  │ core    EvogenGame (libGDX Game)                        │        │   ServerLoop thread (30 Hz)                    │
  │   render thread: screens, input, 30 Hz prediction tick,    │  UDP   │     UdpServer ── Connection per player ──┐     │
  │   interpolation, drawing, overlays                         │ 47000  │     Session FSM  ── Minigame (Roulette…) │     │
  │        ▲ pollEvents()        │ send*() (queued)            │◄──────►│     per-viewer snapshot writer           │     │
  │ netclient ClientSession                                    │        │   TcpLobbyServer threads ─► lobby queue ─┘     │
  │   net thread: DatagramChannel + Connection + Conditioner   │  TCP   │                                                │
  │   tcp thread: lobby frames                                 │ 47001  │ common (shared, pure Java, float-free)          │
  │ common  protocol, codecs, fixed math, CarSim               │◄──────►│                                                │
  └────────────────────────────────────────────────────────────┘        └────────────────────────────────────────────────┘
       Bots: netclient BotClient = ClientSession + BotBrain, no libGDX. Run in the client JVM (F8) or standalone (BotMain).
```

Intent goes up (inputs, actions); views come down (snapshots, events). No client-to-client traffic.
Every hidden fact stays on the server until the rules reveal it.

## 2. Gradle modules

| Module | Plugin | Depends on | Contains | Must never contain |
|---|---|---|---|---|
| `common` | java-library | — | wire format, `Connection`, conditioner, codecs, fixed math, deterministic sims, ids | libGDX, float/double in `src/main` |
| `server` | application | `common` | `ServerMain`, loop, UDP/TCP servers, session FSM, minigames | libGDX, any UI |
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
| | `MinigameId` | enum with explicit `code` byte: ROULETTE(1), GOLD_RUSH(2), NEON_RACE(3), KING_OF_THE_HILL(4), SHADOW_HUNT(5); `fromCode(int)`; `displayName` |
| | `PlayerInfo` | record (id, name, avatarIdx, colorIdx, isBot) + `write/read(ByteBuffer)` |
| | `Scoring` | `pointsFor(placement)` → 5/3/1/0; `placementsFromScores(Map<Integer,Integer>)` with ties |
| | `SessionCodec` | encode/decode SESSION_START, BOARD_STATE, MINIGAME_INTRO/START/END, SESSION_END, PLAYER_STATUS |
| | `LobbyCodec` | encode/decode HELLO, WELCOME, LOBBY_STATE, SET_READY, SET_AVATAR, REJECT |
| `evogen.common.game.race` | `Buttons` (R), `Track` (R), `Tracks` (R), `CarState` (R), `CarSim` (R) | Neon Race deterministic sim |
| | `RaceCodec` | snapshot write/read (own car full precision, remote quantised + delta), INPUT_CMD |
| | `RemoteCar` | quantised remote car fields (int) used by codec and interpolation |
| `evogen.common.game.roulette` | `RouletteRng` (R) | commit–reveal derivations |
| | `RouletteCodec` | TURN_PROMPT/ACTION/EVENT/STATE_SYNC payloads |
| `evogen.common.game.goldrush` | `GoldRushRules`, `GoldRushCodec` | tile multiset, sharing rule, payloads |
| `evogen.common.game.hill` / `.hunt` | `HillCodec`, `HuntCodec` | skeletons (T13) |

### 3.2 `server`

| Package | Class | Responsibility |
|---|---|---|
| `evogen.server` | `ServerMain` | parse CLI → `ServerConfig`, start `TcpLobbyServer` + `ServerLoop`; `startInBackground()` for Host |
| | `ServerConfig` | record of all CLI options (see §6) |
| `evogen.server.net` | `UdpServer` | one non-blocking `DatagramChannel` + `Selector`; map `InetSocketAddress → PlayerSlot`; routes datagrams; conditioner hook |
| | `TcpLobbyServer` | accept thread; one `LobbyHandler` thread per socket; pushes `LobbyEvent`s into a `ConcurrentLinkedQueue` |
| | `LobbyHandler` | reads frames, `synchronized send(type, payload)` |
| | `LobbyEvent` | sealed interface: `Hello`, `SetReady`, `SetAvatar`, `Closed` |
| `evogen.server.session` | `ServerLoop` | the 30 Hz loop (§4.1) |
| | `Session` | the FSM (§5): lobby, countdown, board, intro, minigame, results, final |
| | `PlayerSlot` | id, name, avatar, token, `Connection` (nullable), `LobbyHandler`, ready, connected, score, isBot |
| `evogen.server.games` | `Minigame`, `GameContext` | interfaces (docs/04) |
| | `MinigameRegistry` | `MinigameId → Supplier<Minigame>` |
| | `RouletteGame`, `GoldRushGame`, `NeonRaceGame`, `StubGame` | games |
| | `HillGame`, `HuntGame` | skeletons, registered to `StubGame` until built |

### 3.3 `netclient`

| Package | Class | Responsibility |
|---|---|---|
| `evogen.netclient` | `ClientSession` | TCP connect/HELLO, UDP JOIN, owns net thread + TCP reader; `pollEvents()`, `sendReliable`, `sendInput`, `setReady`, `setAvatar`, `setConditioner`, `setTransportTcp`, `close()` |
| | `NetEvent` | sealed interface: `Welcome`, `LobbyState`, `Rejected`, `Joined`, `Message(channel, type, byte[] body)`, `Disconnected(reason)` |
| | `ServerClock` | estimates current server tick from snapshot ticks + `nanoTime` |
| | `ClientModel` | plain data the screens read: my id, players, scores, current state, current game id |
| `evogen.netclient.metrics` | `NetMetrics` | samples `Connection` counters every 250 ms → immutable `NetSnapshot` (rates, loss, rtt, history rings) |
| | `CsvLogger` | one row per client tick while capturing |
| `evogen.netclient.race` | `RacePredictor` | prediction + reconciliation for the local car |
| | `SnapshotBuffer` | decoded remote-car snapshots by tick; interpolation / dead reckoning |
| `evogen.netclient.bot` | `BotClient`, `BotMain`, `BotBrain`, `RouletteBotBrain`, `GoldRushBotBrain`, `RaceBotBrain`, `StubBotBrain` | headless players |

### 3.4 `core` (libGDX)

| Package | Class | Responsibility |
|---|---|---|
| `evogen.client` | `EvogenGame` | `Game` subclass: creates services, owns `ClientSession`, switches screens with fade |
| `evogen.client.services` | `Assets`, `Fonts`, `Audio`, `UiSkin`, `Palette`, `Settings` | asset access with fallbacks; generated skin; colours; prefs |
| `evogen.client.screens` | `BaseScreen`, `SplashScreen`, `ConnectScreen`, `LobbyScreen`, `BoardScreen`, `IntroScreen`, `GameScreen`, `ResultsScreen`, `FinalScreen` | the flow in docs/05 |
| `evogen.client.games` | `ClientMinigame`, `ClientMinigameRegistry`, `GameRenderContext`, `StubView` | client side of the framework |
| `evogen.client.games.roulette` | `RouletteView` | |
| `evogen.client.games.goldrush` | `GoldRushView` | |
| `evogen.client.games.race` | `NeonRaceView`, `TrackRenderer`, `CarRenderer` | |
| `evogen.client.fx` | `Particles`, `ScreenShake`, `MenuBackground`, `TextureFactory`, `Tweens` | juice; procedural textures |
| `evogen.client.overlay` | `NetGraphOverlay`, `HelpOverlay`, `DebugFlags`, `Toast` | F-key overlays |
| `evogen.client.input` | `GlobalKeys` | F1–F8, F11, Esc handling (an `InputProcessor` added first in a multiplexer) |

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
        session.tick(tick++, now);    // FSM + minigame.tick + snapshots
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
  1. `for (NetEvent e; (e = session.pollEvent()) != null; ) route(e);` (update `ClientModel`, switch screens, forward game messages to the active `ClientMinigame`)
  2. `acc += min(delta, 0.25f); while (acc >= TICK) { activeGame.fixedTick(); acc -= TICK; }` — samples input, predicts, sends `INPUT_CMD`
  3. draw layers 0–7 (docs/05 §3) with `alpha = acc / TICK`.

### 4.3 Bots

`BotClient` = one `ClientSession` + a bot thread running at 30 Hz: drain events, update a
`ClientModel`, call `brain.onMessage/onTick`, which may send actions/inputs. Bots use exactly the same
codecs and the same `RacePredictor` as the real client, so they exercise the real protocol.

## 5. Session state machine (server)

```
            all ready & >=2 players            countdown 90 ticks done
  LOBBY ───────────────────────────► COUNTDOWN ─────────────────────────► BOARD (150 ticks)
    ▲   ◄─────── anyone un-readies ───────┘                                   │
    │                                                                          ▼
  FINAL (240 ticks) ◄── last round ── RESULTS (150 ticks) ◄── game complete ── MINIGAME ◄── INTRO (180 ticks)
                                         │                                                    ▲
                                         └──────────── more rounds ─────────► BOARD ──────────┘
```

| State | On enter (server sends) | Leaves when |
|---|---|---|
| LOBBY | TCP `LOBBY_STATE` (ready flags reset, scores reset) | all ready and ≥ 2 players |
| COUNTDOWN | TCP `LOBBY_STATE` with countdownTicks | 90 ticks, or someone un-readies/leaves (→ LOBBY) |
| BOARD | `SESSION_START` (first time only), then `BOARD_STATE` | 150 ticks |
| INTRO | `MINIGAME_INTRO` | 180 ticks |
| MINIGAME | `MINIGAME_START`; `game.onStart(...)` | `game.isComplete()` or its max duration |
| RESULTS | `MINIGAME_END` (placements, points; scores updated) | 150 ticks |
| FINAL | `SESSION_END` | 240 ticks → LOBBY |

If the number of *connected humans* drops to 0, the session returns to LOBBY immediately.

## 6. Configuration

Server CLI (`ServerConfig`), `--key=value`:

| Option | Default | Meaning |
|---|---|---|
| `--udp-port` / `--tcp-port` | 47000 / 47001 | ports |
| `--playlist` | `1,2,3` | minigame codes in order |
| `--rounds` | playlist length | rounds per session (playlist repeats) |
| `--laps` | 3 | Neon Race laps (overrides `Tracks.NEON_LOOP.laps` by building a copy) |
| `--bots` | 0 | in-process bots to start at boot (testing) |
| `--conditioner` | `perfect` | server-side preset (client has its own, F5) |
| `--snapshot-mode` | `delta` | `naive`, `quant`, `delta` (experiment 3) |
| `--seed` | time-based | `SplittableRandom` seed for non-secure randomness |
| `--tamper-roulette` | off | server reveals a wrong seed (to prove detection) |
| `--log-dir` | `logs` | log/CSV output folder |

Client: settings screen fields (name, last host, avatar, volume) saved in libGDX `Preferences`
(`"miniparty"`). Launcher args `--host=IP --name=N --autoconnect --preset=lan` for scripted demos.

## 7. Error handling policy

- Malformed packet or message → count it (`badPackets`, `invalidMessages`), log at most once per
  second per peer, ignore. Never throw out of a receive path.
- Unknown `MsgType` → ignore + count.
- A minigame throwing during `tick` → log the stack trace, end the game with current placements, keep
  the session running. (Wrap calls in `try/catch` in `Session`.)
- Client cannot connect within 5 s → error toast on Connect screen with the diagnosis order from
  docs/08 §Network.
