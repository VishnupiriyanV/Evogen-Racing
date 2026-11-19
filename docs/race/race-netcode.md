# Race netcode — prediction, reconciliation, interpolation, delta snapshots

**Networking concept:** the client predicts its own car (zero perceived input lag), reconciles with
the authoritative server (snap + replay pending inputs), and draws other cars 100 ms in the past by
interpolating snapshots (dead-reckoning up to 250 ms, then freezing). Snapshots are per-viewer,
quantised and delta-encoded against the last snapshot the viewer acknowledged.

This is the most valuable piece of the project. It was built in Phase 1 (done). The same code runs
both parts of a race weekend (`docs/04-RACE-WEEKEND.md`): qualifying (§13) and the race.

## 1. Rules

- Up to 4 cars, `--laps` laps (default 3) of one of four circuits (§12); a 3D chase or TV camera.
- 4 checkpoint zones in order 1 → 2 → 3 → 0 (0 is the finish line). A lap counts when you reach
  zone 0 after zone 3. Missing a checkpoint means you must go back for it.
- Car-to-car contact is on in every part (§12 Collisions). **Qualifying** starts from the paddock (§13).
- Off track (beyond the neon edges) your top speed drops to 75 px/s.
- 3-second countdown with five start lights (inputs ignored), then race. When the first car finishes, the others have
  **20 s** to finish. Hard cap 150 s.
- Placement: finished cars by finish tick; unfinished by progress (checkpoints passed, then distance
  to next checkpoint). Equal → shared placement.

## 2. Shared simulation (`common`, reference code — copy, do not rewrite)

`docs/reference/common/game/race/`: `Buttons`, `Track`, `Tracks`, `CarState`, `CarSim`.
World: 960 × 540 px, **y-up**, heading 0 = east, counter-clockwise positive (binary angle u16).
Positions Q16.16 px, speed Q16.16 px/tick. One `CarSim.step` = one tick = one input.

| Constant | Value | Real units at 30 Hz |
|---|---|---|
| `MAX_SPEED` | 6 px/tick | 180 px/s |
| `OFFTRACK_MAX_SPEED` | 2.5 px/tick | 75 px/s |
| `REVERSE_MAX` | 2 px/tick | 60 px/s |
| `ACCEL` / `BRAKE` | 0.25 / 0.5 px/tick² | 0–max in 0.8 s |
| `TURN_RATE` | 728 / 65536 turn per tick | ≈ 120°/s at speed |
| Track half-width | 34 px | 68 px road |
| Lap length | ≈ 2090 px | autopilot: 3 laps in 34.5 s |

![track](../reference/track_preview.png) *(preview drawn in screen coordinates; the code uses y-up)*

## 3. Server (`RaceGame`)

Per seat: `CarState car`, `InputBuffer inputs`, `int lastProcessed = 0xFFFF`, `int lastButtons = 0`,
`int finishTick = -1`, `int baselineTick = -1` (newest acked snapshot tick for this viewer).
Game: `phase` (COUNTDOWN, RUNNING, FINISHING, DONE), `phaseTick`, `int startTick`,
`RemoteCar[64][4] history` + `int[64] historyTick` (ring by tick & 63).

**Input acceptance** (`onMessage` INPUT_CMD): for each `(seq, buttons)` in the packet, if
`Seq.isMoreRecent(seq, lastProcessed)` and not already buffered, store it. Buffer capacity 32;
when full, drop the oldest. Keep `buttons & 0x1F`.

**Input consumption** (once per seat per tick):
```
want = Seq.next(lastProcessed)
if buffer has want:            b = remove(want); lastProcessed = want
else if buffer not empty:      s = oldest seq in buffer (wrap-aware); b = remove(s); lastProcessed = s; stats.skipped++
else:                          b = lastButtons; stats.starved++          // repeat, lastProcessed unchanged
if !ctx.isConnected(seat):     b = 0
lastButtons = b
```

**tick(t):**
```
for each seat: b = consume(seat); CarSim.step(car, b, phase == COUNTDOWN, track)
               if car.finished && finishTick < 0: finishTick = t
COUNTDOWN: if t - phaseTick >= countdownTicks → RUNNING
RUNNING:   if any finishTick >= 0 → FINISHING (phaseTick = t)
FINISHING: if all finished || t - phaseTick >= 600 → DONE (phaseTick = t)
DONE:      complete after 60 more ticks (celebration)
store quantised RemoteCar for every seat into history[t & 63]; historyTick[t & 63] = t
```
`maxDurationTicks()` = 4500 (150 s) for a race. Snapshots are sent every tick for the whole part.

## 4. Snapshot body (`RaceCodec`, written after `part u8, serverTick u32`)

