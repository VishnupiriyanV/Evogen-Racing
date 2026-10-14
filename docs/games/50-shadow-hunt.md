# Game 5 · Shadow Hunt — interest management

**Status:** built (server, codec, shared sim, prediction, bots, 3D client).

**Networking concept:** server-side **line-of-sight filtering per viewer**. A hider appears in the
hunter's snapshot only if the hunter can see them. A wallhack is impossible by construction — the
data is not there — and bandwidth drops measurably.

## 1. Rules
- 1 hunter (seat chosen with `ctx.random()`), up to 3 hiders. Map 960 × 500 with 12 rectangular walls.
- Movement: W/S/A/D (or arrows) move north/south/west/east, 8 directions; the body turns toward
  the movement direction at most 22.5°/tick (`HuntSim.TURN_RATE`), so the hunter's light sweeps.
- Hunter: vision cone 70°, range 260 px, speed 4.0 px/tick (same as hiders). **Space = scan**: reveals every hider
  to the hunter for 30 ticks; cooldown 300 ticks (pressing during cooldown does nothing).
- Hiders: speed 4.0 px/tick; see the hunter only within 200 px with clear line of sight; always see
  each other (teammates, including ghosts).
- Hunter tags a hider by getting within 26 px (centre to centre) → the hider is out and becomes a
  **ghost**: it floats through walls (still clamped to the map), cannot be tagged again, and keeps
  the hider visibility rules.
- 90 s round (2700 ticks) after the 90-tick countdown; the round also ends when no hider is left.
  Then 60 ticks of DONE before `isComplete()`.
- Placement: all hiders tagged → hunter 1st. Otherwise surviving hiders share 1st, the hunter is
  next; tagged hiders follow in reverse tag order (tagged later = better; same tick = tie).
- A disconnected seat feeds no input (stands still); the game never waits for it.

## 2. Map (`common/game/hunt/HuntMap`)
Walls as integer AABBs `{x, y, w, h}` (px, y-up):
```
{120,380,200,24} {120,120,24,200} {640,380,200,24} {816,120,24,200} {360,250,240,24}
{460,120,24,110} {460,300,24,110} {240,60,160,24} {560,60,160,24} {240,440,160,24}
{560,440,160,24} {60,250,90,24}
```
Spawns: hunter (480, 40) facing north; hiders (80, 460), (880, 460), (880, 40).

## 3. Simulation and visibility (`common/game/hunt`, integer only)
- `HuntState`: x, y in Q16.16 px, heading (binary angle), ghost flag.
- `HuntSim.step(state, buttons, hunter, frozen)`: velocity = speed × (cos, sin) of the 8-way
  direction via `FixedTrig`; move x then resolve against walls, move y then resolve (players are
  20 × 20 px squares, `RADIUS = 10`); clamp to the map. Ghosts skip wall resolution. Deterministic
  (hash test), shared by the server and client prediction.
- `Visibility.hunterSees` / `hiderSees` / `clear` (unchanged, unit-tested): squared range, dot
  product against cos 35° in Q16.16, and segment–rectangle tests with integer orientation.
  Tested from pixel centres (`x >> 16`). The scan overrides cone and LOS while active.

## 4. Messages
| Msg | Body (after gameId u8) |
|---|---|
| INPUT_CMD (C→S) | shared realtime format `count u8, {seq u16, buttons u8}[count]` newest first (`RaceCodec.writeInput/readInput`); buttons = `Buttons` bits: THROTTLE=W, BRAKE=S, LEFT=A, RIGHT=D, ACTION=Space (scan) |
| SNAPSHOT (S→C, per viewer) | `serverTick u32, baselineTick i32 (always -1), phase u8 (0 countdown, 1 running, 2 done), ticksLeft u16, lastProcessedInput u16, role u8 (0 hunter, 1 hider), hunterId u8, scanCooldown u16, scanTicks u8, aliveMask u8 (bit per player id), own x i32 y i32 (Q16.16) heading u16 ownFlags u8 (bit0 ghost), count u8, {id u8, qx i16, qy i16 (1/8 px), qh u8 (1/256 turn), flags u8 (bit0 hunter, bit1 ghost, bit2 scanned)}[count]` |
| EVENT 1 TAGGED (S→all) | `hunterId u8, hiderId u8` |

