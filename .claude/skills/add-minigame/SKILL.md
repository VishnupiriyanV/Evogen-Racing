---
name: add-minigame
description: The pipeline for adding or completing a Mini Party minigame (server game, shared codec/sim, client view, bot brain, registration, tests). Use when implementing Roulette, Gold Rush, Neon Race, King of the Hill or Shadow Hunt, or any new minigame.
---

# Add a minigame — the pipeline

Every minigame is the same eight pieces. Build them in this order; each step compiles and is
testable before the next. The full contract is in `docs/04-MINIGAME-FRAMEWORK.md`; the game's own
spec is `docs/games/<NN>-<name>.md`. Normally this runs inside `/implement-task` for T07–T10/T13.

| # | Piece | Module / path | Done when |
|---|---|---|---|
| 1 | Id + metadata | `common/.../game/MinigameId.java` (already lists all five) | id byte matches spec |
| 2 | Codec (+ sim if realtime) | `common/.../game/<name>/` | round-trip tests pass; sim determinism test passes |
| 3 | Server game | `server/.../games/<Name>Game.java` implements `Minigame` | unit test drives it with fake `GameContext` to completion |
| 4 | Register server | `MinigameRegistry` | `--playlist=<id>` starts it |
| 5 | Bot brain | `netclient/.../bot/<Name>BotBrain.java` | 4 bots finish a round headless |
| 6 | Client view | `core/.../games/<name>/<Name>View.java` implements `ClientMinigame` | playable with keyboard |
| 7 | Register client | `ClientMinigameRegistry` | intro card, view and results show |
| 8 | Polish + debug overlay | same view | spec's "Visual checklist" all ticked |

## Rules that apply to every game
- First byte of every TURN/EVENT/INPUT/SNAPSHOT payload is the game id. Ignore messages whose id
  is not the running game (they are stale).
- Server validates every action (phase, turn, range). Invalid → ignore + `ctx.log`.
- Private information goes through `ctx.sendTo(player, ...)`; public through `ctx.broadcast(...)`.
- Every game must finish on its own: a hard time limit (`maxDurationTicks` in its spec) ends it with
  placements computed from current state.
- A disconnected seat must not block the game: turn games auto-act after the turn timer; realtime
  games feed "no input".
- `placements()` returns placement 1..N per player id; ties share a placement.
- The client view never decides outcomes. It animates what the server said.

## Stub mode (for games not built yet)
`StubGame` / `StubView` already exist. Registering a game id to the stub lets the session run it:
it shows the game's intro card, waits 5 s, and awards random placements. Use this to keep the
five-game playlist working while a game is unfinished.