```
baselineTick i32        -1 = full snapshot; else the tick the remote deltas are relative to
phase u8                0 COUNTDOWN, 1 RUNNING, 2 FINISHING, 3 DONE
ticksLeft u16           countdown or finishing ticks left; in qualifying RUNNING, the session clock; else 0
lastProcessedInput u16  for THIS viewer
format u8               0 naive (floats), 1 quantised
-- own car, FULL precision, never delta (prediction needs the exact state):
x i32, y i32, heading u16, speed i32, lap u8, nextCp u8, flags u8 (bit0 finished)      = 17 bytes
-- remote cars (every other seat):
count u8
repeat count:
  playerId u8
  if baselineTick >= 0: mask u8            (bit0 x, bit1 y, bit2 heading, bit3 speed, bit4 lap, bit5 nextCp, bit6 flags)
  fields present (all of them when full):
    format 1: qx i16, qy i16, qh u8, qs i16, lap u8, nextCp u8, flags u8
    format 0: x f32 (px), y f32 (px), heading f32 (radians), speed f32 (px/tick), lap u8, nextCp u8, flags u8
```
Quantisation (`RemoteCar.fromState`): `qx = x >> 11` (px × 32, fits i16 for 0..960), `qy = y >> 11`,
`qh = heading >> 8`, `qs = speed >> 8`. Dequantise for drawing: `px = qx / 32f`,
`headingRad = qh * (2π / 256)`, `speedPx = qs / 256f`.

Server `writeSnapshotFor(v, tick, out)`:
```
mode = config.snapshotMode
useDelta = mode == DELTA && baselineTick[v] >= 0 && tick - baselineTick[v] <= 32
           && historyTick[baselineTick[v] & 63] == baselineTick[v]
out.putInt(useDelta ? baselineTick[v] : -1); phase; ticksLeft; lastProcessed[v]; format = (mode == NAIVE ? 0 : 1)
own car of v (17 bytes)
remotes: for each other seat r: cur = history[tick & 63][r]
    if useDelta: base = history[baselineTick[v] & 63][r]; mask = diff(cur, base); put id, mask, changed fields
    else:        put id, all fields (naive floats or quantised)
```
**Priority snapshots (E-NET-2, `SnapshotPriority`).** With `--priority=on` (default) the remotes are
chosen per viewer inside `--snapshot-budget` bytes per datagram (default 400, header included; the fixed
part is 45 B). Each tick each car's accumulator grows by its weight for this viewer — base 1, +4 within
600 px of track distance, +2 up to 480 px ahead, +4 for the car directly ahead/behind in the running
order — and cars are picked: the viewer's two nearest cars always, then any car not sent for 9 ticks
(every car at least once in any 10 ticks, even over budget), then by highest accumulator while their
size after delta encoding fits. Picked cars restart at 0. The server remembers which cars each viewer's
snapshot for tick t carried (`sentMask`, ring of 64); in a delta a car that was **not** in the baseline
snapshot is written in full (mask = all), so the client never needs a value it does not have. The remote
count may be less than the number of cars; the client stores only the cars a snapshot carried, and
`SnapshotBuffer` interpolates each car between its own samples. A car that arrives every k ticks may
dead-reckon for k + 1 ticks (at least 7.5, at most 12) before it freezes. `--priority=off` sends every car.

Set header FLAGS.DELTA when `useDelta` (pass a flag to `sendUnreliable`, or leave it — optional).
`onSnapshotAcked(v, tick)`: if `tick > baselineTick[v]` then `baselineTick[v] = tick`.
On reconnect: `baselineTick[v] = -1`.

Client decoding (`RaceCodec.read`) returns a `RaceSnapshot` record:
`serverTick, baselineTick, phase, ticksLeft, lastProcessed, CarState own, RemoteCar[] remotes`.
For deltas, start each remote from the stored decoded snapshot at `baselineTick` and overwrite the
masked fields. **Decode and store every snapshot, even stale ones** (the server may pick any acked
tick as a baseline). Missing baseline → discard + `undecodable++`.

## 5. Input message (`RaceCodec.writeInput`)

`INPUT_CMD` body after the part byte (`WeekendPart.code`): `count u8 (1..8)`, then `{inputSeq u16, buttons u8}` newest
first — the newest N pending inputs, N = `--input-redundancy` (default 3, `RaceCodec.DEFAULT_INPUT_REDUNDANCY`;
the server accepts up to `RaceCodec.MAX_INPUTS` = 8). Redundancy recovers a lost packet with zero added
latency for 3 bytes per extra input; an input is only skipped when every packet carrying it is lost.
The server logs `input stats <s> s: id=skipped/starved ...` per player every 10 s and when a part ends
(E-NET-3; measured table in `docs/STATUS.md` → Measurements).

## 6. Client prediction (`RacePredictor`, `netclient`)

