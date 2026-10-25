# Lane: sim (E-GAME-2, E-GAME-3, E-GAME-4, E-GAME-6, E-GAME-5, E-GAME-7)

Branch `lane-sim` (worktree), based on `evogen-racing` at `a3f66f5`. The merger copies these lines
into `docs/STATUS.md` (this lane does not edit it).

## Done
- [x] E-GAME-2 Slipstream
- [x] E-GAME-3 Better handling and drift
- [x] E-GAME-4 Tyre wear and pit stops
- [x] E-GAME-6 Track loader and editor
- [x] E-GAME-5 Weather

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
- 2026-10-24 E-GAME-4: `--tyres=on` (races default 5 laps, time cap scaled by laps): `PitLane`
  builds an integer pit lane + box beside every start straight; `CarState.tyreWear` (u16) and
  `pitTicks`; `CarSim` wears tyres with distance and sliding, scales grip (−60 %) and traction
  (−50 %) by wear, 4 px/tick pit limit, 3 s stationary in the box = new tyres (all in the sim, so
  predicted); own-car extension now `lat, tyreWear u16, pitTicks`; `EVENT 1 TRACK` flags byte;
  `RaceGame` logs/counts stops; bots plan one stop at half distance; HUD tyre gauge; 3D pit lane.
  `TyresTest` 10, `TracksTest` pit-lane rules, `RaceGameTest` +2, `TyreStrategyTest` (1-stop beats
  0-stop by 13.0 s at the Hungaroring and 6.6 s at Monza over 5 laps).
- 2026-10-25 E-GAME-6: `TrackFile` (text `.trk` format, TRACK_DATA bytes, integer build: smoothing,
  snapped checkpoints, derived grid/heading/DRS), `Tracks` registry for custom ids ≥ 32 +
  `loadDirectory`, `--tracks-dir` (default `tracks`, loaded before the calendar), `0x17 TRACK_DATA`
  (CH_SESSION) sent after SESSION_START, on reconnect and by `RaceGame` before EVENT 1, clients
  register it in `ClientModel` and wait for it in `RaceView`/`RaceBotBrain`; `TrackEditorScreen`
  (place/drag/delete points, name, save/load, test-drive with CarSim) from the menu; example
  `tracks/kidney.trk`. `TrackFileTest` 8, `TracksTest` rules now also run on `tracks/*.trk`,
  `RaceGameTest.customTrackDataIsSentBeforeTheTrackEvent`; live: 3 bots finished qualifying + race on
  Kidney and the Neon Loop (`--calendar=kidney,neon`).
- 2026-10-25 E-GAME-5: `--weather=dry|wet|random` (random 35 % per track from the seed, shared by
  qualifying and race); `Track.weather`/`withWeather`; wet grip × 0.60 and traction × 0.65 in
  `CarSim`; `PART_START` trailing `weather u8` (only when wet), `EVENT 1 TRACK` flags bit1,
  `ReplayFile` rules bit1; bot corner speeds use wet grip; client: darker mood, road glaze in
  `RaceScene3D`, screen-space rain, `Sfx.RAIN` loop (generated `sfx/rain.ogg`, CC0). Tests:
  `WetLapTimeTest` (+8.9 % mean), `SessionCodecTest` +2, `RaceGameTest` +2, `BotInputAuditTest` wet replay.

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
- E-GAME-4: the pit-stop rule lives in `CarSim` (stand still 90 ticks in the box), not only in
  `RaceGame`, so the client predicts it exactly; `RaceGame` just logs and counts stops. A stop is
  driven, not forced: the car must stop in the box itself.
- E-GAME-4: `tyreWear` travels as u16 (card said u8) so the predictor's wear (and therefore its grip)
  is bit-exact with the server's; `pitTicks u8` too. Both in the own-car extension.
- E-GAME-4: the pit lane is generated from each track's centreline (`PitLane`), not hand-placed;
  it exists only on `track.withTyres()`, so with tyres off every track is byte-for-byte the old one.
  Qualifying wears tyres too (no forced stop; bots do not pit in qualifying).
- E-GAME-4: tuning to make a 1-stop pay over 5 laps: wear 12/tick at top speed, linear grip −60 % and
  traction −50 % at full wear, pit lane ≤ 400 px each way at 4 px/tick. `RaceGame.maxDurationTicks`
  scales with laps when a race is longer than the track's default (also for `--laps`).
- E-GAME-4: four pit stalls instead of one box, and cars in the pit lane are ghosts
  (`CarCollisions` skips them), because a 4-bot race with one box queued and the stationary car was
  pushed out by the next one (found by the tyres variant of `BotInputAuditTest`).
- E-GAME-4 / merge: `ReplayFile` has an optional trailing `rules u8` (bit0 tyres) and
  `ReplayFile.track()`; `ReplaySim` uses it, so replays and the cheat check re-simulate tyre races.
  `BotInputAuditTest.botsPitWithTyresOnAndTheReplayStillVerifies` (4 bots, Neon, 4 laps, all pit).