Fixed part 31 B + 7 B per entity (+ 12 B packet header + 1 B gameId on the wire). Snapshots are
always full (entities come and go, so there is no stable baseline); a reconnecting player is
caught up by the next snapshot (its stale inputs are dropped).

## 5. Per-viewer snapshots (`server/.../games/HuntGame.visibleTo`)
- Hunter: a hider is written only if `hunterSees(hunter, hider)` or a scan is active (then
  flagged SCANNED).
- Hider (alive or ghost): every teammate; the hunter only if `hiderSees(me, hunter)`.
- `--hunt-no-filter` (ServerConfig): everyone to everyone, for the bandwidth comparison.
- `scanCooldown`/`scanTicks` go to everyone (the scan is a visible pulse, no secret); `aliveMask` is
  public because TAGGED is broadcast.

## 6. Client (`core/.../games/hunt`, `netclient/.../hunt`)
- `HuntPredictor`: predicts my own movement with `HuntSim` and replays unacknowledged inputs on
  each snapshot (same scheme as Neon Race). `HuntSnapshots`: 64-tick ring; others are drawn
  3 ticks (100 ms) in the past, interpolated only between consecutive snapshots that both contain
  them; a player missing at render time is out of sight and fades out where last seen (fade in
  0.17 s, out 0.33 s).
- 3D (`HuntScene3D`): night graveyard — walls are stone boxes clad with Kenney graveyard-kit wall
  tiles and columns, an iron fence around the map, pines and crypts outside, gravestones/pumpkins
  along the walls, three lanterns with warm point lights. Players are Cube Pets on seat rings; the
  hunter is 15 % larger and carries a flashlight. `LightFan` rebuilds the vision cone every frame
  by casting 48 rays cut at the first wall (the exact area the server tests), drawn additively in
  the hunter's colour plus a point light ahead of it. The hunter's view uses a much darker ambient
  and a darker vignette. Ghosts float, see-through. Scan: a gold ring sweeping out with a flash
  light; scanned hiders get a gold ring. Tag: particle burst, shake, banner.
- Camera: angled overhead (17 up, 10 back) following my pet, smoothed.
- HUD: role (HUNTER / HIDER / GHOST), timer, hiders left, the hunter's scan cooldown bar,
  "SCANNED! MOVE!" for hiders, names over visible players, 3-2-1 countdown, end banner.
- F4 panel "INTEREST MANAGEMENT": entities received this tick / others, bytes of the last snapshot,
  the `--hunt-no-filter` size of the same snapshot (same codec, all others), average bytes and
  kbit/s, prediction correction. Netgraph line 3 shows the same.
- Assets: `assets/models/hunt/*` (Kenney Graveyard Kit, CC0). Every model has a procedural fallback.

## 7. Bot (`netclient/.../bot/HuntBotBrain`, `netclient/.../hunt/HuntNav`)
Uses only its own filtered snapshots. 20 px navigation grid with BFS. Hunter: chases the nearest
visible hider (straight when close with a clear line, else by path), searches the last seen spot
for 5 s, otherwise patrols random waypoints and scans when nothing is visible. Hider: remembers
where the hunter was last seen (starts with its spawn), reacts to being scanned, and runs to the
cell it reaches well before the hunter (by path length), preferably out of its line of sight;
re-plans every 3 ticks while it sees the hunter. Ghosts wander. Reaction delay 1–5 ticks.

## 8. Measured
- In-process, 4 bots, 3 rounds × 2 modes (`HuntBotsTest.filteringSavesBandwidth`, wire bytes incl.
  header): all viewers **56.1 B** filtered vs **65.0 B** no-filter (−14 %); the hunter's snapshots
  **47.6 B** vs 65.0 B (−27 %).
- Live (client + 3 bots, F4): hunter 44 B / snapshot, avg 44 B (11 kbit/s) vs 65 B (16 kbit/s)
  with `--hunt-no-filter`.
- Bots: 17 tags in 6 rounds, hunter won 5 of 6 (bot hiders are weaker than humans).

## 9. Acceptance
- [x] The hunter's packets omit out-of-sight hiders (`HuntGameTest`, and every snapshot of 6 bot
      rounds is checked against `Visibility` in `HuntBotsTest`).
- [x] Bandwidth measurably lower than `--hunt-no-filter`; both numbers above.
- [x] Plays from the board and returns scores (`--playlist=5`).