```java
public final class RacePredictor {
    final Track track; final CarState predicted = new CarState(), previous = new CarState();
    final int[] pendSeq = new int[256], pendButtons = new int[256]; int pendStart, pendCount;
    int nextSeq = 0;
    public float lastCorrectionPx, maxCorrectionPx;

    public RacePredictor(Track t, int seat) { predicted.reset(t, seat); previous.copyFrom(predicted); }

    /** Once per 30 Hz tick. allowed=false during countdown → send zeros. Returns the seq used. */
    public int predict(int buttons, boolean allowed) {
        int b = allowed ? buttons : 0;
        int seq = nextSeq; nextSeq = Seq.next(nextSeq);
        push(seq, b);                                   // drop oldest if 256 pending
        previous.copyFrom(predicted);
        CarSim.step(predicted, b, false, track);
        return seq;
    }

    /** On each NEW snapshot (serverTick greater than the last applied). */
    public void reconcile(CarState authoritative, int lastProcessed) {
        while (pendCount > 0 && !Seq.isMoreRecent(pendSeq[pendStart], lastProcessed)) popFront();
        int bx = predicted.x, by = predicted.y;
        predicted.copyFrom(authoritative);
        for (int i = 0; i < pendCount; i++) CarSim.step(predicted, pendButtons[(pendStart + i) & 255], false, track);
        float dx = (predicted.x - bx) / 65536f, dy = (predicted.y - by) / 65536f;
        lastCorrectionPx = (float) Math.sqrt(dx * dx + dy * dy);
        maxCorrectionPx = Math.max(maxCorrectionPx, lastCorrectionPx);
        // keep the render interpolation smooth: move 'previous' by the same correction
        previous.x += predicted.x - bx; previous.y += predicted.y - by;
    }

    /** Newest up to 3 pending (seq, buttons), newest first, for INPUT_CMD. */
    public int recentInputs(int[] seqOut, int[] buttonsOut) { ... }
}
```

Why the client steps with `frozen = false` during the countdown and still agrees with the server:
it sends zero buttons until it sees `phase == RUNNING`, and a stationary car with zero input does not
move — so the server's frozen steps and the client's zero-input steps produce identical states.

Own-car render pose = lerp(`previous`, `predicted`, `alpha`) with heading via shortest arc.

## 7. Remote cars: interpolation (`SnapshotBuffer`, `ServerClock`, `netclient`)

`ServerClock` (doubles allowed):
```
onSnapshot(serverTick, nowNs): sample = serverTick - nowNs / TICK_NS_D
    if (!init) { offset = sample; init = true }
    else if (Math.abs(sample - offset) > 10) offset = sample          // big jump: resync
    else offset += (sample - offset) * 0.05                            // smooth
estimateTick(nowNs) = nowNs / TICK_NS_D + offset
```

`SnapshotBuffer`: ring of 64 `(tick, RemoteCar[4])` (index by player id). Render time:
`renderTick = clock.estimateTick(now) - interpDelayTicks` (default 3 ticks = 100 ms; keys `[` and `]`
change it by 1 tick between 0 and 12, shown in netgraph — needed for experiment 2).

`sample(playerId, renderTick)`:
```
a = newest stored tick <= renderTick that has this player; b = oldest stored tick > renderTick
if a and b:  t = (renderTick - a) / (b - a); pos = lerp; heading = a.h + wrap8(b.h - a.h) * t; mode = INTERPOLATING
elif a:      dt = renderTick - a (ticks); dtc = min(dt, 7.5)       // 7.5 ticks = 250 ms
             pos = a.pos + dir(a.h) * a.speed * dtc; mode = dt <= 7.5 ? EXTRAPOLATING : FROZEN
else:        use the oldest stored; mode = INTERPOLATING
wrap8(d) = ((d + 128) & 255) - 128
```
Also expose `bufferDepth(playerId, renderTick)` = number of stored ticks > renderTick (netgraph and
F4 bars).

## 8. Client view (`RaceView`)

**fixedTick()** (30 Hz): read keys (W/↑ throttle, SPACE/S/↓ brake, A/← left, D/→ right, E/Shift DRS);
`allowed = latestPhase == RUNNING || latestPhase == FINISHING`;
`predictor.predict(buttons, allowed)`; build INPUT_CMD from `recentInputs`; `session.sendInput(...)`;
if CSV capture is on, write a row (docs/08 §CSV).

**onMessage(SNAPSHOT)**: decode → store in `SnapshotBuffer`; `clock.onSnapshot`; if
`serverTick > lastAppliedTick`: `predictor.reconcile(snapshot.own, snapshot.lastProcessed)`,
update phase / ticksLeft / laps.

