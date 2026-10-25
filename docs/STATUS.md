# STATUS — progress tracker (the agent updates this after every task)

## Tasks

### Phase 2 — Evogen Racing (branch `evogen-racing`; cards in docs/07-TASKS.md)
- [x] E00 Evogen pivot: race only, race-weekend championship, rename, assets
- [x] E-NET-1 Up to 16 cars
- [x] E-TOOL-2 Automated experiment runner and graphs
- [x] E-NET-2 Priority snapshots with a byte budget
- [x] E-NET-3 Redundant inputs: measure and tune
- [x] E-NET-4 Adaptive interpolation delay
- [x] E-NET-13 LAN discovery
- [x] E-TOOL-1 Wireshark dissector polish
- [ ] E-NET-5 Server input buffer and client time dilation
- [ ] E-NET-6 Predicting car-to-car contact
- [x] E-NET-7 Congestion control
- [x] E-NET-8 HMAC packet authentication and challenge handshake
- [x] E-TOOL-3 One-hour soak test
- [x] E-TOOL-5 Replays from inputs
- [x] E-TOOL-7 Cheat check by re-simulation
- [x] E-TOOL-6 Ghost car and time trial
- [x] E-GAME-1 Fastest-lap bonus point
- [x] E-GAME-2 Slipstream
- [x] E-GAME-11 Spectator mode
- [x] E-NET-10 Fragmentation for large reliable messages
- [x] E-NET-9 Path MTU discovery
- [x] E-TOOL-4 Live web dashboard for the server
- [x] E-GAME-10 Reverse-grid sprint option
- [x] E-GAME-8 Elimination mode
- [x] E-GAME-9 Team racing
- [x] E-GAME-3 Better handling and drift
- [x] E-GAME-4 Tyre wear and pit stops
- [x] E-GAME-6 Track loader and editor
- [x] E-GAME-5 Weather
- [ ] E-GAME-7 Kart mode with server-decided item boxes
- [x] E-NET-11 IPv6
- [x] E-NET-12 NAT hole punching with a rendezvous helper
- [x] E-PLAT-1 Gamepad support
- [x] E-PLAT-3 Split-screen local + online
- [x] E-PLAT-4 Browser spectator via WebSocket bridge
- [x] E-PLAT-2 Android build — CUT (see Decisions)
- [x] E-POL-1 Prediction on/off debug key
- [x] E-POL-2 Layered engine sound
- [x] E-POL-3 Team helmets instead of animal portraits

