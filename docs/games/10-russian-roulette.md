# Game 1 · Buckshot Roulette — turn authority, hidden state, commit–reveal

(File name kept for history; the game was "Russian Roulette" before it became a Buckshot-style game.)

**Networking concepts:** a server-owned turn token, **hidden information** that leaves the server
one fact at a time (publicly when a shell is fired or ejected, privately when one player peeks),
**verifiable randomness** (every load is committed before players add entropy and revealed after),
and **ordering on an unordered channel** (a game-wide step counter).

**Tone:** a dark back room, one hanging lamp, a sawn-off party. Cartoon Cube Pets, no gore: a hit
knocks a pet back and flashes it red; an eliminated pet tips off its chair.

## 1. Rules

- 2–4 players sit round a table. Everyone starts with **3 charges** (health), max **4**.
- The shotgun is loaded with **2–8 shells**, some **live** (red), some **blank** (blue). The counts
  are announced; the order is secret.
- On your turn you may use any number of items, then you **must shoot**: yourself or any living opponent.
  - Live: the target loses 1 charge (2 with the handsaw).
  - Blank at yourself: you go again. Anything else passes the turn clockwise.
  - 0 charges = out.
- When the gun is empty: a new load (new commitment) and new items: 1–2 each, max 6 held.
- Items (each deal draws from the deck glass ×2, ejector ×2, saw ×2, cuffs ×1, medkit ×1, so heals are rarer and games keep moving):

| Code | Item | Effect | Notes |
|---|---|---|---|
| 1 | Magnifying glass | see the current shell | result is a PRIVATE_EVENT to the user only |
| 2 | Medkit | +1 charge | invalid at max health |
| 3 | Ejector | eject the current shell | revealed to everyone as live/blank; can empty the gun |
| 4 | Handsaw | next shot does 2 damage | consumed by the next shot (live or blank); invalid if already on |
| 5 | Handcuffs | a chosen living opponent skips their next turn | one use per turn; not on someone already cuffed |

- Turn timer **15 s** (3 s for a disconnected player). Item animations add their duration back.
  On timeout the server shoots for you: **yourself** if you know the shell is blank (you peeked it,
  or no live shells remain), otherwise a **random living opponent**.
- Hard cap **4 min**. Placement: last alive 1st, the rest in reverse order of elimination. On
  force-end the living rank by charges (ties share), then the eliminated in reverse order.
