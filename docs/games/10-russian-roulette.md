# Game 1 · Russian Roulette — turn authority + commit–reveal

**Networking concept:** reliable delivery of turn messages, a server-owned turn token, and
**verifiable randomness** — no player can claim the chamber was rigged, because every client checks
the server's commitment after the fact.

**Tone:** cartoon party game. The "gun" is a chunky toy revolver that shoots a **BANG! flag** — no
blood, no realism. Eliminated players get a comic "OUT" stamp.

## 1. Rules

- All seated players (2–4) sit around a table. A 6-chamber cylinder holds one bullet.
- On your turn you either **PULL** or, once per game, **SPIN & PULL** (re-randomise the cylinder, then pull).
- Click → the cylinder advances one chamber and the turn passes clockwise to the next alive player.
- Bang → you are out. The server reveals the cylinder's secret (everyone verifies), loads a new
  cylinder, and play continues with the next alive player after you.
- Last player alive wins. Placement: winner 1st; the rest in reverse elimination order.
- Turn timer 10 s (2 s for a disconnected player); on timeout the server PULLs for you.
- Danger shown to everyone: after *k* clicks since the last spin, the next pull is "1 in (6 − k)".

## 2. Constants (`RouletteGame`)

| Name | Value | Meaning |
|---|---|---|
| `CHAMBERS` | 6 | |
| `SPINS_PER_PLAYER` | 1 | per game |
| `TURN_TIMEOUT_TICKS` | 300 | 10 s |
| `DISCONNECTED_TURN_TICKS` | 60 | 2 s |
| `NONCE_TIMEOUT_TICKS` | 90 | wait for nonces, 3 s |
| `AFTER_CLICK_TICKS` | 45 | animation gap before next prompt |
| `AFTER_BANG_TICKS` | 105 | flash, stamp, reveal badge |
| `MAX_DURATION_TICKS` | 5400 | 3 min hard cap |

## 3. Commit–reveal (per cylinder) — uses `RouletteRng` (reference, tested)

```
server: cylinderNo++ ; seed = 32 bytes SecureRandom ; commit = SHA-256(seed)
server → all: COMMIT(gameId, cylinderNo, commit)
client: on COMMIT → remember commit; nonce = 16 bytes SecureRandom; remember it; send NONCE(gameId, cylinderNo, nonce)
server: store nonce by the sender's SEAT index (ignore if cylinderNo wrong, or already set)
        when every CONNECTED seated player has sent, or NONCE_TIMEOUT_TICKS passed:
        outcome = RouletteRng.outcome(seed, cylinderNo, noncesBySeat)   // missing = zeros
        bullet  = RouletteRng.bulletChamber(outcome)
        chamber = 0 ; spinIndex = 0 ; shotsSinceSpin = 0
        actor   = first cylinder: alive[RouletteRng.firstActorIndex(outcome, alive.size())]
                  later cylinders: next alive seat after the eliminated one
SPIN:  chamber = RouletteRng.spinChamber(outcome, spinIndex++) ; shotsSinceSpin = 0
PULL:  bang = (chamber == bullet); if click: chamber = (chamber + 1) % 6 ; shotsSinceSpin++
BANG:  server → all: REVEAL(gameId, cylinderNo, seed, nonceBySeat[4])
```

`--tamper-roulette`: the server sends `seed` with byte 0 XOR 1 in REVEAL. Every client must detect it.

## 4. Messages (bodies after the `gameId` byte)

| Msg | Body |
|---|---|
| COMMIT (0x22) | `cylinderNo u8, commit bytes[32]` |
| NONCE (0x23) C→S | `cylinderNo u8, nonce bytes[16]` |
| REVEAL (0x24) | `cylinderNo u8, seed bytes[32], nonceBySeat bytes[16] × 4` |
| TURN_PROMPT (0x20) | `cylinderNo u8, actorId u8, timeoutTicks u16, actorSpinsLeft u8, chamber u8, shotsSinceSpin u8` |
| TURN_ACTION (0x21) C→S | `action u8` — 1 = PULL, 2 = SPIN_AND_PULL |
| EVENT 1 CYLINDER_ARMED | `cylinderNo u8, aliveCount u8, aliveIds u8[aliveCount]` |
| EVENT 2 PULL_RESULT | `cylinderNo u8, actorId u8, spun u8, chamber u8, result u8` (0 click, 1 bang). `chamber` = the chamber that fired |
| EVENT 3 GAME_OVER | `winnerId u8` |
| PRIVATE_EVENT 9 STATE_SYNC | reconnect only — `cylinderNo u8, commit[32], aliveCount u8, aliveIds u8[], spinsLeft u8[4] (by seat), chamber u8, shotsSinceSpin u8, actorId u8 (255 = none), timeoutTicksLeft u16, pulls u8, {actorId, spun, chamber, result}[pulls]` |

