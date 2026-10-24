# Lane: sim (E-GAME-2, E-GAME-3, E-GAME-4, E-GAME-6, E-GAME-5, E-GAME-7)

Branch `lane-sim` (worktree), based on `evogen-racing` at `a3f66f5`. The merger copies these lines
into `docs/STATUS.md` (this lane does not edit it).

## Done
- [x] E-GAME-2 Slipstream

## Log
- 2026-10-24 E-GAME-2: `Slipstream` (integer wake box: ≤ 90 px behind along the leader's heading,
  ≤ 14 px to the side, headings within ±8°, top speed × 1.06, stacks with DRS); new
  `CarSim.step(..., drsAllowed, towFactor)` overload, old overloads unchanged (hash unchanged);
  `RaceGame` decides every car's tow from start-of-tick positions; `RacePredictor` predicts it from
  the remotes the caller sees, dead-reckoned `leadTicks` ahead, stores the tow per pending input for
  replays; `RaceView`/`RaceBotBrain` feed it; bots log max correction and towed ticks per part.
  `SlipstreamTest` 8 tests; measured tow corrections below.

## Decisions
- E-GAME-2: "within 90 px behind and ±8° of its heading" = a wake box 0 < d ≤ 90 px along the
  leader's heading, |side| ≤ 14 px (a car is 15 px wide), and the follower's heading within ±8°.
  Tow works in qualifying too (ghost cars still tow). Finished cars neither give nor take tow.
- E-GAME-2: the predictor dead-reckons the remotes it is given `leadTicks` ahead (view:
  `interpDelay + pendingCount()`, bots: `pendingCount()`), because without it the remote it sees is
  ~7 ticks (≈ 40 px) behind where the server has it and the tow is almost never predicted (unit test:
  40 px of total correction vs 0 px with dead reckoning).
- E-GAME-2: files outside the card: `RaceView` (feeds the predictor its remotes), `RaceBotBrain`
  (same, plus `summary()`), `BotClient` (one log line per part with the bot's corrections).

## Measurements
- E-GAME-2 unit (`RacePredictorTest.towPredictedFromDelayedRemotesNeedsOnlySmallCorrections`, Monza
  straight, follower 40 px behind, 4 ticks lag + 3 ticks interpolation): ignoring tow → 0.36 px
  correction on 112 snapshots (40.2 px total); predicting tow with dead reckoning → 0 px.

## Human checks
- E-GAME-2 🧑: follow a bot down a straight (Monza): the gap should close and the F3/F4 correction
  readout stays small (< 2 px) while towed.