- After a load runs out, the turn continues normally (a blank at yourself that emptied the gun still
  keeps the turn; a ejector that emptied it keeps the same player's turn).

## 2. Constants

`RouletteRules` (common): `START_HEALTH 3, MAX_HEALTH 4, MIN_SHELLS 2, MAX_SHELLS 8, MAX_ITEMS 6,
MIN_DEALT 1, MAX_DEALT 2, SAW_DAMAGE 2`, item codes above.

`RouletteGame` (server):

| Name | Ticks | Meaning |
|---|---|---|
| `TURN_TIMEOUT_TICKS` | 450 | 15 s |
| `DISCONNECTED_TURN_TICKS` | 90 | 3 s |
| `NONCE_TIMEOUT_TICKS` | 90 | wait for nonces |
| `LOAD_SHOW_TICKS` | 63 | clients show, hide and shuffle the shells |
| `AFTER_ITEM_TICKS` | 21 | item animation |
| `AFTER_SHOT_TICKS` | 45 | aim, suspense, fire, hit |
| `AFTER_BLANK_TICKS` | 36 | a blank: nothing to show after the click |
| `AFTER_SKIP_TICKS` | 24 | per handcuffed player skipped |
| `AFTER_GAME_OVER_TICKS` | 105 | |
| `MAX_DURATION_TICKS` | 7200 | 4 min |
| `BOTS_ONLY_SPEEDUP` | ÷2 | when every seat is a bot, all animation waits above are halved (no one watches); the turn timer, nonce timeout and countdown are unchanged |

## 3. Commit–reveal per load (`RouletteRng` reference + `ShellRng`)

```
server: loadNo++ ; seed = 32 bytes SecureRandom ; commit = SHA-256(seed)
server → all: COMMIT(loadNo, commit)
client: nonce = 16 bytes SecureRandom ; NONCE(loadNo, nonce)
server: store by seat; when all connected seats sent (or 3 s): 
        outcome = RouletteRng.outcome(seed, loadNo, noncesBySeat)          // missing = zeros
        total   = ShellRng.shellCount(outcome)                            // 2..8
        live    = ShellRng.liveCount(outcome, total)                      // max(1,total/2-1)..min(total-1,(total+1)/2)
        order   = ShellRng.order(outcome, live, total)                    // Fisher-Yates
        dealt[seat] = prefix of ShellRng.dealtItems(outcome, seat) that fits in the hand (alive seats)
        first load only: first actor = alive[RouletteRng.firstActorIndex(outcome, aliveCount)]
server → all: EVENT LOAD(live, blank, dealt)
...play...
load spent (or game over): server → all: REVEAL(loadNo, seed, nonceBySeat[4])
```

`ShellRng` reads independent byte streams `SHA-256(outcome ‖ tag ‖ sub ‖ counter u16)` (tags
`N` count, `L` live, `O` order, `I` items with `sub` = seat) and draws values in `[0, n)` by
rejection sampling (`v < 256 − 256 % n`), so the shuffle is unbiased and every arrangement of the
announced counts is reachable. Integer-only; `ShellRngTest` checks determinism, ranges, counts
preserved, all `C(5,2)=10` orders reachable and roughly uniform.

`--tamper-roulette`: the server XORs byte 0 of the seed in REVEAL. Every client shows TAMPER DETECTED.

## 4. Messages (bodies after the `gameId` byte)

The TURN channel (2) is reliable but **unordered**. Every public EVENT and every TURN_PROMPT carries
`step u16`, one counter for the whole game (+1 per message). Clients replay them strictly in step
order (buffering early ones); if a gap is still open after 3 s they skip it (a TURN_PROMPT holds the
full public table, so one prompt resynchronises everything). COMMIT/NONCE/REVEAL/PEEK are keyed by
`loadNo` and handled on arrival.

`Table` = `loadNo u8, shellIndex u8, shellCount u8, liveLeft u8, blankLeft u8, sawActive u8,
seatCount u8, {playerId u8, health u8, cuffed u8, itemCount u8, items u8[itemCount]}[seatCount]`
(only public facts: liveLeft/blankLeft follow from the announced counts and the shells already shown).

| Msg | Body |
|---|---|
| COMMIT (0x22) | `loadNo u8, commit bytes[32]` |
| NONCE (0x23) C→S | `loadNo u8, nonce bytes[16]` |
| REVEAL (0x24) | `loadNo u8, seed bytes[32], nonceBySeat bytes[16] × 4` |
| TURN_PROMPT (0x20) | `step u16, actorId u8, timeoutTicks u16, cuffsUsed u8, Table` |
| TURN_ACTION (0x21) C→S | `promptStep u16, action u8 (1 SHOOT, 2 ITEM), item u8 (0 for SHOOT), targetId u8 (255 none)` |
| EVENT 1 LOAD | `step u16, loadNo u8, live u8, blank u8, n u8, {playerId u8, count u8, items u8[count]}[n]` (items dealt now) |
| EVENT 2 ITEM_USED | `step u16, loadNo u8, actorId u8, item u8, targetId u8, shellIndex u8, result u8` — ejector: 1 live / 0 blank; medkit: health after; others 0 (the magnifier's answer is **not** here) |
| EVENT 3 SHOT | `step u16, loadNo u8, shooterId u8, targetId u8, shellIndex u8, live u8, damage u8, healthAfter u8` |
| EVENT 4 SKIPPED | `step u16, playerId u8` (handcuffs) |
| EVENT 5 GAME_OVER | `step u16, winnerId u8` |
| PRIVATE_EVENT 8 PEEK | `loadNo u8, shellIndex u8, live u8` — only to the magnifier's user |
| PRIVATE_EVENT 9 STATE_SYNC | reconnect: `step u16, actorId u8 (255 none), timeoutTicksLeft u16, cuffsUsed u8, commit[32], liveTotal u8, blankTotal u8 (0/0 while committing), Table, nRevealed u8, {shellIndex u8, live u8}[], nPeeks u8, {shellIndex u8, live u8}[]` (the reconnecting player's own peeks only) |

`promptStep` is the turn token: an action that answers an older prompt (a double click, a resend
that crossed the next prompt) is rejected as stale.

## 5. Server (`RouletteGame`)

```
COMMITTING ──(nonces | 3 s)──► arm(): derive, deal, EVENT LOAD ──wait LOAD_SHOW──► beginTurn
AWAIT_ACTION ──ITEM──► EVENT ITEM_USED ─wait AFTER_ITEM─► prompt again (same actor, deadline += wait)
             ──ejector empties the gun──► REVEAL, wait, startLoad (same actor resumes)
             ──SHOOT──► EVENT SHOT ─┬─ ≤1 alive: REVEAL, GAME_OVER, wait, COMPLETE
                                    ├─ gun empty: REVEAL, wait, startLoad (resume rules §1)
                                    ├─ blank at self: wait, beginTurn(same)
                                    └─ else: wait, nextTurnAfter(shooter) (cuffed seats: EVENT SKIPPED, freed)
             ──timeout──► autoAct (§1)
```

Validation (`invalidReason`): phase, actor, `promptStep`, known action, living target, item held,
per-item rules (§1). Invalid → ignored and logged, nothing is sent. Short bodies are caught.

Hidden state: the order never leaves the server except one shell at a time — the one being fired or
ejected (broadcast) or peeked (sendTo the user). `RouletteGameTest.noBroadcastLeaksTheOrderBeforeTheReveal`
decodes every broadcast of a full game and checks each revealed shell is exactly the next one and
every prompt's counts equal announced − seen.

## 6. Client verification (`RouletteVerifier`, netclient, pure Java)

Per load: commit, my nonce, announced counts, items dealt by seat, and every shell I saw
(`FIRED`, `EJECTED`, `PEEKED`). The REVEAL can overtake the last SHOT (unordered channel), so a
load is verified when both the reveal has arrived and the client has played the event that ended it.

1. `SHA-256(seed) == commit` else TAMPER "seed does not match commitment".
2. `nonceBySeat[mySeat] == my nonce` (skipped after a reconnect) else "my nonce was replaced".
3. Derived total/live == announced, else "announced counts do not match".
4. Items dealt to each seat are a prefix of `dealtItems(outcome, seat)`, else "items dealt to seat N do not match".
5. Every fired / ejected / peeked shell equals `order[shellIndex]`, else "shot #n / ejected shell / peek does not match".
6. Pass → VERIFIED. Every step is logged and shown in the F4 panel.

## 7. Client view (`RouletteView` + `RouletteScene` + `RouletteProps`, 3D)

- Scene3D with a low ambient, dim sun and one warm point light under a hanging lamp; a second point
  light flashes at the muzzle. No shadows (the lamp shade would shadow the table).
- Round table, green felt, a glowing strip in each player's colour at their edge. Players are Kenney
  Cube Pets (`ctx.avatars3d`) round the table, rotated so **I am the camera** (nearest seat).
- Procedural shotgun (double barrel, receiver, wooden forend and stock). It rests in the middle,
  stock towards the actor; on my turn it points at my target. The saw shortens the barrels.
- LOAD: shells pop up in a row, red then blue; they turn dark, shuffle (a cosmetic random order),
  and fly into the gun.
- SHOT: the gun lifts beside the shooter and swings to the target (at my own seat: at the camera),
  shakes, fires: muzzle flash + light, recoil, screen flash + shake, particles at the target, the
  target pet is knocked back and flashes red; a spent shell (its true colour) lands on the table.
- Items lie in a row in front of each player; on use the item flies to the gun / the target.
- HUD (2D via `scene.toScreen`): name with seat number, charge cells, CUFFED, OUT, item names, turn
  timer, TARGET marker; header with live/blank shells left; typewriter dealer line; fairness badge
  (commit hash → VERIFIED 3 s / TAMPER DETECTED persistent); my charges and buttons at the bottom.
- Controls: `1-4` target by seat, `S` self, click a pet (camera ray pick), `SPACE`/`ENTER` fire,
  items `Q` glass, `W` smokes, `E` ejector, `R` saw, `T` cuffs (selected target, else the next
  cuffable opponent). Buttons at the bottom do the same.
- F4: commit, my nonce, last seed, step / queue, and every check of the last verified load with the order.

## 8. Bot (`RouletteBotBrain`)

Sends a nonce on every COMMIT. On a prompt for itself it waits 0.8–1.8 s (0.35–0.7 s for a
follow-up action in the same turn; both ÷3 when every seat is a bot), then decides from the
latest prompt (older prompts arriving late are ignored) and its own peeks:
medkit if hurt → magnifier if unsure → ejector if it is a coin flip (2/5 ≤ p(live) ≤ 3/5) →
if a blank is likely: shoot itself → else cuffs on the uncuffed leader → saw if the shell is known
live → shoot the opponent it can finish, else the leader.

## 9. Tests

- `RouletteRngTest` (reference), `ShellRngTest`, `RouletteCodecTest` (every message round-trips).
- `RouletteGameTest`: full 4-player game completes with valid placements and every reveal opening
  its commitment; steps are 1, 2, 3…; no broadcast leaks the order; magnifier answer only to the
  user; invalid actions (wrong player, stale step, bad target, unknown action, item not held, not an
  item, cuffing yourself, short body) ignored; medkit capped; blank at self keeps the turn;
  handcuffs skip once and one pair per turn; saw doubles damage; ejector reveals the ejected shell;
  tamper flag; timeouts (self only on a known blank); disconnected 3 s; reconnect STATE_SYNC holds
  only the player's own peeks; force-end ranking by health.
- `RouletteVerifierTest`: honest load verifies (also when the reveal comes first); flipped seed,
  replaced nonce, forged shot, forged peek, forged ejector, wrong counts, rigged items each detected;
  reconnect skips the nonce check.
- `RouletteBotBrainTest`: decision rules. `ClientServerIT` plays playlist 1 with two bots.

## 10. Visual checklist

- [x] I am the camera; opponents readable with colour strip, name, seat number, charges.
- [x] Shells shown red/blue on every load, then hidden and shuffled.
- [x] Shot reads clearly: gun swings to the target, flash, shake, knock-back.
- [x] Items visible in front of each player and animated when used.
- [x] Fairness badge shows the commit, then VERIFIED; a `--tamper-roulette` run shows TAMPER DETECTED.
