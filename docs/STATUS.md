# STATUS — progress tracker (the agent updates this after every task)

## Tasks
- [x] T00 Repository and project skeleton
- [x] T01 common: protocol foundation and codecs
- [ ] T02 Conditioner, metrics, CSV
- [ ] T03 Server core: UDP, TCP lobby, session FSM, stub game
- [ ] T04 netclient: ClientSession and headless bots
- [ ] T05 libGDX client shell: services, splash, connect, overlays
- [ ] T06 Session flow screens
- [ ] T07 Russian Roulette  — FIRST PLAYABLE (target Wed 14 Oct)
- [ ] T08 Gold Rush Lite
- [ ] T09 Neon Race I — MVP + cut-line review (target Sun 18 Oct)
- [ ] T10 Neon Race II — interpolation + delta
- [ ] T11 Polish and audio pass
- [ ] T12 Diagnostics complete (TCP toggle, CSV, plots, Wireshark)
- [ ] T13 Games 4 and 5 skeletons in the pipeline
- [ ] T14 Packaging, scripts, README — CODE FREEZE Wed 28 Oct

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

## Measurements (for the report)
<!-- e.g. 2026-10-20 — delta vs quant: 2.1 kB/s vs 2.3 kB/s per viewer, wifi preset -->

## Log
<!-- YYYY-MM-DD Txx — what was built; numbers measured; anything surprising. -->
2026-10-14 T00 — skeleton: 5 Gradle modules, Log, GameConstants, temp ServerMain/BotMain, launcher 1280x720 vsync, clear #0E0B16. build green, server prints "server ok", client starts cleanly; no com.badlogic in pure modules. Surprise: Gradle 9.7.1 fails on JDK 27 (class file 71), needed JDK 25.
2026-10-14 T01 — copied reference net/math/race/roulette + 8 tests (29 pass, byte-identical); added MsgType, Ports, ByteIO, TcpFrames, MinigameId, PlayerInfo, Scoring, LobbyCodec, SessionCodec; :common:test 61 tests green, incl. golden-bytes checks for JOIN_REQ and PlayerInfo.
