# Lane: sim (E-GAME-2, E-GAME-3, E-GAME-4, E-GAME-6, E-GAME-5, E-GAME-7)

Branch `lane-sim` (worktree), based on `evogen-racing` at `a3f66f5`. The merger copies these lines
into `docs/STATUS.md` (this lane does not edit it).

## Done
- [x] E-GAME-2 Slipstream
- [x] E-GAME-3 Better handling and drift

## Log
- 2026-10-24 E-GAME-2: `Slipstream` (integer wake box: ≤ 90 px behind along the leader's heading,
  ≤ 14 px to the side, headings within ±8°, top speed × 1.06, stacks with DRS); new
  `CarSim.step(..., drsAllowed, towFactor)` overload, old overloads unchanged (hash unchanged);
  `RaceGame` decides every car's tow from start-of-tick positions; `RacePredictor` predicts it from
  the remotes the caller sees, dead-reckoned `leadTicks` ahead, stores the tow per pending input for
  replays; `RaceView`/`RaceBotBrain` feed it; bots log max correction and towed ticks per part.
  `SlipstreamTest` 8 tests; measured tow corrections below.
- 2026-10-24 E-GAME-3: `CarState.lat` (sideways velocity, in hash/sameAs/copyFrom); `CarSim.slide`
  rotates the car-frame velocity by the turn and lets grip (0.2 px/tick² road, 0.15 grass, 1.0 arcade)
  cancel sideways velocity, the rest is a slide that scrubs 0.03 px/tick; the old `GRIP_TURN_K`
  steering clamp is gone. New `CarSimTest` hash 926218457613282211 + second-JVM determinism test,
  `HandlingTest` 8 tests, own-car extension `len u8, lat i32` after the remotes (only while sliding),
  bot turn-rate model updated, tyre squeal follows the slide.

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

- E-GAME-3: `CarSimTest.EXPECTED_HASH_600` 30097980775894341 → 926218457613282211 on purpose: `lat`
  joins the hash and every turn now rotates the velocity (`speed·cos Δ`), so every state differs.
- E-GAME-3: grip 0.2 px/tick² = exactly the limit of the old `GRIP_TURN_K` turn clamp, so the
  racing line (path curvature ≤ grip / speed) and the bot's corner-speed maths are unchanged; the
  difference is that the nose keeps turning and the car slides. `GRIP_TURN_K` kept for the bot.
- E-GAME-3: the predictor needs `lat`; it travels in a new own-car extension after the remote cars
  (`len u8` + fields), written only when non-zero, so non-sliding snapshots keep the old layout and
  sizes. E-GAME-4/7 append their own-car fields to the same extension. Merger: if NETSNAP also
  appends after the remotes, the extension must stay last (or move behind NETSNAP's block).
- E-GAME-3: files outside the card: `CarState`, `RaceCodec` (+ `RaceCodecTest`), `HandlingTest`
  (new), `RaceView` (tyre squeal follows the slide).

## Measurements
- E-GAME-2 live (`--calendar=all --quali-seconds=15`, 3 bots, loopback, no conditioner): all 9
  tracks, both parts, every bot finished every race; 1599 s for the weekend. Server car-ticks in a
  slipstream per race: Neon 154, Monza 2171, Spa 1688, Silverstone 528, Spielberg 3342, Hungaroring
  555, Barcelona 428, Melbourne 227, Austin 455. Bot max prediction correction per race 0.47–3.03 px
  (median ≈ 1.4 px; includes car-to-car contact, which is not predicted), steady state 0.00 px.
- E-GAME-2 unit (`RacePredictorTest.towPredictedFromDelayedRemotesNeedsOnlySmallCorrections`, Monza
  straight, follower 40 px behind, 4 ticks lag + 3 ticks interpolation): ignoring tow → 0.36 px
  correction on 112 snapshots (40.2 px total); predicting tow with dead reckoning → 0 px.

- E-GAME-3 `TracksTest` autopilot (with pedals) race time before → after, off-track ticks before → after:
  Neon 61.2 → 62.6 s, Monza 178.3 → 181.0, Spa 176.2 → 180.2 (10 → 0), Silverstone 179.3 → 182.7,
  Spielberg 173.2 → 174.5, Hungaroring 202.1 → 205.8 (24 → 0), Barcelona 224.8 → 229.1, Melbourne
  154.0 → 156.3 (59 → 0), Austin 165.9 → 170.5 (39 → 0): ≈ 1.5–2.5 % slower (turning now rotates
  the velocity), fewer trips onto the grass. Full throttle without braking on Monza: 2261 ticks off track.

## Human checks
- E-GAME-3 🧑: on Monza/Spa, enter a corner too fast: the nose turns in, the car slides wide with the
  tyre squeal; lifting or counter-steering catches it within half a second. Neon Loop must feel as
  before (it never slides).
- E-GAME-2 🧑: follow a bot down a straight (Monza): the gap should close and the F3/F4 correction
  readout stays small (< 2 px) while towed.