**Engine and tyre sound.** `updateEngineSound` keeps two looping sounds (`Sfx.ENGINE`, `Sfx.TYRE`,
`Audio.loop/shapeLoop`). The engine's pitch follows the predicted speed (0.6 + 1.25 × speed / MAX_SPEED,
smoothed); the tyre loop fades in when steering or off track above 55 % of top speed. Both stop in
`dispose()`. Missing files mean silence, as for every sound.

**Drawing.** The original 2D layer plan below is kept for reference; Phase 1 replaced it with the 3D
night circuit, cars and broadcast HUD described in §12. The F4 debug content is unchanged.

**Original 2D layers (superseded):**

| Layer | What |
|---|---|
| 0 background | fill `#07060D`; grid lines every 40 px `#1A1530` α 0.6; vignette sprite |
| 1 track (cache in a `FrameBuffer` at `begin()`) | road drawn as a thick rounded polyline: for each segment `shapes.rectLine(a, b, width)` + `shapes.circle` at every joint. Pass 1 additive cyan `#3CF2FF`: width 68+28 α 0.06, 68+14 α 0.12, 68+5 α 0.9. Pass 2 normal: asphalt `#191628` width 68. Pass 3: centre dashes white α 0.12 (10 px dash, 14 px gap). Finish line: checker strip 8 px squares across the road at x = 320. Checkpoint 1–3: small glowing posts at both road edges. |
| 2 remote cars | interpolated pose; car body + glow + trail; dashed outline when EXTRAPOLATING/FROZEN (F4 only) |
| 3 local car | predicted pose (lerp with alpha); slightly larger glow; next checkpoint zone pulses yellow `#FFD34E` (ring r 44, α 0.25–0.5) |
| 4 effects | trails (last 18 render positions per car, additive line strips in player colour, α and width fade); dust particles when off-track; confetti at finish |
| 5 HUD | top band y 500–540 dark panel α 0.6: left "LAP 2/3" (`RACE_24`), centre race time `m:ss.cc`, right "POS 1/4". Countdown: centre "3", "2", "1", "GO!" in `RACE_96`, colours coral/amber/green, scale 1.6 → 1.0 (`swingOut`) each second, beep sounds. Finish: banner "FINISHED · 2ND" slides in. Player chips (bottom-left): 4 chips with badge, lap or "FIN". |
| 7 debug (F4) | own car server ghost: hollow pink rectangle at the last authoritative own pose + pink line to the predicted pose + label "Δ 1.8 px"; per remote car a 4-cell bar above it showing `bufferDepth`; text block: interp delay ms, pending inputs, last/max correction px, starved/skipped counts (server stats are not visible to the client — show only client-side numbers) |

**Car drawing (`CarRenderer`):** body = rotated rounded rectangle 28 × 15 px in player colour (two
`shapes.rect` with rotation + circles at the four corners is fine), darker windshield rect at the
front third, two white headlight dots, shape badge (6 px, dark) on the roof. Underneath: glow sprite
(`TextureFactory.glow(64)`) 70 × 50 px, additive, player colour α 0.55. Brake lights red when the
car's speed dropped since last frame.

## 9. Bot (`RaceBotBrain`)

Uses its own `RacePredictor` exactly like a human client, and the autopilot from `CarSimTest`:
target the next centreline point; switch target within 45 px; steer if heading error > 0.06 rad;
throttle when |error| < 0.9 rad or speed < 3 px/tick, else brake. Add per-bot personality: a random
target offset of ±10 px and a 0–6 tick reaction delay so bots do not drive in a perfect line.

**Traffic (2026-11-19, `RaceDriver`).** Other cars come in as x, y, heading, speed from the newest snapshot and are
moved on by `predictor.pendingCount()` ticks first, because my predicted car is that far ahead of the snapshot (before,
bots steered at where cars *were*, about one round trip behind, and drove into them). A car ahead in my corridor caps the
target speed (gap 46 px, so a bot follows instead of ramming); a blocker makes the bot try the freer side only if that
side has 22 px clear; a car alongside (within 36 px along) limits how far the bot may move toward it (26 px between
centres); the lane eases at most 0.03 of the half-width per tick; steering has a dead band with memory. Offline check
(`BotRacingTest`: one human who ignores everyone plus five bots that see the others 6 ticks late, 12 races): touches
with the human 857 → 85, bot-bot 4063 → 299, mean finish 99.7 s → 100.1 s.

