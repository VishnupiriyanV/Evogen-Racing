# CLAUDE.md — Evogen Racing (project instructions for Claude Code)

You are working on **Evogen Racing**: a 2–16 driver LAN racing championship in Java whose real
deliverable is a **hand-written reliable-UDP protocol**. Every track on the calendar is a race
weekend — qualifying sets the grid, then the race scores F1 points. The client is drawn with
**libGDX**. The server is headless pure Java and authoritative over everything that matters:
car positions, lap times, the grid, positions and points.

Evogen Racing grew out of Mini Party (a five-minigame party game). Only the racing game was kept;
the rest was removed on the `evogen-racing` branch.

## How you work in this repo

The human starts each task with `/implement-task E-XXX-n` (skill in `.claude/skills/`). One task per
session; the human runs `/clear` between tasks. If asked to work without the skill, follow the same steps:

1. Open `docs/STATUS.md`. Find the first Phase 2 task (`E-*`) whose box is not ticked. That is your task.
   Phase 1 (`T00`–`T14`) is finished history.
2. Open that task card in `docs/07-TASKS.md`. Read every spec section it links to **before** writing code.
3. Create or edit **only** the files the task card lists. If you think another file must change,
   stop and say so in your plan instead of doing it.
4. Run the task's acceptance commands. Fix until they pass. Never skip, delete or `@Disabled` a test
   to make a build green.
5. Tick the task in `docs/STATUS.md` and add one dated line under "Log" saying what you did and any
   numbers you measured. Commit the work (message `E-XXX-n: <summary>`, no attribution lines) and push it. Do not start the next task in the same run.

If a spec is ambiguous, choose the simplest behaviour that satisfies the acceptance criteria and write
the decision in `docs/STATUS.md` under "Decisions". Do not invent new features.

## The document map

| File | Use it for |
|---|---|
| `docs/01-PRD.md` | What we are building and why. Requirements are numbered FR-x / NFR-x. |
| `docs/02-ARCHITECTURE.md` | Modules, packages, threads, data flow, class list. |
| `docs/03-PROTOCOL.md` | Every byte on the wire. Message codes and payload layouts. |
| `docs/04-RACE-WEEKEND.md` | The rule book: championship, qualifying, race, grid, points, reconnection. |
| `docs/race/race-netcode.md` | The car on track: sim, prediction, reconciliation, interpolation, delta snapshots, view, bot. |
| `docs/05-CLIENT-UX.md` | Screens, layout coordinates, palette, fonts, animation, overlays, keys. |
| `docs/06-ASSETS.md` | Asset file names, sources, licences, fallbacks. |
| `docs/07-TASKS.md` | Task cards with acceptance criteria (Phase 2 = `E-*`). |
| `docs/08-TESTING.md` | Test list, manual test scripts, experiments, demo script. |
| `docs/reference/` | **Verified, tested source code** from Phase 1. Copy it; do not rewrite it from memory. |
| `.claude/rules/` | Extra rules that load automatically when you touch `common/`, `server/`, `netclient/`, `core/`. |
| `.claude/skills/add-race-feature/` | The pipeline for adding a race feature or mode across all modules. |
| `.claude/agents/protocol-reviewer.md` | Read-only reviewer subagent: run it on your diff before ticking a task. |

## Hard invariants (never break these)

- **Modules:** `common` (pure Java), `server` (pure Java), `netclient` (pure Java), `core` (libGDX),
  `lwjgl3` (desktop launcher). `common`, `server` and `netclient` must **never** import
  `com.badlogic.*`. The server must run headless on a machine with no display.
- **No networking or serialisation libraries.** No Netty, KryoNet, Kryo, Protobuf, Gson, Jackson,
  `java.io.Serializable`. Every byte is written by hand with `ByteBuffer` (big-endian).
- **No `float` or `double` in `common/src/main`.** Simulation is integer / Q16.16 fixed point.
  Never read a clock inside a simulation step. Floats are fine in `core`, `netclient` and tests.
- **Sequence numbers are `int` masked with `& 0xFFFF`.** Never `short`. Use `Seq.isMoreRecent`.
- **Read unsigned bytes as `b.get() & 0xFF`**, unsigned shorts as `b.getShort() & 0xFFFF`.
- **Authoritative server.** Clients send inputs and render views. The server alone decides positions,
  lap times, the grid and points; snapshots are written per viewer. A client never tells the server
  its own lap time or position.
- **The part byte.** Every message on channels 2 and 3 starts with the `WeekendPart` code
  (1 qualifying, 2 race). Drop and count anything for the wrong part.
- **Retired message codes** (0x12, 0x20–0x24, 0x26 — Mini Party's other games) must never be reused.
- **Threads:** never call a libGDX/OpenGL method off the render thread. Never touch a socket on the
  render thread. Network threads talk to the render thread through `ConcurrentLinkedQueue`.
- **Time:** `System.nanoTime()` only. Never `System.currentTimeMillis()` for timing.
- **Ticks:** server simulation and client prediction both run at exactly **30 Hz**
  (`GameConstants.TICK_HZ`). Rendering runs at the display rate and interpolates.
- **Ports:** UDP `47000`, TCP `47001` (constants in `evogen.common.net.Ports`, overridable by CLI).
- **Diagnostic colour:** pink `#FF6EA8` is reserved for network diagnostics (ghosts, netgraph).
  Never use it for gameplay.
- **Assets are optional at runtime.** Every texture/sound/font load goes through the asset services,
  which return a generated placeholder (or silence) and log once when a file is missing. The game
  must start and be playable with an empty `assets/` folder.

## Commands

```bash
./gradlew build                      # compile + all tests (must be green before you finish)
./gradlew :common:test               # fast unit tests
./gradlew :server:run --args="--calendar=monza,monaco --quali-seconds=60"
./gradlew :lwjgl3:run                # the libGDX client
./gradlew :netclient:runBot --args="127.0.0.1 3"   # three headless bot drivers
```

On Windows use `gradlew.bat`. If a command in a task card fails for an environment reason
(firewall, missing JDK), report it; do not work around it by changing architecture.
Long-running commands (`:server:run`, `:lwjgl3:run`, `runBot`) block the terminal: run them in the
background or ask the human to run them, and never leave a stray server holding ports 47000/47001.
When a task is finished and `./gradlew build` is green, commit it and run `git push` yourself; no need to ask. Stage files by name (never the stray empty root files), never force-push, and never push a red build. Commit messages and PR descriptions carry no attribution lines.

## Style

Java 25 language level. Prefer `final` classes, records for immutable messages/events, small methods,
explicit constants (no magic numbers in logic — put them in a `*Constants` class or at the top of the
class). One public top-level class per file. Comment the *why*, not the *what*. Log with the tiny
`evogen.common.util.Log` class (no logging frameworks).
