# Game 2 · Gold Rush Lite — asymmetric state

**Networking concept:** per-viewer information. A dig result is sent **only** to the digger. Other
clients do not hide it — they never receive it. A Wireshark capture on a non-digging client contains
zero bytes of the value until the showdown. That screenshot is a report figure.

## 1. Rules

- A 3 × 3 claim (tiles 0..8, row-major from the **top-left**; tile 0 = top-left, 8 = bottom-right).
- Hidden values, shuffled each game: one **Mother Lode** (5), two **Gold Veins** (3), three
  **Nuggets** (1), two **Dirt** (0), one **Cave-in** (−2).
- Three dig phases. In each, every player secretly picks one undug tile (10 s). Then all picks happen
  at once. Each digger privately learns the tile's value and their share.
- Two or more players on the same tile in the same phase **split** it: share = value / diggers
  (Java integer division, truncates toward zero: 5/2 = 2, 3/2 = 1, 1/2 = 0, −2/2 = −1).
- A dug tile is closed for later phases. Everyone sees *who* dug *where*, never the value.
- After phase 3: **showdown** — all nine values and all totals are revealed. Highest total wins;
  equal totals share a placement.

## 2. Constants (`GoldRushRules`, `common`)

| Name | Value |
|---|---|
| `TILE_VALUES` | `{5, 3, 3, 1, 1, 1, 0, 0, -2}` (shuffled with `ctx.random()`) |
| `PHASES` | 3 |
| `PICK_TIMEOUT_TICKS` | 300 (10 s) |
| `AFTER_PHASE_TICKS` | 75 (2.5 s: dig animation) |
| `SHOWDOWN_TICKS` | 210 (9 tiles × 0.4 s flip + 3 s scoreboard) |
| `MAX_DURATION_TICKS` | 2700 (90 s) |
| tile names | 5 "Mother Lode", 3 "Gold Vein", 1 "Nugget", 0 "Dirt", −2 "Cave-in" |

`GoldRushRules.share(int value, int diggers)` → `value / diggers`. Unit-test the negative case.

## 3. Messages (bodies after the `gameId` byte)

| Msg | Sent to | Body |
|---|---|---|
| TURN_PROMPT (0x20) | all | `phase u8 (1..3), timeoutTicks u16, availableMask u16` (bit i = tile i undug) |
| TURN_ACTION (0x21) C→S | — | `phase u8, tile u8` |
| EVENT 1 PICKED | all | `phase u8, playerId u8` — *that* someone locked in, not which tile |
| PRIVATE_EVENT 2 DIG_RESULT | **the digger only** | `phase u8, tile u8, value i8, share i8, diggers u8` |
| EVENT 3 PHASE_DUG | all | `phase u8, count u8, {playerId u8, tile u8}[count]` |
| EVENT 4 SHOWDOWN | all | `values i8[9], dugByMask u8[9]` (bit p = player id p dug it), `count u8, {playerId u8, total i16}[count]` |
| PRIVATE_EVENT 9 STATE_SYNC | reconnecting player only | `phase u8, step u8 (0 picking, 1 digging, 2 showdown), ticksLeft u16, availableMask u16, dugByMask u8[9], myPick i8 (−1 none), pickedPlayersMask u8, myResultCount u8, {tile u8, value i8, share i8}[n]` |

Note what is **never** in a broadcast before SHOWDOWN: any tile value, any total.

## 4. Server (`GoldRushGame`)

State: `int[] values` (9), `int dugByMask[9]`, `int[] totals` (by player id), `int phase`,
`int step` (PICKING / DIGGING / SHOWDOWN / DONE), `int[] pickThisPhase` (by player id, −1 none),
`List<int[]> myResults[playerId]` (for STATE_SYNC).

```
onStart: shuffle TILE_VALUES into values (Fisher–Yates with ctx.random()); phase = 1; startPicking()
startPicking: step = PICKING; promptTick = tick; clear picks; broadcast TURN_PROMPT(phase, PICK_TIMEOUT_TICKS, availableMask())
onMessage TURN_ACTION(phase, tile) from p:
    valid if step == PICKING && phase matches && tile 0..8 && tile undug && pickThisPhase[p] == -1
    → pickThisPhase[p] = tile; broadcast EVENT PICKED(phase, p)
tick:
    PICKING: if every connected seat has picked || tick - promptTick >= PICK_TIMEOUT_TICKS: resolvePhase()
    DIGGING: if tick - stepTick >= AFTER_PHASE_TICKS: (phase < 3) ? (phase++, startPicking()) : startShowdown()
    SHOWDOWN: if tick - stepTick >= SHOWDOWN_TICKS: step = DONE
resolvePhase:
    for each tile t with ≥1 picker: n = pickers; for each picker p:
        share = GoldRushRules.share(values[t], n); totals[p] += share; record result
        ctx.sendTo(p, CH_TURN, PRIVATE_EVENT, DIG_RESULT(phase, t, values[t], share, n))   // ONLY to p
        dugByMask[t] |= 1 << p
    broadcast EVENT PHASE_DUG(phase, picks)
    step = DIGGING; stepTick = tick
startShowdown: broadcast EVENT SHOWDOWN(values, dugByMask, totals); step = SHOWDOWN; stepTick = tick
isComplete: step == DONE
placements: Scoring.placementsFromScores(totals over seats)
onConnectionChanged(p, true): sendTo(p, PRIVATE_EVENT STATE_SYNC ...)
```