**Steering (2026-11-19).** A steering tick turns the nose 4°, so every correction is a visible twitch and bots looked
like they wiggled. The driver now knows its reaction delay (`setDelay`, the brain's delay line) and judges the heading
error after the decisions still in flight, and it turns on at 2 steps of error and off at 1. A lone bot: steering
changes per second 4.3–7.3 → 2.9–3.7 (`BotRacingTest.aLoneBotDoesNotWiggle`), lap time +1 %.

## 10. Tests

- `CarSimTest` (reference): determinism, fixed hash, exact replay, frozen car, autopilot finishes.
- `RaceCodecTest`: full and delta round trips; a remote car with only x changed costs id + mask +
  2 bytes; own car is bit-exact; naive mode decodes to within quantisation error.
- `RacePredictorTest`: with a simulated server applying the same inputs N ticks later, every
  `reconcile` yields `lastCorrectionPx == 0`; with a lost input (server repeats previous buttons), the
  correction is small and the predictor converges.
- `SnapshotBufferTest`: interpolation midpoint; heading wraps across 255→0 the short way;
  extrapolation stops at 7.5 ticks (FROZEN).
- `RaceGameTest`: 4 seats with scripted autopilot inputs finish 3 laps; placements match finish
  order; `isComplete` after DONE + 60 ticks; time cap ends the race; every completed lap is broadcast as
  EV_LAP; qualifying ends on the clock, nobody finishes, placements follow best laps; events carry the
  part code.

## 11. Acceptance (from the milestones)

- [ ] At 150 ms injected latency the local car reacts on the same frame as the key press.
- [ ] Steady-state correction < 2 px (F4 readout; CSV `max_corr_px`).
- [ ] A remote car delta costs ≤ 10 bytes per tick.
- [ ] Four-car race: identical finish order on all four clients.
- [ ] Remote cars smooth at 5 % loss and 30 ms jitter; a 2 s blackout recovers without a rubber-band
      (full-snapshot fallback).
- [ ] Interpolation delay adjustable at runtime (`[` / `]`).

## 12. Additions (2026-10-14, requested during development)

These extend the spec above; everything else is unchanged.

- **Tracks.** `Tracks.ALL` = Neon Loop (id 0, 960 × 540, the reference track) plus eight real
  circuits built by `tools/import_track.py` from TUMFTM centrelines (longest side 3400 px, half-width 36):
  Monza (1), Spa (2), Silverstone (3), Spielberg (4), Hungaroring (5), Barcelona (6), Melbourne (7),
  Austin (8). Which tracks run, in which order, is the championship calendar
  (`--calendar=monza,spa,…`, default `monza,spa,silverstone`; `--track` is an alias).
  `TracksTest` checks every layout (no shortcuts between road segments, start slots and checkpoints on
  the road, autopilot finishes 3 laps under the 150 s cap).
- **World size.** `Track` carries `worldW/worldH`; `CarSim` clamps to them. For the Neon Loop they are
  960 × 540, so `CarSimTest.matchesKnownHash` is unchanged.
- **EVENT 1 TRACK** (CH_TURN, all, and again to a reconnecting player): `part u8, 1, trackId u8, laps u8`.
  Clients and bots start predicting only after it arrives.
- **Quantisation.** Remote positions are 1/8 px (`qx = x >> 13`) so an i16 covers 4095 px. Sizes on the
  wire are unchanged.
- **Collisions.** After all cars step (not during the countdown), `CarCollisions.resolve` treats each
  racing car as three circles (r 6 px, 9 px apart: 30 × 12 px). Overlapping pairs are pushed apart
  equally and **bump**: they swap the part of their velocity along the contact normal (equal masses,
  restitution 1/4) and keep 127/128 of the rest. Side by side that is a sideways nudge (a slide the
  tyres catch) with forward speed kept; nose to tail the car behind gives speed to the one ahead.
  (Until 2026-10-27 both cars lost 1/16 of their speed per tick of contact at any angle and kept their
  sideways velocity, so wheel-to-wheel cars bled speed and bounced off each other every tick.)
  Finished cars are ghosts. Integer-only, fixed pair order, so deterministic. The client predicts
  contact (E-NET-6); cars within 60–120 px of mine are drawn at the predictor's present-tick copy, and
  corrections (mine and those copies') are eased out at rate 10/s instead of snapping (a jump over
  40 px snaps). Sparks only on a predicted contact. (2026-10-31) The remote copies carry on straight from a
  snapshot a round trip old, so near a car their spot is off by p95 13 px, max 60 on the wifi preset
  (measured per tick against the snapshot of that tick, bot log "near-car present error"): many predicted
  contacts never happen. My predicted car therefore takes **half** of a predicted contact's push and speed
  change (`RacePredictor.OWN_CONTACT_NUM/DEN`); the rest of a real bump arrives with the reconcile, eased.
  The copies take the full push so drawn cars do not overlap, and the view pushes a drawn remote off my drawn
  car if their eased offsets still overlap. A finished car's copy keeps moving (it coasts on the server) but
  stays out of the contact set. Extrapolating the last turn rate, or a guess of the pressed keys, was
  measured offline (Monza and Spa, keyboard-like drivers, leads 4/8/12 ticks) and does not shrink the tail
  (p95 22–45 px at 8–12 ticks) — future inputs are what is unknown — so remote copies stay straight.
- **Camera.** On tracks larger than the screen the camera follows the local car with a short
  look-ahead (clamped to the world) and a minimap shows the whole circuit.
- **Night-race presentation (client only, 2026-10-14).** `RaceScene3D` builds the circuit from
  `CircuitGeometry` (Catmull-Rom render path, normals, lap distance, signed corner radius) and
  `TrackDressing`: procedural tiled grass, textured asphalt (UVs along the lap), white edge lines,
  red/white kerbs where the radius is under 14 world units (both sides), gravel traps outside corners
  under 9 units, and a low concrete barrier with a cyan LED strip (the neon identity) that is
  dropped wherever it would cross other road or fold inside a tight bend. Nine floodlight towers cast
  additive light pools. All textures are generated (`RaceTextures`), so no asset is needed.
- **Car lights.** Rear brake light + wing strip glow red when braking: my car from the current input,
  other cars when their snapshot speed drops by more than 90/256 px per tick per tick (shown after the
  interpolation delay). A green bar on the rear wing when DRS is open. E or Shift sends `ACTION` (DRS); SPACE, S and Down brake.
- **Broadcast HUD.** Five start lights replace 3-2-1-GO (one more per countdown step, all lit 0.5 s
  before the start, all out = go); a timing tower (position, team colour, three-letter code, gap to the
  leader = centreline distance / 180 px/s, LEADER / FIN / +n LAP) with an F1 lap counter (leader's
  lap); lower thirds (LAP n, FINAL LAP, FASTEST LAP name time, NAME FINISHES Pn); DRS indicator
  (grey / green outline AVAILABLE / filled green OPEN); telemetry (km/h = px/s x 1.75, throttle and
  brake bars); LIVE bug. Text refreshes 4 times a second (`RaceTiming`, `BroadcastHud`).
- **Cameras.** C toggles chase cam / TV cameras (fixed trackside positions every 14 units of lap,
  nearest to the followed car with 30 % hysteresis, FOV narrowed by distance, hard cuts). Spectators and
  drivers who have finished get TV cameras and follow the leading car still racing. During the
  countdown an overhead start-grid shot runs until 1 s before the start.

## 13. Qualifying mode

`new RaceGame(WeekendPart.QUALIFYING, trackId)`, started with `onStart(ctx, grid, countdownTicks,
durationTicks)` where `durationTicks = --quali-seconds × 30`.

- **Laps:** the track is copied with `QUALI_LAPS = 255`, so nobody finishes; `PART_START.laps` says 255.
- **Contact:** on, as in the race (it was off until 2026-10-27).
- **Paddock start:** the track is `withPaddock()`: start slots become garages on a tarmac strip
  beside the start straight (`Paddock`: from the road edge to the barrier line, two columns 18 px
  apart, rows 40 px apart, front slot 24 px before the line, sliding past the line on a short
  straight; a garage that would touch another where the road kinks moves back). The TRACK event's
  flags bit2 and the replay's `FLAG_PADDOCK` carry it, so clients, bots and replays build the same
  slots. `isOnTrack` counts the strip as tarmac only on that track.
- **Clock:** COUNTDOWN → RUNNING → DONE when `durationTicks` have passed in RUNNING (no FINISHING).
  While RUNNING, `ticksLeft` carries the remaining session time, which the HUD shows as `TIME m:ss`.
  `maxDurationTicks()` = countdown + duration + 60 + 30 ticks.
- **Lap timing (both parts):** a lap is timed from lights out (or the previous line crossing) to the
  next finish-line crossing, in ticks. Each completed lap is broadcast reliably on channel 2 as
  `EVENT 2 LAP: playerId u8, lap u8, lapTicks u16, bestTicks u16`; `bestLapTicks(id)` feeds `PART_END`.
- **DRS:** free in every DRS zone (no 1 s gap rule, no lap-2 rule); the HUD only shows AVAILABLE once
  the session is running.
- **Placements:** best lap ascending; drivers without a lap come after, by progress round the lap.
- **Client:** `RaceView` sorts the timing tower by best lap (`NO TIME` last), shows lower thirds for
  PERSONAL BEST and PROVISIONAL POLE, and CHEQUERED FLAG when the clock hits zero.

## 14. Slipstream (E-GAME-2)

- **Rule** (`Slipstream`, integer only). A car is *in the wake* of another when it is 0 < d ≤ 90 px
  behind it measured along the leader's heading, at most 14 px to either side of the leader's centre
  line, and its own heading is within ±8° (binary angle 1456) of the leader's. Finished cars neither
  give nor take a tow. In the wake the top speed is × 1.06 (`Slipstream.TOW = 69468`, Q16.16); it
  stacks with DRS (`DRS_MAX_SPEED × 1.06`). Off-track speed is unchanged.
- **Sim.** `CarSim.step(s, buttons, frozen, t, drsAllowed, towFactor)`; the older overloads pass
  `Slipstream.NONE` (exactly 1.0), so `CarSimTest`'s hash is unchanged.
- **Server.** `RaceGame.tick` decides every car's tow from the positions at the *start* of the tick
  (before anyone moves), then steps. Tow applies in both parts (in qualifying too). Nothing new goes on the wire.
- **Client prediction.** The predictor cannot know the server's tow, so it guesses it:
  `RacePredictor.setTowCars(...)` takes the other cars as the view sees them and dead-reckons them
  `leadTicks` ahead along their heading at their latest snapshot speed. `RaceView` passes its
  interpolated remotes with `leadTicks = interpDelay + pendingCount()` (what we see is that old);
  bots pass the newest snapshot's remotes with `leadTicks = pendingCount()`. Each pending input
  stores the tow it was predicted with and replays reuse it, so a wrong guess shows up as one
  correction and never as drift.
- **Measured** (`RacePredictorTest.towPredictedFromDelayedRemotesNeedsOnlySmallCorrections`, Monza
  straight, follower 40 px behind, 4 ticks lag + 3 ticks interpolation): ignoring the tow costs a
  0.36 px correction on 112 of 146 snapshots (40 px in total); predicting it with dead reckoning costs
  0 px. On track the guess is wrong only when the leader turns, brakes or the wake starts/ends between
  the seen pose and the server's — live numbers in `docs/lanes/sim.md` → Measurements.

## 15. Handling and drift (E-GAME-3)

- **State.** `CarState.lat` = sideways velocity (Q16.16 px/tick, + = to the car's left). `speed`
  stays the velocity along the nose. Position update:
  `x += (cos h · speed − sin h · lat) >> 16`, `y += (sin h · speed + cos h · lat) >> 16`.
- **Grip is a slip limit, not a steering clamp.** The nose always turns at `TURN_RATE` (scaled below
  `TURN_FULL_SPEED` as before; the old `GRIP_TURN_K` clamp is gone). Turning by Δ rotates the
  car-frame velocity by −Δ (`CarSim.slide`: `speed' = speed·cos Δ + lat·sin Δ`,
  `lat' = lat·cos Δ − speed·sin Δ`), then the tyres cancel up to `grip` of `lat` per tick:
  `GRIP` 0.2 px/tick² on the road, `OFFTRACK_GRIP` 0.15 on the grass, `ARCADE_GRIP` 1.0 on tracks
  without `gripLimited` (Neon Loop: a full-lock turn asks at most 0.42, so it never slides). Whatever
  is left is a slide: the car drifts with its nose into the corner and loses `SLIDE_SCRUB`
  0.03 px/tick per sliding tick. The path's curvature is limited to grip / speed, exactly the old
  clamp's racing line, so braking points and the bot's corner-speed maths are unchanged.
  Straightening (or counter-steering) lets grip catch the slide in a few ticks. Hitting the world
  edge stops the slide.
- **Determinism.** Integer only (`FixedTrig`), `lat` is in `hash()`/`sameAs()`/`copyFrom()`.
  `CarSimTest.EXPECTED_HASH_600` changed (every turn now rotates the velocity); a second JVM must
  produce the same hash on every track (`CarSimTest.sameHashesInASecondJvm`).
- **Wire.** The predictor needs `lat`, so the own car gains an extension after the remote cars
  (`03-PROTOCOL.md` §10): `len u8, lat i32`, written only while sliding.
- **Client.** The tyre loop also squeals in proportion to the slide.

## 16. Tyre wear and pit stops (E-GAME-4): cut

Removed on 2026-10-26 at the user's request: no tyre wear, pit lane or pit stops. The own-car extension
is `lat i32` only (`len` 4), `EVENT 1 TRACK` flags bit0 and `ReplayFile` rules bit1 are unused.

## 17. Custom tracks: file format, TRACK_DATA, editor (E-GAME-6)

- **File** `tracks/<name>.trk` (`TrackFile`, text, `#` comments): `name` (1–24 chars), `world W H`
  (≤ 4000), `halfwidth` (20–60, default 36), `laps` (default 3), `start x y` (the finish line,
  default point 0), `point x y` × 4–250 in driving order (y-up), optional `checkpoint x y` × ≥ 2 (in
  order after the line; default at ¼, ½, ¾ of the lap), optional `drs from to` (raw point indices;
  default the longest straight). `tracks/kidney.trk` is the shipped example.
- **Build** (`TrackFile.build`, integer only, identical on every machine): the points are smoothed
  like the imported circuits (`Tracks.smooth`, `gripLimited`), the checkpoints are snapped onto the
  smoothed centreline, grid slots 0–3 sit 30/70 px behind the line ±16 px and `Tracks.grid` extends
  them to 16, the start heading is found by scanning `FixedTrig`. `TracksTest`'s rules (no
  shortcuts, slots/checkpoints on the road, autopilot finishes, DRS) run on every file in
  `tracks/` as well as the built-ins.
- **Registry.** The server loads `--tracks-dir` (default `tracks`) before parsing the calendar, so
  `--calendar=kidney` works; custom ids start at `Tracks.FIRST_CUSTOM_ID` = 32 (built-ins keep 0–8;
  the same name keeps its id). A built-in name cannot be reused.
- **Wire.** `0x17 TRACK_DATA` (reliable, CH_SESSION): `trackId u8, name str8, worldW u16, worldH u16,
  halfWidth u8, laps u8, startX i16, startY i16, n u16, {x i16, y i16}[n], ncp u8, {x, y}[ncp],
  ndrs u8, {from u16, to u16}[ndrs]` — the file's raw data, ≤ 1102 bytes for 250 points so it fits
  one reliable message without fragmentation (more points need E-NET-10). Sent for every custom
  calendar track after SESSION_START (and in a reconnect catch-up), and by `RaceGame` before
  `EVENT 1 TRACK` (and again to a reconnecting driver). `ClientModel` registers it
  (`TrackFile.receive`). Because channels 1 and 2 are ordered separately, `RaceCodec.trackOf`
  returns null for an id that is not registered yet; `RaceView` and `RaceBotBrain` keep the TRACK
  event and retry every frame / tick until the data is there.
- **Editor** (`TrackEditorScreen`, menu → TRACK EDITOR): 2400 × 1500 world drawn top-down; click to
  add a point after the selected one or drag one, right click / Delete removes, +/- road width, N name,
  S saves `tracks/<name>.trk`, L loads the next file, T test-drives the built track with the real
  `CarSim` (W A S D). A hosted server (HOST on this machine) loads the same folder at start-up.

## 18. Weather (E-GAME-5, `--weather=dry|wet|random`)

- **Choice.** The server decides: `dry` (default), `wet`, or `random` = wet with 35 % chance per
  track from `SplittableRandom(seed × 31 + trackId)` (`ServerConfig.weatherFor`), so qualifying and
  the race of a round share it and a seed reproduces it.
- **Sim.** `Track.weather` (`DRY`/`WET`, `withWeather`). On a wet track `CarSim` multiplies the
  sideways grip by `WET_GRIP` = 0.70 and the traction (`ACCEL`) by `WET_TRACTION` = 0.65 (Q16.16). Braking and top speed are unchanged. The bot's corner speeds use the wet grip.
  Measured (`WetLapTimeTest`, RaceDriver alone, 2 laps): +4.9 % (Neon Loop) to +12.6 % (Austin),
  mean +8.9 % over the nine circuits.
- **Wire.** `PART_START` gains a trailing `weather u8` (0 dry, 1 wet), written only when wet so a
  dry message is unchanged; older messages decode as dry. The sim learns it from `EVENT 1 TRACK`
  flags bit1 (`RaceCodec.TRACK_WET`); `ReplayFile` rules bit2 for replays.
- **Client.** Wet tracks get a darker, bluer mood, a translucent blue-grey glaze over the road in
  `RaceScene3D` (the wet sheen), 160 screen-space rain streaks drawn before the HUD vignette, and
  the `Sfx.RAIN` loop (`sfx/rain.ogg`, generated filtered noise; silence if the file is missing).

## 19. Damage (E-GAME-12, `--damage=on`, default off)

The rule is a property of the track (`Track.damage`, TRACK flags bit3), like the weather, so every
copy of the sim agrees on it: server, predictor, replay and cheat check. It is on in races and sprints
only. `CarState.damage` is a percentage; `CarSim.hit` adds `impact × 8 %` per px/tick for impacts above
1 px/tick, from the speed into a barrier (`CarSim.barrier`) or the closing speed of two cars
(`CarCollisions.bump`, both cars). `CarSim.step` then takes up to 30 % off top speed and acceleration.
With the rule off `damage` stays 0, the sim takes the old path and the pinned hash is unchanged.

**Prediction.** A barrier hit depends only on my own car, so the predictor adds the same damage on the
same tick and reconciliation finds nothing to correct (`RacePredictorTest.barrierDamageIsPredictedExactly`).
Contact with another car is a guess on the client (§12), so the predictor never adds damage from it:
that damage arrives in the next snapshot's own-car extension (`damage u8`, sent only when non-zero) and
is replayed forward like any other state. Other cars' damage is one flag bit (at least 50 %), enough
for the view to make them smoke.
