# Game 4 · King of the Hill — shared physics + lag compensation

**Status:** built (sim, codec, server, lag compensation, predictor, bot, 3D view, tests).

**Networking concept:** deterministic shared collision on the server, and **lag compensation** —
the server rewinds world history to adjudicate a dash shove against what the shover actually saw.

## 1. Rules
- Circular arena, centre (480, 260), radius 230 px. A disc whose centre leaves the arena falls:
  it is gone for 1 s (30 ticks), loses 3 points, then respawns on the spawn circle (radius 170 px)
  at an angle the server picks at random when it fell.
- A glowing hill zone at the centre; its radius shrinks linearly from 120 px to 50 px over the 60 s round.
- Each tick, a player alone inside the zone (centre within the radius) scores 1 point; contested = nobody scores.
- Movement: W/A/S/D thrust (8 directions, diagonals normalised). **Space = dash**: velocity set to
  12 px/tick along the held direction for 6 ticks (no friction meanwhile); cooldown 60 ticks.
  No direction held = no dash. A dashing player who touches another shoves them (+6 px/tick).
- 3 s countdown (discs frozen), 60 s round, 2 s "TIME!" (frozen). Placement by points; ties share.
  `maxDurationTicks = countdown + 1800 + 60 + 30`.

## 2. Shared sim (`common/game/hill/ArenaSim`, `DiscState`)
Integer / Q16.16. Per disc: `x, y, vx, vy, dashCooldown, dashTicksLeft, respawnTicks, spawnAngle, score`.
Constants: radius 18 px, thrust 0.55 px/tick² (only added while speed < 6 px/tick), friction 0.12
(terminal ≈ 4.0 px/tick), hard speed cap 16 px/tick, dash 12 px/tick × 6 ticks.
- `stepPlayer(disc, buttons, frozen)` → STEP_DASHED / STEP_FELL / STEP_RESPAWNED bits. Thrust,
  friction, dash, integrate, fall check, respawn countdown. **Prediction uses only this.**
- `resolveCollisions(discs[])` (server only, never predicted): pairs i<j in seat order; overlapping
  discs are pushed apart equally along the normal (integer `ArenaSim.isqrt`), and swap the normal
  velocity components if closing. Respawning discs do not collide.
- `applyShove(victim, shoverPos, judgedVictimPos)`: +6 px/tick along that normal (server only).
- `zoneRadius(elapsed)`, `inZone(disc, r)`.

## 3. Lag compensation (`server/replay/WorldHistory`)
Ring of 32 ticks of every disc position (respawning = absent). When S's dash starts, the server
fixes `rewind = round((rtt(S) + interpDelay) / tick)` (interpDelay = 3 ticks, clamp 0..15) for the
whole dash. **Decision:** full RTT, not RTT/2: the client's server-clock estimate already lags one
one-way delay, and the input needs another one-way delay to arrive. Each tick of the dash, S's
*current* position is tested against each victim's position at `T − rewind`; on overlap the shove
is applied to the victim's present velocity (once per victim per dash), logged
(`hill: shove S -> V rewind N ticks`) and broadcast. The round-over log line gives count, average and
max rewind. Trade-off: the victim can be shoved from a position they had already left (up to
~rewind ticks ago); in exchange a hit on the shover's screen is a hit.

Measured: localhost with bots, 110 shoves in a round, rewind 3 ticks; GUI client (RTT 15–26 ms)
rewind 3–4 ticks (73 shoves in one round: 25 at 3, 48 at 4).

## 4. Messages
- INPUT_CMD: Neon Race's format (`RaceCodec.writeInput/readInput`), `Buttons`: THROTTLE=up,
  BRAKE=down, LEFT, RIGHT, ACTION=dash. Server masks to 0x1F, ignores and counts malformed input.
- SNAPSHOT body (always full, quantised, per viewer; `baselineTick = −1`):
  `baselineTick i32, phase u8 (0 countdown, 1 running, 2 done), ticksLeft u16, lastProcessedInput u16,
  zoneRadius u16 (1/8 px), own: x i32, y i32, vx i32, vy i32, dashCooldown u8, dashTicksLeft u8,
  respawnTicks u8, spawnAngle u8, score i16, flags u8;
  count u8, {id u8, qx i16, qy i16 (1/8 px), qvx i16, qvy i16 (1/256 px/tick), score i16, flags u8}[count]`
  (flags bit0 dashing, bit1 respawning). 88 bytes on the wire with 4 players (12 header + 76).
  Reconnect needs nothing special: the next snapshot is full.
- EVENT 1 SHOVE: `shoverId u8, victimId u8, rewindTicks u8, histX i16, histY i16` (judged victim
  position, 1/8 px; for the hit flash and the F4 rewind ghost).

## 5. Client
`netclient/hill/DiscPredictor` (RacePredictor's pattern with `ArenaSim.stepPlayer`; inputs stepped
frozen outside the running phase are replayed frozen). Remote discs go through Neon Race's
`SnapshotBuffer` via `RemoteDiscs.toCars` (qx/qy, qh = direction of travel, qs = speed, flags), so
interpolation (100 ms, `[`/`]` to change) and dead reckoning are reused unchanged. Collisions are not
predicted, so contact shows as a correction.

Visuals (`core/games/hill/HillView`, `HillScene3D`): raised platform with a hex-tile floor over a
dark pit, violet `#7B5CFF` neon rim; the zone is three stacked translucent gold discs (radial
gradient) with a glowing gold ring that pulses and shrinks smoothly; a gold point light and a
spinning trophy over it; Kenney mini-arena columns, banners and statues around the pit
(procedural fallback). Players are their Cube Pets riding glowing discs in their seat colour with a
halo (brighter for the current hill holder), facing their travel direction; white dash streak; white
ring flash + particles on SHOVE; spark + thud on my contact; fall (drop and shrink) and drop-in
respawn animation. Angled camera keeps the whole arena in view, drifting gently toward my disc.
HUD: timer, hill status (who holds it / contested / free, from authoritative score gains), name +
score tags over every pet, score chips, dash cooldown bar, 3-2-1-GO, "FELL OFF -3", winner banner.
Debug (F4, pink): server ghost of my disc with the last correction, **rewind ghost** (hollow pink
ring where the server judged the victim, labelled `rewind N t`) for 1 s per SHOVE, buffer-depth
bars, a panel with interp delay, pending inputs, correction, snapshot bytes, shoves and rewind.

## 6. Files
`common/.../game/hill/ArenaSim, DiscState, HillCodec` · `server/.../games/HillGame` ·
`server/.../replay/WorldHistory` · `netclient/.../hill/DiscPredictor, RemoteDiscs` ·
`netclient/.../bot/HillBotBrain` (heads for its preferred spot in the zone, coasts in, dashes at the
nearest rival in or near the zone if the dash keeps it on the arena, turns back from the rim) ·
`core/.../games/hill/HillView, HillScene3D` · `assets/models/hill/*` (Kenney Mini Arena, CC0).
Tests: `ArenaSimTest`, `HillCodecTest`, `HillGameTest`, `WorldHistoryTest`, `DiscPredictorTest`.

## 7. Acceptance
- [x] Shoves adjudicated against what the shover saw; rewind depth logged per hit.
- [x] Zone shrinks on schedule; scores come from the server (all clients show the same).
- [x] Prediction reused from Neon Race's pattern; interpolation reuses `SnapshotBuffer` unchanged.
