# Game 4 · King of the Hill — shared physics + lag compensation (STRETCH)

**Status:** skeleton only in T13 (registered, runs as stub). Build it only if the 18 Oct cut-line
review is green and the experiments are under way.

**Networking concept:** deterministic shared collision on the server, and **lag compensation** —
the server rewinds world history to adjudicate a dash shove against what the shover actually saw.

## 1. Rules
- Circular arena, centre (480, 260), radius 230 px. Leaving the arena = respawn at a random edge
  point after 1 s (and lose 3 points).
- A glowing hill zone at the centre; its radius shrinks linearly from 120 px to 50 px over the 60 s
  round.
- Each tick, a player alone inside the zone scores 1 point (contested zone: nobody scores).
- Movement: W/A/S/D thrust (8 directions). **Space = dash**: an instant velocity burst along the
  current input direction; cooldown 60 ticks (2 s). A dashing player who touches another shoves
  them hard.
- 60 s round. Placement by points.

## 2. Shared sim (`common/game/hill/ArenaSim`)
Integer, deterministic, same style as `CarSim`. Per disc: `x, y, vx, vy` (Q16.16), `dashCooldown`,
`dashTicksLeft`, `score`, `respawnTicks`. Constants: radius 18 px, max speed 4 px/tick, thrust
0.35 px/tick², friction 0.12, dash speed 10 px/tick for 6 ticks.
- `stepPlayer(disc, buttons)`: thrust/friction/dash, integrate. **Prediction uses only this** (own disc).
- `resolveCollisions(discs[])` (server only, and clients do NOT predict it): for each pair overlapping
  (dist² < (2r)²), push apart equally along the normal (integer normalisation via an integer square
  root `Fixed.isqrt(long)`), exchange normal velocity components; if one disc is dashing, the other
  gets `+6 px/tick` along the normal (the shove).
- Iterate pairs in seat order (deterministic).

## 3. Lag compensation (`server/replay/WorldHistory`)
Ring of 32 ticks of all disc positions. When player S's dash starts at server tick T, compute
`rewind = round((rtt(S)/2 + interpDelay) / TICK)` ticks (clamp 0..15). Test contact between S's
current position and each victim's position at `T − rewind` from history. If they overlapped there,
apply the shove now. Log `rewind` ticks per hit (report figure). Document the trade-off: the victim
can be shoved from a position they had already left.

## 4. Messages
- INPUT_CMD: same as Neon Race (`Buttons`: THROTTLE=up, BRAKE=down, LEFT, RIGHT, ACTION=dash).
- SNAPSHOT body: `baselineTick i32, phase u8, ticksLeft u16, lastProcessedInput u16, zoneRadius u16,
  own: x i32, y i32, vx i32, vy i32, dashCooldown u8, score u16, flags u8;
  count u8, {id u8, [mask u8], qx i16, qy i16, qvx i16, qvy i16, score u16, flags u8}[count]`
  (flags bit0 dashing, bit1 respawning). Delta rules as Neon Race.
- EVENT 1 SHOVE: `shoverId u8, victimId u8, rewindTicks u8` (for the hit flash and the report).

## 5. Client
Reuse `RacePredictor`'s pattern as `DiscPredictor` (own disc, `ArenaSim.stepPlayer` only); remote
discs via the same `SnapshotBuffer` interpolation. Collisions are not predicted, so expect visible
corrections on contact — draw the server ghost to show it.

Visuals: arena floor dark disc with a hex-grid pattern, edge ring in violet `#7B5CFF`
(never pink — pink is reserved for diagnostics), zone a filled circle with radial gradient gold, pulsing, its ring shrinking smoothly;
discs = player colour circles with badge and glow; dash telegraph = short white streak; contact
flash = white ring burst. HUD: scores per player around the arena, timer.
Debug (F4): **rewind ghost** — on SHOVE, draw where the server *thought* the victim was (hollow pink
circle) for 1 s, labelled with `rewindTicks`.

## 6. Files (T13 creates the skeleton; real implementation later)
`common/.../game/hill/ArenaSim.java, HillCodec.java` · `server/.../games/HillGame.java` ·
`server/.../replay/WorldHistory.java` · `netclient/.../bot/HillBotBrain.java` (move toward zone,
dash at a nearby enemy) · `core/.../games/hill/HillView.java`.

## 7. Acceptance (if built)
- [ ] Shoves adjudicated against what the shover saw; rewind depth logged per hit.
- [ ] Zone shrinks on schedule; scores agree on all clients.
- [ ] Prediction reused from Neon Race (no forked code).