## 5. Server state machine (`RouletteGame`)

```
COMMITTING ──(all nonces | timeout)──► ARMED ──► AWAIT_ACTION ──(action | timeout)──► RESOLVE
     ▲                                               ▲                                 │
     │                                               └──── click: wait AFTER_CLICK ────┤
     └──────── bang & alive ≥ 2: wait AFTER_BANG ──────────────────────────────────────┤
                                     bang & alive == 1: wait AFTER_BANG → COMPLETE ◄───┘
```

Pseudocode for `tick(t)`:

```
switch (phase):
  COMMITTING: if allNoncesIn() || t - phaseStart >= NONCE_TIMEOUT_TICKS: arm(); phase = ARMED
  ARMED:      broadcast EVENT CYLINDER_ARMED; sendPrompt(); phase = AWAIT_ACTION
  AWAIT_ACTION:
      limit = ctx.isConnected(actor) ? TURN_TIMEOUT_TICKS : DISCONNECTED_TURN_TICKS
      if t - promptTick >= limit: resolve(actor, PULL)
  WAIT: if t >= waitUntil: nextStep.run()     // either sendPrompt() or startCylinder() or complete
```

`onMessage(p, type, body)`:
- `NONCE`: phase COMMITTING, `cylinderNo` matches, seat of p has no nonce yet → store.
- `TURN_ACTION`: phase AWAIT_ACTION, `p == actor`, action 1 or (2 and spinsLeft[p] > 0) → `resolve(p, action)`.
  Anything else: ignore, `ctx.log("invalid action ...")`.

`resolve(p, action)`:
```
spun = 0
if action == SPIN_AND_PULL: spinsLeft[p]--; chamber = spinChamber(outcome, spinIndex++); shotsSinceSpin = 0; spun = 1
fired = chamber
if fired == bullet:
    broadcast PULL_RESULT(cyl, p, spun, fired, 1)
    alive.remove(p); eliminated.add(p)
    broadcast REVEAL(cyl, tamper ? flip(seed) : seed, noncesBySeat)
    if alive.size() <= 1: broadcast GAME_OVER(alive.get(0)); wait(AFTER_BANG_TICKS, complete)
    else: nextActorAfter = p; wait(AFTER_BANG_TICKS, startCylinder)
else:
    broadcast PULL_RESULT(cyl, p, spun, fired, 0)
    chamber = (chamber + 1) % 6; shotsSinceSpin++
    actor = nextAlive(p); wait(AFTER_CLICK_TICKS, sendPrompt)
```

`placements()`: winner → 1; then `eliminated` reversed → 2, 3, 4. On force-end (time cap): all alive
share placement 1, eliminated follow in reverse order.

`onConnectionChanged(p, true)`: `ctx.sendTo(p, CH_TURN, PRIVATE_EVENT, STATE_SYNC ...)`.

## 6. Client verification (`RouletteView` → helper `RouletteVerifier` in `netclient`, pure Java, unit-tested)

Store per cylinder: commit, my nonce (if I sent one), the list of PULL_RESULT events. On REVEAL:
1. `RouletteRng.verifyCommit(commit, seed)` else **TAMPER** ("seed does not match commitment").
2. If I sent a nonce, `nonceBySeat[mySeat]` must equal it, else **TAMPER** ("my nonce was replaced").
3. `outcome = outcome(seed, cylinderNo, nonceBySeat)`, `bullet = bulletChamber(outcome)`.
4. Replay: `c = 0; k = 0; for each pull: if spun { c = spinChamber(outcome, k++); } expect pull.chamber == c and pull.result == (c == bullet ? 1 : 0); if click c = (c+1)%6`.
   Any mismatch → **TAMPER** ("pull #n does not match").
5. Pass → **VERIFIED**. Log the full check to the console either way.

Reconnected clients verify with the commit and pulls from STATE_SYNC and skip check 2.

## 7. Client view (`RouletteView`) — layout in 960 × 540 virtual pixels (y-up)

Seats are drawn **rotated so the local player is always at the bottom**: display position
`(seat − mySeat + 4) % 4` → 0 bottom, 1 left, 2 top, 3 right.

