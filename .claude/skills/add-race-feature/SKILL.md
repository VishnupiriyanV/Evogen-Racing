---
name: add-race-feature
description: The pipeline for adding a race feature or game mode to Evogen Racing (shared sim/codec, server RaceGame/Session, netclient predictor and bot, core RaceView/HUD, tests, docs). Use for handling changes, slipstream, tyres, pit stops, elimination/team/kart modes, more cars, new tracks, or any change that touches the car on track.
---

# Add a race feature — the pipeline

A race feature usually crosses every module. Build the pieces in this order; each step compiles and
is testable before the next. The rules are in `docs/04-RACE-WEEKEND.md`, the netcode in
`docs/race/race-netcode.md`, the bytes in `docs/03-PROTOCOL.md`. Normally this runs inside
`/implement-task E-...`.

| # | Piece | Module / path | Done when |
|---|---|---|---|
| 1 | Shared sim | `common/.../game/race/` (`CarSim`, `CarState`, `Track`, `Tracks`, `CarCollisions`) | determinism test passes; integer / Q16.16 only |
| 2 | Wire format | `RaceCodec`, `SessionCodec`, `MsgType`; spec in `docs/03-PROTOCOL.md` | every encoder has a round-trip test (and a golden-bytes test for new layouts) |
| 3 | Server | `server/.../games/RaceGame.java` (on-track logic), `session/Session.java` (weekend flow), `ServerConfig` (CLI option) | unit test drives it with `FakeContext`; `SessionTest` covers flow changes |
| 4 | Prediction | `netclient/.../race/RacePredictor`, `SnapshotBuffer` | `RacePredictorTest`: zero correction with no loss; replay matches the server |
| 5 | Bot | `netclient/.../bot/RaceBotBrain`, `RaceDriver` | `:netclient:runBot` bots complete a championship headless |
| 6 | Client | `core/.../games/race/RaceView`, `BroadcastHud`, `RaceScene3D`; screens if the flow changes | playable with keyboard; HUD readable at 960 × 540 |
| 7 | Docs | `docs/04-RACE-WEEKEND.md`, `docs/race/race-netcode.md`, `docs/03-PROTOCOL.md`, `docs/05-CLIENT-UX.md`, `docs/STATUS.md` Decisions | spec matches the code |

## Rules that apply to every feature
- **Determinism hash.** `CarSimTest.matchesKnownHash` pins the sim. If your change alters existing
  behaviour (constants, step order), it is a breaking change: make it opt-in per track/mode, or update
  the hash on purpose and record why in `docs/STATUS.md`. Never "fix" the constant to silence a failure.
- **Same sim on both sides.** Anything the server's `CarSim.step` reads must also reach the client
  predictor (own-car snapshot flags, track data, mode flags), or reconciliation will correct every tick.
- **The part byte** leads every channel 2/3 payload; check it on receive. New wire fields go at the end
  of a message or into a new event code; never reuse a retired code (0x12, 0x20–0x24, 0x26).
- **Server decides.** The client never sends results, lap times or positions. It sends buttons.
- **Validate inputs** on the server (phase, part, range); count invalid ones, never throw.
- **Disconnected drivers** must not block a session: their car gets zero input and the part still ends
  on its clock or `maxDurationTicks`.
- **Bandwidth.** If you add per-car snapshot fields, measure bytes per snapshot (netgraph, F4 panel)
  and keep datagrams ≤ 1200 bytes; update `docs/03-PROTOCOL.md` §10.
- The client view never decides outcomes. It animates what the server said.