- E-GAME-4: `ServerConfig` gained a `tyres` record component (last) and `--tyres=on|off`; files
  outside the card: `PitLane` (new), `RaceDriver`/`RaceBotBrain` (pit strategy), `RaceScene3D`,
  `05-CLIENT-UX`, README/02-ARCHITECTURE option tables.
- E-GAME-6: TRACK_DATA carries the raw file data, not the built track; both sides run the same
  integer `TrackFile.build`, so the message stays ≤ 1102 bytes (250 points) and fits one reliable
  message — no E-NET-10 needed at this size. Larger tracks are rejected by the loader.
- E-GAME-6: custom ids start at 32 (room for more built-ins). The registry is a static map in
  `Tracks`, read only outside simulation steps. `RaceCodec.trackOf` returns null for an unknown id
  (was: silently the Neon Loop) because TRACK_DATA (channel 1) and EVENT 1 (channel 2) are not ordered
  with each other; the view and the bot retry until the data has arrived.
- E-GAME-6: checkpoints from the file are snapped onto the *smoothed* centreline (Catmull-Rom bulges
  up to ~70 px from the raw polyline on coarse layouts).
- E-GAME-6: files outside the card: `MsgType` (+ dissector name), `ClientModel`, `Session` (sends
  TRACK_DATA after SESSION_START / in catch-up), `ServerConfig`, `RaceCodec`, `RaceView`,
  `RaceBotBrain`, `MenuScreen` (button), `TrackFile`/`Tracks` tests.
- E-GAME-5: default weather is `dry` (not random) so existing runs and tests are unchanged; the
  server still chooses (`wet` or `random`). Not a protocol-version bump: the PART_START byte is
  appended only when wet and older decoders ignore trailing bytes; the sim reads the weather from
  the EVENT 1 TRACK flags (bit1), so the predictor and the replay use exactly the server's track.
- E-GAME-5: wet = grip × 0.60 and traction × 0.65, tuned with `WetLapTimeTest` to a mean of +8.9 %
  (card: ~8 %). Rain is drawn in screen space in `RaceView` and the wet shine is a translucent glaze
  in `RaceScene3D` (no new shader). `ServerConfig` gained a `weather` component (last).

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
- E-GAME-4 `TyreStrategyTest` (RaceDriver alone, 5 laps): Hungaroring 0-stop 404.2 s vs 1-stop
  391.2 s; Monza 282.6 s vs 276.0 s; the 0-stop car reaches 100 % wear.
- E-GAME-3 live (`--calendar=all --quali-seconds=15`, 3 bots, after the handling change): every bot
  finished all 9 races (27/27), 1593 s for the weekend; bot max correction per race 0.50–1.43 px
  (median 1.2 px), steady state 0.00 px.
- E-GAME-4 live (`--calendar=monza,hungaroring --tyres=on`, 5 laps, 3 bots, after the stall fix):
  Monza: all 3 pitted (one a lap late after missing the entry) and finished; Hungaroring: 2 of 3
  pitted and finished, the third finished outside the 20 s window. Tyres were 96–100 % worn at the
  stop (bots stop after 3 of 5 laps).
- E-GAME-6 live (`--calendar=kidney,neon --quali-seconds=15`, 3 bots): weekend in 200 s, every bot
  finished both races; Kidney race ≈ 98 s for 3 laps.
- E-GAME-5 `WetLapTimeTest` (2 laps, dry → wet): Neon 24.3 → 25.5 s (+4.9 %), Monza 104.0 → 111.1
  (+6.8 %), Spa 136.6 → 151.5 (+10.9 %), Silverstone 135.5 → 150.8 (+11.3 %), Spielberg 132.3 →
  139.5 (+5.5 %), Hungaroring 140.8 → 154.2 (+9.5 %), Barcelona 154.8 → 168.1 (+8.6 %), Melbourne
  116.9 → 128.2 (+9.7 %), Austin 119.6 → 134.7 (+12.6 %); mean +8.9 %.

## Human checks
- E-GAME-3 🧑: on Monza/Spa, enter a corner too fast: the nose turns in, the car slides wide with the
  tyre squeal; lifting or counter-steering catches it within half a second. Neon Loop must feel as
  before (it never slides).
- E-GAME-2 🧑: follow a bot down a straight (Monza): the gap should close and the F3/F4 correction
  readout stays small (< 2 px) while towed.
- E-GAME-4 🧑: `--tyres=on`: the pit lane and amber box are visible beside the start straight (check
  the LED barrier does not cut through it), the tyre gauge drains, driving into the box and waiting
  3 s shows PIT STOP and refills the gauge with no rubber-banding.
- E-GAME-6 🧑: menu → TRACK EDITOR: place ~12 points, T to test-drive, N to name it, S to save; host a
  game with `--calendar=<name>` (dedicated server, or restart so a hosted server reloads `tracks/`)
  and join from a second machine that does not have the file: the track appears and drives normally.
- E-GAME-5 🧑: `--weather=wet`: rain streaks, darker scene, glazed road and the rain loop; the car
  slides earlier in corners; check the glaze does not flicker at segment joints.