| Element | Position / size | Notes |
|---|---|---|
| Table | ellipse centre (480, 255), radii 300 × 170 | felt `#123B36` → edge `#0C2724` radial gradient (draw as 40 concentric ellipses with lerped colour), rim ring 10 px `#3A2A44`, soft drop shadow ellipse offset (0, −12) black α 0.35 |
| Seat 0 (bottom) | avatar centre (480, 70) | name label below the table edge, to the right of the avatar |
| Seat 1 (left) | (130, 255) | |
| Seat 2 (top) | (480, 445) | |
| Seat 3 (right) | (830, 255) | |
| Avatar | 88 px circle, 6 px ring in player colour, shape badge 22 px at its lower-right | from `avatars/avatar_N.png`; fallback = coloured circle with initial |
| Cylinder | centre (480, 255), radius 82 | disc gradient `#9AA0B4` → `#4B4F60`, 6 chamber holes r 17 at distance 48, angles `90° + i·60° + rotation`; centre pin r 10 |
| Firing pointer | small triangle above the cylinder at (480, 350) pointing down | coral `#FF7A59` |
| Danger text | (480, 145), font `TITLE_32` | "1 in 4" + 160 × 8 bar underneath, red intensity `1/(6−k)` |
| Turn timer | arc around the actor's avatar, radius 54, 5 px | white → coral in last 3 s |
| Buttons (my turn only) | PULL (640, 40, 170 × 54); SPIN & PULL (820, 40, 130 × 54) | keys `SPACE`/`ENTER` = pull, `S` = spin & pull; disabled + greyed when not allowed |
| Header | top-left (20, 520) | "Cylinder 2 · 3 alive", font `BODY_20` |
| Fairness badge | top-right (940, 520), right-aligned | "commit 3fa9…c2e1" mono 14; after reveal "VERIFIED" green `#5BC98D` (3 s) or "TAMPER DETECTED" red, persistent |

Animations (use libGDX `Interpolation`):

| Trigger | Animation | Sound |
|---|---|---|
| TURN_PROMPT | spotlight: additive glow sprite stretched as a cone from (480, 540) to actor avatar, α pulses 0.25–0.4; actor avatar scale 1.0 → 1.08 → 1.0 (`swingOut`, 0.35 s) | `sfx/turn.ogg` |
| PULL_RESULT click | cylinder rotates +60° in 0.35 s (`swingOut`); "click" text pops (scale 0 → 1 `swingOut`, rises 20 px, fades over 0.8 s); shake 2 px / 0.15 s | `sfx/click.ogg` |
| spun = 1 | before the click/bang: cylinder spins 2 full turns + offset to the new chamber in 1.1 s (`pow3Out`) | `sfx/spin.ogg` |
| PULL_RESULT bang | white flash α 0.9 → 0 in 0.3 s; shake 12 px / 0.5 s; comic burst (16-point star polygon, yellow `#FFD34E`, red "BANG!" text) scales in at cylinder; confetti burst (60 particles) at the actor; actor avatar desaturates and gets an "OUT" stamp (rotated −12°, scale 2 → 1 `bounceOut`) | `sfx/bang.ogg` |
| REVEAL verified | the bullet's chamber glows gold for 1 s; badge animates in | `sfx/verify.ogg` |
| GAME_OVER | winner avatar jumps (y +30 `bounceOut`) ×3, crown icon drops in | `sfx/win_jingle.ogg` |

Debug overlay (F4), panel at (20, 120)–(360, 360), mono 14, pink headings: current commit (hex,
full), my nonce, last revealed seed, recomputed bullet chamber, each verification step with ✓/✗ text
(use "OK"/"FAIL" words — the fonts have no emoji or check-mark glyphs).

## 8. Bot (`RouletteBotBrain`)

- On COMMIT: send NONCE with 16 random bytes immediately.
- On TURN_PROMPT where actor == me: after a random 0.6–1.6 s, if `spinsLeft > 0 && shotsSinceSpin >= 3`
  choose SPIN_AND_PULL with probability 0.7, else PULL.

## 9. Tests

- `RouletteRngTest` (reference) — commit/tamper/uniformity.
- `RouletteGameTest` (server, fake context): 4 seats, scripted nonces and PULL actions → completes;
  exactly one elimination per cylinder; placements valid; invalid actor's action ignored; timeout
  auto-pulls; `--tamper` flag changes the revealed seed.
- `RouletteVerifierTest` (netclient): honest transcript verifies; flipped seed, replaced nonce and a
  forged PULL_RESULT are each detected.

## 10. Visual checklist

- [ ] Local player always bottom; four seats readable with colour + badge.
- [ ] Cylinder rotation lines up with the firing pointer after every click and spin.
- [ ] Danger text correct after clicks and resets after a spin.
- [ ] BANG feels big (flash + shake + burst + sound) and is still cartoonish.
- [ ] Fairness badge shows commit, then VERIFIED; tamper run shows TAMPER DETECTED.
