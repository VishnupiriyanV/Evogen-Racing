# Game 5 · Shadow Hunt — interest management (STRETCH)

**Status:** skeleton only in T13 (registered, runs as stub). Build only if well ahead.

**Networking concept:** server-side **line-of-sight filtering per viewer**. A hider appears in the
hunter's snapshot only if the hunter can see them. A wallhack is impossible by construction — the
data is not there — and bandwidth drops measurably.

## 1. Rules
- 1 hunter (seat chosen by `ctx.random()`), up to 3 hiders. Map 960 × 500 with rectangular walls.
- Hunter: vision cone 70°, range 260 px, speed 3.2 px/tick. **Space = scan**: reveals every hider
  to the hunter for 30 ticks; cooldown 300 ticks.
- Hiders: speed 3.0 px/tick; see the hunter only within 200 px with clear line of sight; always see
  each other (teammates).
- Hunter tags a hider by getting within 26 px → the hider is out (becomes a spectator ghost).
- 90 s round. Hunter places 1st if all hiders are tagged; otherwise surviving hiders share 1st, the
  hunter is next, tagged hiders follow in reverse tag order.

## 2. Map (`common/game/hunt/HuntMap`)
Walls as integer AABBs `{x, y, w, h}` (px, y-up). A starter layout (12 walls) — the agent may tune:
```
{120,380,200,24} {120,120,24,200} {640,380,200,24} {816,120,24,200} {360,250,240,24}
{460,120,24,110} {460,300,24,110} {240,60,160,24} {560,60,160,24} {240,440,160,24}
{560,440,160,24} {60,250,90,24}
```
Spawns: hunter (480, 40); hiders (80, 460), (880, 460), (880, 40).

## 3. Visibility (`common/game/hunt/Visibility`, integer, unit-tested)
`canSee(viewer, target)`: distance ≤ range (squared, long), angle within half-cone (compare dot
product against `cos(35°)` in Q16.16 using vectors, no trig at runtime), and the segment
viewer→target intersects no wall AABB (Liang–Barsky or 4 segment–segment tests with integer
orientation predicates). Hunter's scan overrides cone/LOS while active.

## 4. Per-viewer snapshots
`writeSnapshotFor(viewer)`: hunter's snapshot includes only hiders where `canSee(hunter, hider)` or
scan active; hiders' snapshots include the hunter only if within 200 px + LOS, plus all teammates.
Server flag `--hunt-no-filter` sends everything (for the bandwidth comparison).
Body: `baselineTick i32, phase u8, ticksLeft u16, lastProcessedInput u16, role u8, scanCooldown u16,
own x i32 y i32 heading u16; count u8, {id u8, qx i16, qy i16, qh u8, flags u8}[count]` (no deltas
needed; entities appear/disappear). EVENT 1 TAGGED `hunterId u8, hiderId u8`.

## 5. Client
Hunter view: everything outside the vision cone is darkened (draw the cone polygon into a
`FrameBuffer` mask, or draw a dark full-screen quad then the cone with additive light). Hiders that
are not in the snapshot are simply not drawn. Hider view: full map, hunter only when visible.
Debug (F4) **truth toggle**: a small picture-in-picture panel labelled "SERVER KNOWS" is impossible
on a real client (it does not have the data) — instead show the count of entities received this tick
and the bytes per snapshot, side by side with the `--hunt-no-filter` figure from the report.

## 6. Files (skeleton in T13)
`common/.../game/hunt/HuntMap.java, Visibility.java, HuntCodec.java` ·
`server/.../games/HuntGame.java` · `netclient/.../bot/HuntBotBrain.java` ·
`core/.../games/hunt/HuntView.java`.

## 7. Acceptance (if built)
- [ ] Capture confirms the hunter's packets omit out-of-sight hiders.
- [ ] Bandwidth measurably lower than `--hunt-no-filter`; both numbers in the report.
- [ ] All five games launch from the board and return scores.