### Phase 1 — Mini Party (history)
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
- 2026-10-24 — Suzuka left out of the calendar — its figure-eight crosses itself on a bridge, which a flat track cannot represent (import_track --check: 28 px clearance).
- 2026-10-25 — E-PLAT-2 Android build cut — no Android SDK on the dev machine and the card lists Android first in the cut order; the user chose to skip it.
- 2026-10-25 — E-NET-4 jitter = peak |D| over the last 60 snapshots (not the RFC 3550 mean, which would not reach 5 ticks at ±40 ms); loss = the transport's ack-based lossInPct, not server-tick gaps, because E-NET-7 skips snapshots on purpose (at wifi 5 % loss it backs off to ~12 snapshots/s and the gaps read as 60 % loss: delay sat at 11 ticks).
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
- 2026-10-14 — Client logs, CSV and screenshots resolve to the project root even though :lwjgl3:run starts in assets/ (EvogenGame.outputPath).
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
- 2026-10-22 — Pivot to Evogen Racing on branch `evogen-racing`: racing is the only game; Roulette, Gold Rush, King of the Hill, Shadow Hunt and the minigame framework (Minigame, registries, stubs, intro cards, board) removed — the race exercises the protocol most.
- 2026-10-22 — `WeekendPart` (QUALIFYING 1, RACE 2) is the first byte of every message on channels 2 and 3, replacing the game id; the server drops inputs whose part is not on track, so late qualifying packets are harmless during the race.
- 2026-10-22 — New session messages STANDINGS 0x11, PART_START 0x13, PART_END 0x14 (adds bestLapTicks u16, 0xFFFF = none); codes 0x12, 0x20–0x24, 0x26 retired and never reused; EVENT 2 LAP added (playerId, lap, lapTicks, bestTicks).
- 2026-10-22 — Qualifying: same RaceGame, cars are ghosts (no CarCollisions), laps unlimited (QUALI_LAPS 255), ends on the clock even mid-lap, free DRS in zones; grid = best lap ascending, untimed drivers after timed ones by progress, equal keys broken by player id so the grid is a strict order. No points.
- 2026-10-22 — `--quali-seconds=0` skips qualifying; the grid is then seat order.
- 2026-10-22 — F1 points 25/18/15/12/10/8/6/4/2/1 at the race classification; championship ties share a place.
- 2026-10-22 — `--calendar` (names, ids, `all`, `random`; `--track` alias) replaces `--playlist`/`--rounds`; default `all` (4 rounds). Host screen chips pick the calendar (prefs key hostCalendar).
- 2026-10-22 — Java packages `party.*` → `evogen.*`; MiniPartyGame → EvogenGame, PartyBackground → MenuBackground; artifacts EvogenRacing / EvogenRacingServer, jar evogen-racing.jar, systemd evogen-server (user evogen), dissector tools/evogen.lua.
- 2026-10-22 — Invite links use `evogen://`; libGDX Preferences key `evogen-racing` (old Mini Party settings are not migrated); fallback output folder ~/EvogenRacing.
- 2026-10-22 — Fonts: Titillium Web Black/Bold (OFL) replace Lilita One and Nunito; Orbitron stays for the HUD and wordmark.
- 2026-10-22 — Audio: CC0 engine loop (domasx2, loop_2) pitched 0.6–1.85 by own-car speed; CC0 tyre squeal (BigSoundBank #0500, 1.5 s cut) looped when steering above 55 % speed or off track. Unused party sounds and the hill/hunt/roulette music removed.
- 2026-10-22 — Brand: new speed-stripe "E" mark + Orbitron/Titillium wordmark, app icon, PNG/ICO/ICNS exports (ICNS written by a small script; ImageMagick cannot write it); the menu shows team cars on turntables instead of the party mascots (Cube Pets kept for the podium and lobby).

## Measurements (for the report)
- 2026-10-22 — E-NET-1, 16 cars, Neon Loop autopilot, acks 3 ticks late: full quantised snapshot 210 B, delta 121 B average (max 210 B), ≈ 3.6 kB/s per viewer at 30 Hz; 4 cars was 78 / ≈ 69 B.
<!-- e.g. 2026-10-20 — delta vs quant: 2.1 kB/s vs 2.3 kB/s per viewer, wifi preset -->

## Log
<!-- YYYY-MM-DD Txx — what was built; numbers measured; anything surprising. -->
2026-10-14 T00 — skeleton: 5 Gradle modules, Log, GameConstants, temp ServerMain/BotMain, launcher 1280x720 vsync, clear #0E0B16. build green, server prints "server ok", client starts cleanly; no com.badlogic in pure modules. Surprise: Gradle 9.7.1 fails on JDK 27 (class file 71), needed JDK 25.
2026-10-14 T01 — copied reference net/math/race/roulette + 8 tests (29 pass, byte-identical); added MsgType, Ports, ByteIO, TcpFrames, MinigameId, PlayerInfo, Scoring, LobbyCodec, SessionCodec; :common:test 61 tests green, incl. golden-bytes checks for JOIN_REQ and PlayerInfo.
2026-10-14 T02 — Conditioner (pooled buffers, FIFO unless reorder, TCP HOL emulation), ConditionerProfile in permille, NetMetrics (250 ms samples, 8-sample loss window, RFC 3550 jitter, 120-sample history), NetSnapshot, CsvLogger. Measured in tests: LAN loss 1.0 % ±0.2 over 100k, WIFI dup ~0.5 %. common 68 / netclient 7 tests green.
2026-10-14 T03 — server core: ServerConfig, ServerMain(+startInBackground/ServerHandle), UdpServer (per-peer conditioners, JOIN_REQ admission by peeked token), TcpLobbyServer/LobbyHandler/LobbyEvent, Session FSM with reconnection catch-up and crash-safe minigame calls, ServerLoop, StubGame, registry. SessionTest 15 tests green; :server:run logs 'UDP 47000 / TCP 47001 listening'.
2026-10-14 T04 — netclient: NetEvent, ClientSession (net thread + TCP reader, conditioners, metrics, JOIN after WELCOME, 5 s connect timeout, polite close/abort), ClientModel, ServerClock, BotClient/BotMain/BotBrain/BotActions/StubBotBrain. ClientServerIT (2 bots, full 1-round session, back to lobby) green in ~34 s. Manual: 4 bots join, play stub rounds; --reconnect-test bot reconnected to seat 0 after 3 s; killing bots gave 4 timeouts ~4.6 s later, then lobby.
2026-10-14 T05 — client shell: services (Palette, AssetPaths, Assets w/ AssetManager+placeholders, Fonts FreeType 2x w/ built-in fallback, Audio/Sfx, UiSkin in code, Settings), fx (TextureFactory, MenuBackground, Particles, ScreenShake, Flash, BadgeRenderer, AvatarRenderer), overlays (Toast, Help, NetGraph, DebugFlags), GlobalKeys, Splash + Connect screens, EvogenGame with fade + routing. Verified with an empty assets/ folder: starts, logs each missing font once, lobby renders with fallbacks.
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
2026-10-14 merge — Gold Rush 3D (claim deck, mine, lanterns, mounds -> holes, items rise only for known values, "?" for others, showdown reveal); King of the Hill complete (ArenaSim, HillCodec, HillGame with WorldHistory lag compensation rewinding RTT + interp delay, DiscPredictor, bot, 3D arena; 88 B snapshots ~2.8 kB/s; rewind 3-4 ticks on LAN; shove raised to 13 px/tick so knock-offs happen); Shadow Hunt complete (HuntSim, per-viewer LOS filtering, scan, tags, --hunt-no-filter, HuntPredictor, nav-grid bots, graveyard 3D with wall-clipped flashlight fan; hunter snapshots 44-48 B vs 65 B unfiltered, -27..32 %); Neon Race night circuit (procedural grass/asphalt/gravel, kerbs by curvature, LED barriers, floodlights), brake + DRS lights, F1 broadcast HUD (start lights, timing tower, lower thirds, DRS + telemetry, LIVE), TV cameras (C). All built by parallel agents, merged with green builds.
2026-10-14 merge — Buckshot Roulette replaces Russian Roulette (game 1): live/blank shells, 3 charges, shoot self or a rival, items (magnifier = private PEEK, cigarettes, beer, saw, cuffs), shell counts/order/item deals all derived from the commit-reveal outcome (ShellRng, rejection-sampling Fisher-Yates), verifier checks seed, own nonce, counts, deals and every shell seen; step-numbered events over the unordered TURN channel; all-procedural 3D table scene. Bot-only tables run at double pace (ClientServerIT ~42 s). Every game is now 3D and all five play end to end.
2026-10-14 fixes — default playlist is now all five games (was 1,2,3, so hosting showed 3 rounds); striped pet eyes were z-fighting in a 16-bit depth buffer: launcher asks for 24-bit depth + 4x MSAA and the near plane went 0.1 -> 0.3; roulette items renamed cigarettes -> Medkit and beer -> Ejector (wire codes unchanged; new first-aid-kit and lever props); board rows realigned (name above the avatar centre, bar and score just below); lobby invite panel widened so the code no longer runs under COPY INVITE.
2026-10-15 fixes — race bots rewritten around RaceDriver (pure pursuit along the centreline + lane offset, braking from the CarSim grip/turn-rate limits, anti-chatter steering, lane change to overtake, reaction 1-2 ticks): headless 4-bot runs had 4-9 s of circling per race for the slow-reaction bot and 0-4 % off track; now 0 % off track, no circling, laps 20-40 % faster, steering flips 3/s -> ~1/s; Monaco 3-lap bot race finished within 5 s. King of the Hill thrust 0.35 -> 0.55 (cruise 2.6 -> 4.0 px/tick), cap 4 -> 6, dash 10 -> 12. Shadow Hunt both 4.0 px/tick (was 3.2/3.0); any hunter edge at that speed won 6/6 bot rounds, equal speeds keep the old 5/6. "?" help button bottom-left on every screen (also F1): how-to-play page for the game on screen or coming up (party overview otherwise), items, controls, keys; clicks/Esc close it first.
2026-10-15 race keys — SPACE brakes (S / Down still do), DRS moved to E or Shift; intro card, help page, README and docs/games/30 updated.
2026-10-15 invites — JoinLink carries an optional second address: the host's Tailscale IP (100.64.0.0/10) when present; link "miniparty://lan,ts:port", code 10 -> 17 chars (old codes still parse). Joiners try each address in order (joinAny): tested with a dead 10.255.255.1 first, it timed out in 5 s and joined over Tailscale (TCP + UDP).
2026-10-15 menu — title menu after the splash (animated brand logo: the four-petal mark spins in and sways over the wordmark, four Cube Pets hop either side; PLAY / HOW TO PLAY / SETTINGS / QUIT; settings: master, music, SFX volume in 10 % steps + fullscreen); brand logo also on the splash and connect screens (mipmapped PNGs, text fallback), window icon from assets/brand/png; connect screen has "< MENU" and Esc; launch options that connect (--autohost/--autoconnect/--join/--host) skip the menu.
2026-10-15 music — CC0 tracks in assets/music (Juhani Junkala chiptunes, congusbongus horror drone for roulette; Ogg Vorbis q4, 5.7 MB); EvogenGame.musicFor picks the track per screen / game and crossfades with the screen fade (menu, lobby/board/results, one per game, podium); views no longer set music themselves; volumes in Settings.
2026-10-15 packaging — ./gradlew packageAll: jpackage app-images with a jlink runtime trimmed to the jdeps modules (client java.base,java.desktop,jdk.unsupported; server java.base), zipped with exec bits kept: client 56 MB zip / 116 MB unpacked, server 20 MB / 58 MB on Linux x64. Packaged client started from / (read-only cwd: outputs fall back to ~/MiniParty), loaded assets from the jar and joined the packaged server. Icons ico/icns/png generated from assets/brand. .github/workflows/release.yml: tests, then zips on ubuntu/windows/macos, Release on v* tags. macOS build is arm64 and unsigned (README: xattr).
2026-10-15 server deploy — packaging/server: systemd unit (user miniparty, Restart=on-failure, ProtectSystem=strict, logs in /var/lib/miniparty-server/logs) + install-server.sh (unzip, install to /opt, enable, ufw/firewalld ports), both shipped inside the server zip; README "Dedicated server" section incl. free cloud VMs. Clean-clone check: fresh git clone -> ./gradlew build packageAll green, both zips built. Installer not executed here (needs sudo).
2026-10-22 E00 — Evogen pivot on branch evogen-racing: other four games, framework, their tests/assets/docs removed; race-weekend Session (STANDINGS → qualifying → CLASSIFICATION → race → CLASSIFICATION per track → FINAL), RaceGame quali mode with lap timing + EVENT LAP, F1 points, calendar option and host chips, StandingsScreen/ClassificationScreen/qualifying HUD; full rename to evogen.*; new logo, icons, fonts, engine/tyre audio. ./gradlew build green; SessionTest runs a 2-round championship (quali 2 s, 1 lap, idle cars) end to end; ClientServerIT ~72 s: two bots qualify, race and reach the podium back to lobby (TCP-tunnel variant ~45 s); live run: client + 1 bot, qualifying tower and grid (P1 0:10.967 / P2 0:12.133 on Neon Loop) checked by screenshot.
2026-10-22 E-NET-1 — MAX_PLAYERS 4 -> 16 (GameConstants; RaceCodec uses it). Tracks.grid extends each track's 4 hand-placed slots to 16 by walking slots 2/3 back along the centreline in 40 px rows, keeping lateral offsets (integer-only; slots 0-3 unchanged so the CarSim hash holds); TracksTest checks all 16 on the road and none overlapping. Server/bot/3D arrays sized by the constant; 16 team colours (first four unchanged, badge shape = seat % 4); lobby is a 4x4 grid of compact cards with 2D portraits; timing tower rows 19 px; standings switch to two compact columns past 5 drivers; classification rows shrink to fit 16; podium lists 4th+ in a column. Live: headless server, Monza, --quali-seconds=20, 16 runBot bots: full weekend, all 16 finished, no exceptions. Snapshot sizes in Measurements. Visual check of the 16-seat screens still to do by the human (my screenshots were covered by the user's own game window).
2026-10-24 extra — five more real circuits from TUMFTM centrelines via tools/import_track.py (2 laps each): Spielberg, Hungaroring, Barcelona, Melbourne, Austin (ids 4-8); Tracks.ALL now 9; host calendar chips wrap 5 per row; help page lists all nine with tighter rows. TracksTest green for all (no shortcuts, 16 slots on road, autopilot finishes). Live: headless server --calendar=austin,hungaroring + 3 runBot bots: full weekend, race 2 laps Austin ~126 s, Hungaroring ~145 s, no exceptions. Connect screen and help page still need a visual check by the human.
2026-10-24 merge — parallel lanes merged into evogen-racing (lane notes in docs/lanes/*.md): E-GAME-1, E-GAME-10, E-GAME-2, E-GAME-3, E-GAME-8, E-NET-10, E-NET-7, E-NET-8, E-PLAT-1, E-POL-1, E-POL-2, E-POL-3, E-TOOL-1, E-TOOL-5, E-TOOL-7. Conflicts resolved in ServerConfig (replay dir + sprint + mode), RaceGame step loop (replay recording + elimination + slipstream tow), dissector (rewrite + AUTH tag), 03-PROTOCOL. Integration fixes: ReplaySim applies slipstream tow (cheat check matched the server again), elimination stops the layered engine. ./gradlew build green.
2026-10-24 merge — client lane merged: E-PLAT-3 split-screen, E-PLAT-4 browser spectator; E-PLAT-2 Android blocked (no Android SDK on this machine). Also fixes a freeze on long circuits (TrackDressing kerb loop stepped a float by 1e-5 and stalled at ~344 px on Monza; now integer-counted, TrackDressingKerbTest). SpectatorFeedTest updated to the protocol v2 join. ./gradlew build green.
2026-10-24 merge — rules lane merged: E-GAME-9 team racing, E-GAME-11 spectator mode (protocol 3: team bits in PlayerInfo flags, HELLO flags byte with spectator bit, spectator count in LOBBY_STATE; SET_TEAM 0x18 on the TCP lobby; EV_ELIMINATED 5). Clean merge, ./gradlew build green.
2026-10-25 merge — transport lane merged: E-NET-9 path MTU discovery, E-NET-11 IPv6 (dual-stack server), E-NET-13 LAN discovery (UDP 47002), E-NET-12 NAT hole punching via the new rendezvous module (UDP/TCP 47010). New codes 0x05 CHALLENGE, 0x59-0x5F discovery/rendezvous. Clean merge, ./gradlew build green. A stuck `git pull --rebase` (from 22:26) in the main checkout was aborted first; it had flattened the lane merges.
2026-10-25 merge — tools lane merged: E-TOOL-6 time trial + ghost car, E-TOOL-4 live web dashboard (JDK HttpServer, --dashboard-port), E-TOOL-3 one-hour soak test (SoakIT, separate soakTest task, not in build); replays now model elimination mode (ReplayFile v2). Conflicts in ServerMain (discovery + dashboard + rendezvous options) and the dissector resolved; ./gradlew build green.
2026-10-25 merge — netsnap lane (E-TOOL-2 experiment runner, E-NET-2 priority snapshots with byte budget, E-NET-3 input redundancy 1..8) and sim lane (E-GAME-4 tyres + pit stops, E-GAME-6 track files + editor + TRACK_DATA 0x17, E-GAME-5 weather) merged; numbers in docs/lanes/netsnap.md and sim.md. Conflicts in ServerConfig (budget/priority + tyres/weather), bot early-snapshot buffering (both lanes fixed it), 03-PROTOCOL, RaceGameTest resolved; ./gradlew build green. Remaining work continued without subagents (user request).
2026-10-25 E-NET-4 — InterpDelayController (target 1 tick + 2 × peak inter-arrival deviation + 1 tick per 5 % loss, ±1 tick/s, 1..12) in RaceView (auto until [ ] pressed, netgraph "auto/manual"; spectators stay manual) and in bots (ExperimentMain --interp=fixed|adaptive). Tests: steady → 1 tick; ±40 ms jitter → ≥ 5 ticks within 5 s, back within 15 s; loss 10 % → +2. Experiment (4 bots, Monza 1 lap): wifi fixed 100 ms 1.6 % frames extrapolating vs adaptive avg 152 ms 0.3 %; bad fixed 7.5 % vs adaptive 237 ms 0.1 %. Found: congestion control holds wifi/bad at ~12 snapshots/s.