## 5. Client view (`GoldRushView`) — 960 × 540

Theme: night-time gold claim. Background vertical gradient `#1B1433` (top) → `#3A2617` (bottom)
with a row of distant mesa silhouettes (dark polygons) and a few twinkling stars (tiny points, α
oscillating).

| Element | Position / size | Notes |
|---|---|---|
| Board | wooden panel, bottom-left (278, 60), 404 × 404, corner radius 18 | `ui/panel_wood` 9-patch if present, else generated rounded rect `#5A3B22` with 6 px darker border `#3B2615` |
| Tiles | 3 × 3, each 116 × 116, gap 14 (board padding 14) | **bottom-left** corner of tile i: `x = 292 + (i % 3) * 130`, `y = 334 − (i / 3) * 130` (y-up, so tile 0 is the top-left tile) |
| Left panel | x 30–250, y 80–460 | players: avatar 44 px, name, "picked" tick (drawn as a small check polygon) for this phase, my running total labelled "yours (secret)" |
| Right panel | x 710–930, y 80–460 | "DIG 2 OF 3", timer ring (r 46), legend of tile types with icon, value and count (5 ×1, 3 ×2, 1 ×3, 0 ×2, −2 ×1) |
| Hint | (480, 30) | "Click a tile or press 1–9 (numpad layout), then wait for the others" |

Tile states and drawing:

| State | Look |
|---|---|
| UNDUG | dirt mound: `goldrush/dirt.png` or rounded rect `#7A5230` with 12 random darker speckles (seeded by tile index so they never flicker); hover: lighten 15 %, scale 1.04 (0.12 s), pickaxe cursor icon offset (+20, +20) |
| MY PICK (pending) | my colour outline 4 px pulsing α 0.6–1.0, my shape badge in the corner, small "LOCKED" label |
| DUG BY ME | open hole (`goldrush/hole.png` or dark ellipse `#24170D`) + value icon (gold pile / gold bar / nugget / pebbles / TNT) + big value text, + my share "+2" in my colour |
| DUG BY OTHERS | open hole + a large "?" (`TITLE_48`, `#C9B48A`) + mini avatars (20 px) of the diggers along the bottom edge |
| SHOWDOWN | tiles flip in order 0..8, 0.4 s each: scaleX 1 → 0 (`pow2In`) swap face → 1 (`pow2Out`); gold tiles burst 25 gold sparkles + `sfx/coin.ogg`; cave-in: shake 8 px, 30 brown/orange particles + `sfx/boom.ogg`; dirt: small puff + `sfx/thud.ogg` |

After the showdown animation, a totals overlay slides up from the bottom (y −200 → 60, `swingOut`)
with each player's total and bar.

Input: mouse click on an undug tile, or keys mapped like a numpad: `7 8 9` top row, `4 5 6`
middle, `1 2 3` bottom (both top-row digits and numpad keys). The view sends TURN_ACTION immediately
on choice; the choice cannot be changed.

Sounds: pick `sfx/select.ogg`, others' PICKED `sfx/tick.ogg`, dig `sfx/dig.ogg` on PHASE_DUG,
result sounds on my DIG_RESULT (coin for > 0, thud for 0, boom for < 0).

Debug overlay (F4): panel "WHAT THE SERVER TOLD ME" listing every received fact in order:
`PROMPT phase 2`, `PICKED p3`, `DIG_RESULT tile 4 = 3 (share 3)`, `PHASE_DUG p1→2 p3→7`. Beside it,
"Values I know: 1 of 9". This makes the asymmetric state visible on screen.

## 6. Bot (`GoldRushBotBrain`)

On TURN_PROMPT: after a random 0.8–2.5 s, pick a uniformly random available tile.

## 7. Tests

- `GoldRushRulesTest`: shares including negatives; multiset sums to 13.
- `GoldRushGameTest` (fake context that records every send with its recipient):
  - after a phase, each DIG_RESULT went to exactly one player and that player was a digger;
  - **no broadcast contains a tile value before SHOWDOWN** (scan recorded broadcast bodies by type);
  - totals equal the sum of shares; placements handle ties; timeout resolves missing picks.

## 8. The Wireshark proof (do it in T08, screenshot for the report)

1. Capture on the machine of a client that does **not** dig tile X (filter `udp.port == 47000`).
2. Play a phase. In the capture there is one PRIVATE_EVENT per phase for *this* client only, and the
   PHASE_DUG event lists (player, tile) pairs with no values.
3. With the Lua dissector, filter `miniparty.type == 0x26` — show that only this client's own results
   appear. Screenshot the packet list and one PHASE_DUG packet's bytes.

## 9. Visual checklist

- [ ] Hover/selection feedback is instant; locked choice clearly marked.
- [ ] Others' dug tiles show "?" and who dug them.
- [ ] Showdown flips in order with distinct gold / dirt / cave-in effects.
- [ ] Totals overlay readable; ties shown as equal placement.
