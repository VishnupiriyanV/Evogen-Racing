# STATUS — progress tracker (the agent updates this after every task)

## Tasks
- [x] T00 Repository and project skeleton
- [x] T01 common: protocol foundation and codecs
- [x] T02 Conditioner, metrics, CSV
- [x] T03 Server core: UDP, TCP lobby, session FSM, stub game
- [x] T04 netclient: ClientSession and headless bots
- [x] T05 libGDX client shell: services, splash, connect, overlays
- [x] T06 Session flow screens
- [x] T07 Russian Roulette  — FIRST PLAYABLE (target Wed 14 Oct)
- [x] T08 Gold Rush Lite
- [x] T09 Neon Race I — MVP + cut-line review (target Sun 18 Oct)
- [x] T10 Neon Race II — interpolation + delta
- [x] T11 Polish and audio pass
- [x] T12 Diagnostics complete (TCP toggle, CSV, plots, Wireshark)
- [x] T13 Games 4 and 5 skeletons in the pipeline
- [x] T14 Packaging, scripts, README — CODE FREEZE Wed 28 Oct

## Decisions
<!-- YYYY-MM-DD — decision — reason. Example: 2026-10-07 — use docs/reference transport, no legacy code. -->
- 2026-10-14 — use docs/reference as-is, no legacy code — nothing from earlier weeks to keep.
- 2026-10-14 — gdx-liftoff not run; core/, lwjgl3/, root build.gradle, gradle.properties and FirstScreen written by hand to match liftoff output (Game template, FreeType, gdx 1.14.2) — user's choice.
- 2026-10-14 — Gradle wrapper 9.7.1; JDK pinned to Temurin 25 via repo-local mise.toml — Gradle 9.7.1 cannot run on the machine's default JDK 27.
- 2026-10-14 — left the docs/02 §2.1 build files verbatim even though `exceptionFormat 'full'` triggers a Gradle 10 deprecation warning — card says copy exactly.
- 2026-10-14 — no StartupHelper (macOS restart) in the launcher — not needed on Linux/Windows lab machines.
- 2026-10-14 — PlayerInfo record has both `bot` and `connected` booleans — the flags byte carries both bits (docs/03 §5.1).
- 2026-10-14 — codec message records are nested in LobbyCodec/SessionCodec; one-field messages (SET_READY, SET_AVATAR, REJECT, SET_TRANSPORT, DISCONNECT) decode to a primitive — simplest API.
- 2026-10-14 — added ByteIO.putU32 and TcpFramesTest beyond the card — tokens/serverTick need it, and every encoder needs a round-trip test.
- 2026-10-14 — decoders throw BufferUnderflowException on short input; server/client receive paths (T03/T04) must catch it and count a bad packet.
- 2026-10-14 — NetMetrics.sample takes a Counters record (built from Connection) so tests can fake counters; NetSnapshot holds only network numbers + preset/transport — prediction/buffer stats for the netgraph come from the race view (T09/T10) since they live on the render thread.
- 2026-10-14 — ServerOutbox.lobby/closeLobby address TCP by connection id, not player id — a REJECT goes to a socket that never got a seat.
- 2026-10-14 — UdpServer keeps one inbound + one outbound Conditioner per peer (seeds config.seed+n) so each datagram keeps its address.
- 2026-10-14 — --bots is parsed but the headless server cannot start bots (server must not depend on netclient); use :netclient:runBot or the client's Host button.
- 2026-10-14 — BOARD_STATE.round is 1-based (round 1 of N); minigame countdown is 90 ticks (GAME_COUNTDOWN_TICKS).
- 2026-10-14 — Session returns to LOBBY when no session player is connected, or when the session started with humans and none is connected — so bot-only sessions keep running.
- 2026-10-14 — A HELLO during COUNTDOWN takes a seat and cancels the countdown (new player is not ready).
- 2026-10-14 — added BotBrains.registerAll (one place to register brains as games land) and AVATAR_COUNT=8 in GameConstants; netclient gets testImplementation project(':server') for ClientServerIT (test-only, no cycle).
- 2026-10-14 — T05 and T06 built and committed together (user asked to go faster; T05's temporary 'Connected as player N' label was skipped since T06 replaces it).
- 2026-10-14 — Badges drawn with batch textures (TextureFactory.badges) instead of ShapeRenderer, so menu screens never switch renderers.
- 2026-10-14 — Fallback built-in font borrows '-', '.', 'x', '+' glyphs for em/en dash, middle dot, ellipsis, ×, ± so text never shows boxes.
- 2026-10-14 — Launcher flags --host --name --autoconnect --preset, plus --autoready for scripted smoke tests; Enter/Space toggle ready in the lobby.
- 2026-10-14 — Client logs, CSV and screenshots resolve to the project root even though :lwjgl3:run starts in assets/ (MiniPartyGame.outputPath).
- 2026-10-14 — Roulette seats are indexed by position in the session's seat list (not player id) for nonces and spinsLeft, matching docs/games/10 (nonceBySeat).
- 2026-10-14 — The first cylinder is committed at onStart; the first TURN_PROMPT waits until the 3 s start countdown is over.
- 2026-10-14 — animation pass requested by the user ahead of T11: Mario Party-style iris-wipe transitions, READY?/START!/FINISH! banners (fx/Banner), staggered card/row entrances, ready hops, crown on the board leader, bouncing intro titles; Roulette restyled after Buckshot Roulette (dark room, swinging lamp + dust motes, aiming revolver, 0.7 s suspense push-in before each result, heartbeat vignette on your turn, brass chamber pips, typewriter dealer lines). Rules and wire format unchanged; the verify verdict is shown when the bang animation plays.
- 2026-10-14 — docs/games/20 §7 says the tile multiset sums to 13; its own value table sums to 12. The table is the rule; the test checks 12.
- 2026-10-14 — SessionTest now uses an empty MinigameRegistry (every game = stub) since it tests the session flow, not the games.
- 2026-10-14 — Cut-line review (2026-10-14, ahead of the 18 Oct date): nothing cut; all three games, delta snapshots and interpolation are in.
- 2026-10-14 — T09 and T10 built together: delta snapshots, SnapshotBuffer, ServerClock interpolation and [ ] delay keys landed with the predictor because they share RaceCodec and the view.
- 2026-10-14 — Race additions requested by the user (see docs/games/30 §12): F1-inspired tracks Monza/Monaco/Silverstone in a 1920x1080 world, follow camera + minimap, server-side car collisions (CarCollisions, integer-only), EVENT 1 TRACK; remote positions quantised at 1/8 px (was 1/32) so i16 covers 4095 px; Track/CarSim copied from reference gained worldW/worldH (Neon Loop hash unchanged); Monaco is 2 laps.
- 2026-10-14 — Bot brains now start in the same event batch as MINIGAME_START (game messages sent in onStart were being dropped).
- 2026-10-14 — --debug launch flag turns on F3+F4 at startup.
- 2026-10-14 — Fragmentation (docs/03 §9 stretch) not implemented: no shipped message needs it.
- 2026-10-14 — lwjgl3 run adds --enable-native-access=ALL-UNNAMED and a GC log at logs/gc.log (T11 check).
- 2026-10-14 — Missing project fonts now fall back to a system TTF before the built-in bitmap font; real fonts from docs/06 still give the intended look.
- 2026-10-14 — Assets were downloaded by the agent at the user's request (overrides the docs/06 'human downloads' note); all CC0/OFL, listed in assets/CREDITS.md. No music loops yet.
- 2026-10-14 — Whole client going 3D at the user's request: the simulation, protocol and netcode stay 2D; only drawing changes (sim (x,y) px -> world (x*0.05, 0, -y*0.05)).
- 2026-10-14 — CarState.drsOpen is not part of hash() so the reference hash test stays valid.

## Measurements (for the report)
<!-- e.g. 2026-10-20 — delta vs quant: 2.1 kB/s vs 2.3 kB/s per viewer, wifi preset -->

## Log
<!-- YYYY-MM-DD Txx — what was built; numbers measured; anything surprising. -->
2026-10-14 T00 — skeleton: 5 Gradle modules, Log, GameConstants, temp ServerMain/BotMain, launcher 1280x720 vsync, clear #0E0B16. build green, server prints "server ok", client starts cleanly; no com.badlogic in pure modules. Surprise: Gradle 9.7.1 fails on JDK 27 (class file 71), needed JDK 25.
2026-10-14 T01 — copied reference net/math/race/roulette + 8 tests (29 pass, byte-identical); added MsgType, Ports, ByteIO, TcpFrames, MinigameId, PlayerInfo, Scoring, LobbyCodec, SessionCodec; :common:test 61 tests green, incl. golden-bytes checks for JOIN_REQ and PlayerInfo.
2026-10-14 T02 — Conditioner (pooled buffers, FIFO unless reorder, TCP HOL emulation), ConditionerProfile in permille, NetMetrics (250 ms samples, 8-sample loss window, RFC 3550 jitter, 120-sample history), NetSnapshot, CsvLogger. Measured in tests: LAN loss 1.0 % ±0.2 over 100k, WIFI dup ~0.5 %. common 68 / netclient 7 tests green.
2026-10-14 T03 — server core: ServerConfig, ServerMain(+startInBackground/ServerHandle), UdpServer (per-peer conditioners, JOIN_REQ admission by peeked token), TcpLobbyServer/LobbyHandler/LobbyEvent, Session FSM with reconnection catch-up and crash-safe minigame calls, ServerLoop, StubGame, registry. SessionTest 15 tests green; :server:run logs 'UDP 47000 / TCP 47001 listening'.
2026-10-14 T04 — netclient: NetEvent, ClientSession (net thread + TCP reader, conditioners, metrics, JOIN after WELCOME, 5 s connect timeout, polite close/abort), ClientModel, ServerClock, BotClient/BotMain/BotBrain/BotActions/StubBotBrain. ClientServerIT (2 bots, full 1-round session, back to lobby) green in ~34 s. Manual: 4 bots join, play stub rounds; --reconnect-test bot reconnected to seat 0 after 3 s; killing bots gave 4 timeouts ~4.6 s later, then lobby.
2026-10-14 T05 — client shell: services (Palette, AssetPaths, Assets w/ AssetManager+placeholders, Fonts FreeType 2x w/ built-in fallback, Audio/Sfx, UiSkin in code, Settings), fx (TextureFactory, PartyBackground, Particles, ScreenShake, Flash, BadgeRenderer, AvatarRenderer), overlays (Toast, Help, NetGraph, DebugFlags), GlobalKeys, Splash + Connect screens, MiniPartyGame with fade + routing. Verified with an empty assets/ folder: starts, logs each missing font once, lobby renders with fallbacks.
2026-10-14 T06 — flow screens Lobby/Board/Intro/Game(accumulator + pause)/Results/Final, ClientMinigame/Registry/GameRenderContext/IntroCard/StubView, routing by message type, PLAYER_STATUS toasts, reconnect loop (HELLO with token every 2 s for 30 s), Add bot/F8 in-JVM BotClients. Smoke: client + 3 bots played full sessions twice (lobby -> board -> intro -> stub -> results -> final -> lobby), screenshots checked.
2026-10-14 T07 — Russian Roulette: RouletteCodec, RouletteGame (commit before nonces, seat-indexed nonces, turn token, 10 s / 2 s auto-pull, STATE_SYNC on reconnect, --tamper-roulette), RouletteVerifier, RouletteBotBrain, RouletteView (table, rotated seats, cylinder anim, BANG flash/shake/burst/confetti, OUT stamp, timer ring, fairness badge, F4 panel). Tests: RouletteCodecTest 5, RouletteGameTest 9, RouletteVerifierTest 5. Live: client + 3 bots, every cylinder VERIFIED; tamper run -> TAMPER DETECTED on every reveal; 4-bot soak ran games back to back with no exceptions; bullet chamber distribution over 60k cylinders uniform (~10k each).
2026-10-14 extra — animation pass (see Decisions); build green; roulette re-run with client + 3 bots: all cylinders VERIFIED.
2026-10-14 T08 — Gold Rush Lite: GoldRushRules/Codec, GoldRushGame (DIG_RESULT only to the digger, PICKED/PHASE_DUG without values, SHOWDOWN, STATE_SYNC), GoldRushBotBrain, GoldRushView (night claim, dirt tiles with fixed speckles, hover/lock, ? + digger avatars, ordered showdown flips with gold/dirt/cave-in effects, totals overlay with shared placements, F4 'what the server told me'). Tests: GoldRushRulesTest 3, GoldRushGameTest 6 incl. the no-value-before-SHOWDOWN broadcast scan. Live: client + 3 bots, game completes, tie shown as equal placement. Wireshark capture still to do (human).
2026-10-14 T09 — Neon Race I: RemoteCar, RaceSnapshot, RaceCodec (full/delta/naive with integer-only f32 bits, INPUT_CMD x3 newest first), NeonRaceGame (input buffer, skip/starve, history ring 64, per-viewer delta vs acked baseline), RacePredictor, RaceBotBrain, NeonRaceView/TrackRenderer(FBO)/CarRenderer, F4 ghost + Δ. Measured at wifi (150 ms / 5 %): RTT ~164 ms, steady correction 0.0 px, snapshot 51-69 B delta vs 78 B full quant (3 remotes), BW in ~1.6-2.1 kB/s per viewer. Full default playlist 1,2,3 ran end to end with 4 bots -> MVP.
2026-10-14 T10 — Neon Race II: SnapshotBuffer (interp, dead reckoning to 7.5 ticks then FROZEN, bufferDepth) + test, ServerClock-driven render time, [ ] delay keys, dashed outlines + buffer bars in F4, netgraph pred/buf/delay/extrap/undec, trails, off-track dust, finish confetti; undecodable stayed 0 in all runs.
2026-10-14 T12 — TCP transport: SET_TRANSPORT + TUNNEL on both sides (client sendRaw/TCP reader, server LobbyEvent.Tunnel -> UdpServer.tunnelIn, per-peer TunnelSink), conditioners switch to TCP head-of-line emulation, F6 toggle + netgraph TCP label; CSV columns complete; tools/plot.py and tools/miniparty.lua copied. ClientServerIT: a full session with one bot tunnelled over TCP passes. plot.py not run here: matplotlib is not installed on this machine (pip install matplotlib).
2026-10-14 T13 — games 4-5 skeletons: ArenaSim/HillCodec (constants), HuntMap (walls, spawns), HuntCodec, Visibility fully implemented (range, 70 deg cone via dot product, wall LOS with integer orientation tests) + VisibilityTest 5; HillGame/HuntGame (stub behaviour under real ids), Hill/HuntBotBrain (idle), HillView (arena + zone) / HuntView (maze) over the stub art; all registered. --playlist=1,2,3,4,5 with 4 bots: full five-round session to final standings, no errors.
2026-10-14 T14 — README (build, run, options, keys, ports, firewall, diagnostics, jpackage), scripts/run-server|run-client .sh/.bat, client fat jar (:lwjgl3:jar -> lwjgl3/build/libs/mini-party.jar, 17.5 MB with assets + natives), server-all.jar without version suffix. Both jars start from the command line; the client jar also runs from another directory.
2026-10-14 T11 — polish/perf: race with 4 cars + particles under -Xlog:gc: 1 GC event, max pause 2.5 ms (limit 20 ms). Fonts fall back to system TTFs through FreeType (Noto/Liberation/DejaVu, Arial/Consolas on Windows) instead of the scaled 15 px built-in font, which was the blurry text. Roulette revolver redrawn as one top-down gun (grip, hammer, guard, frame, barrel) with the firing chamber facing the barrel; odds/pips moved to the bottom-left; SPIN & PULL label scale fixed (Label font scale is absolute). Visual checklists still need the human pass.
2026-10-14 XX — assets: Google Fonts (Lilita One, Nunito ExtraBold, Orbitron Black cut from variable fonts, JetBrains Mono) and Kenney CC0 art + sfx copied into assets/ with credits; avatars keep their proportions; particles use spark/star/smoke images; Gold Rush uses dirt/gem/coin/rock/bomb sprites; icons tinted per game. Invite: JoinLink (IP, IP:port, miniparty:// link, 10-char Crockford invite code) + JoinLinkTest; lobby invite card with COPY INVITE; Connect accepts any form; --join= and --autohost launch flags.
2026-10-14 3D — 3D race: Scene3D (perspective camera on the 2D letterbox, sun + shadow map, decals, screen projection) and Models (procedural + OBJ via Assets.model); RaceScene3D builds a smooth ribbon road with neon rail walls and glow, dashes, 3D chequered finish, checkpoint pillars, Kenney racing-kit gantry/grandstands/light posts/trees; Kenney race car repainted per seat; chase camera; F4 ghost = see-through car. tools/split_obj_groups.py fixes multi-material OBJ groups for libGDX's ObjLoader. F1 tracks smoothed with integer Catmull-Rom (TracksTest adjusted); collisions now cost 1/16 speed per touching tick (was 1/4). DRS: zones per track, server latches eligibility at zone entry (within 1 s of the car ahead, lap >= 2), CarSim.step(..., drsAllowed) raises top speed 20 % with ACTION, own snapshot flags carry eligibility so prediction matches; old step() unchanged so the reference hash still matches.
2026-10-14 extra — brakes: F1 tracks are grip-limited (lateral accel <= 0.2 px/tick^2: full-speed turn radius ~180 px), so corners need braking; TracksTest shows a no-brake car spends > 5 s off track on Monaco; braking autopilot laps Monza 85 s / Monaco 81 s / Silverstone 87 s; bots look ahead and brake per bend.
2026-10-14 extra — 3D menus: BaseScreen gained a 3D pass (content -> 3D -> overlay); PetStage puts each player's Cube Pet on its seat ring in the lobby cards and on the podium, scaled by distance so all look the same size. Fixed: Camera.getPickRay flips y with the real window height (Scene3D.pickRay/floorAt), and Kenney OBJ textures need V flipped (ObjLoaderParameters(true)).
2026-10-14 extra — parallel work started in agent worktrees: race polish + F1 broadcast HUD, Buckshot Roulette redesign in 3D, Gold Rush 3D, King of the Hill full game, Shadow Hunt full game.
