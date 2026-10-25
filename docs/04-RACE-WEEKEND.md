# 04 · Race weekend and championship

Evogen Racing has one game: racing. A **championship** is a calendar of tracks; every track is a
**race weekend** of two parts — qualifying, then the race. This document is the rule book. The
netcode for the car on track is in `docs/race/race-netcode.md`; the bytes are in `docs/03-PROTOCOL.md`.

## 1. Words

| Word | Meaning |
|---|---|
| Calendar | ordered list of track ids, from `--calendar` (default `monza,spa,silverstone`; nine tracks in `Tracks.ALL`) or the host's track chips |
| Round | one track of the calendar (1-based on the wire) |
| Part | `WeekendPart`: QUALIFYING (code 1), RACE (code 2) or SPRINT (code 3, only with `--sprint=on`) |
| Grid | player ids in starting order; index = grid slot = start position on the track (`Track.startX/Y[slot]`) |
| Classification | the ordered result of one part |

## 2. Flow

```
LOBBY → COUNTDOWN (3 s) → for each round:
          STANDINGS (6 s)            championship table + next track card
          ON_TRACK  qualifying       countdown 3 s + qualifying clock (--quali-seconds, default 60 s)
          CLASSIFICATION (6 s)       qualifying result = the grid
          [ ON_TRACK  sprint         only with --sprint=on: reverse grid, half the laps (§4a)
            CLASSIFICATION (6 s)     sprint result + sprint points ]
          ON_TRACK  race             countdown 3 s (start lights) + race, --laps (default 3)
          CLASSIFICATION (6 s)       race result + points
        → FINAL (10 s)               championship podium → LOBBY
```

`--quali-seconds=0` skips qualifying; the grid is then seat order. Timings are constants at the top
of `Session` (`STANDINGS_TICKS`, `CLASSIFICATION_TICKS`, `FINAL_TICKS`, `START_COUNTDOWN_TICKS`).

## 3. Qualifying

- Every driver is on track at once, starting from the grid slots in seat order.
- **Cars are ghosts** — `CarCollisions` is not applied, so nobody can block or punt anyone.
- Laps are unlimited (`RaceGame.QUALI_LAPS = 255`); nobody "finishes".
- Every crossing of the finish line after the start completes a lap. The first lap starts at the
  green light from a standing start, so it is slower; later laps are flying laps.
- Each completed lap is timed in ticks on the server and broadcast as `EVENT 2 LAP`
  (`playerId, lap, lapTicks, bestTicks`). The client shows PERSONAL BEST / PROVISIONAL POLE lower thirds.
- DRS may be opened in any DRS zone (no one-second rule).
- The session ends when the clock runs out (`PHASE_DONE`), even mid-lap.
- **Classification:** best lap ascending. Drivers without a lap are placed after every timed driver,
  ordered by how far round the lap they got. Ties in time share nothing: equal times are broken by
  player id, so the grid is always a strict order.
- Qualifying scores **no points**.

## 4. Race

- Cars start on the grid from qualifying (pole = slot 0). The five start lights come on during the
  3 s countdown; inputs are ignored until lights out.
- Car-to-car contact is on (`CarCollisions`, integer-only, deterministic).
- DRS: within 1 s of the car ahead at a DRS zone's entry, from lap 2.
- Weather (`--weather=dry|wet|random`, default dry; random = 35 % wet per track): rain cuts grip
  and traction, laps are about 8–9 % slower. The whole round (qualifying and race) has one weather.
- Tyres (optional, `--tyres=on`, default 5 laps): tyres wear with distance and sliding and lose grip
  and traction; stop 3 s in the pit box (pit lane beside the start straight, 120 px/s limit) for new
  ones. Applies to qualifying too. See race-netcode §16.
- Slipstream (both parts): up to 90 px directly behind another car and within ±8° of its heading,
  your top speed is 6 % higher (stacks with DRS). Decided by the server; see race-netcode §14.
- When the first car finishes, the others have 20 s (`FINISHING_TICKS = 600`). Hard cap 150 s.
- **Classification:** finished cars by finish tick; unfinished by progress. Lap times are also timed
  and the fastest lap is shown in violet on the classification screen; it scores a bonus point (§5).

## 4a. Sprint (`--sprint=on`, E-GAME-10)

- Runs after the qualifying classification and before the race, as `WeekendPart.SPRINT` (code 3).
  Everything on track is race rules (contact on, DRS from lap 2, 20 s finishing window).
- **Laps:** half the race laps rounded down, at least 1 (`RaceGame.onStart`).
- **Grid:** the qualifying order with the top half reversed — the first ⌈n/2⌉ places, but at least
  two, are reversed; the rest keep their place (`Scoring.reverseTopHalf`). 2 drivers swap; 3 and 4
  drivers: P1/P2 swap; 16 drivers: P8…P1 then P9…P16. Without qualifying the seat order is reversed.
- **Points:** 8-7-6-5-4-3-2-1 for places 1–8 (`Scoring.sprintPointsFor`); no fastest-lap point.
- **The race grid is still the qualifying order**, not the sprint result.
- The standings' "+N" chip before the next round shows sprint + race points of that weekend.

## 4a. Kart mode (`--mode=kart`, E-GAME-7)

- Nine item boxes per track (three rows of three across the road at 30 %, 60 % and 85 % of the lap);
  driving through a live box gives an item if the car holds none; the box respawns after 3 s.
- Items: **boost** (1.5 s at +30 % top speed), **oil** (a slick dropped behind the car; a car that hits it
  slows to a third and spins; the dropper is safe from its own oil for 1 s), **shield** (5 s, soaks up one
  oil hit). Odds depend on race position: back-markers get more boosts, leaders more oil.
- The server alone decides boxes and items (`server/.../games/ItemBoxes.java`, `common/.../KartItems.java`,
  `SplittableRandom` seeded per part and track). ACTION uses the item instead of opening DRS (no DRS in kart mode).
- **Hidden information:** what a driver holds is sent only to that driver (`EVENT 3 ITEM_GOT` with
  `ctx.sendTo`, and the `item` field of its own-car block); everyone learns it from the public
  `EVENT 4 ITEM_USED` when it is used. `RaceGameTest.nobodyLearnsAnotherDriversItemBeforeItIsUsed` scans
  every message.

## 4b. Elimination mode (`--mode=elimination`, E-GAME-8)

- Applies to the race and the sprint; qualifying is unchanged.
- The opening lap is free. Every time the leader completes a lap from lap 2 on (including the
  final lap), the last car still running (worst progress, not finished, not out) is **out**
  (`server/.../games/Elimination.java`). Nobody goes out once only one car is left in.
- An out car leaves the track: no more sim steps, no collisions, absent from every snapshot. Its
  driver becomes a spectator (TV cameras on the cars still racing). `EVENT 5 ELIMINATED`
  (`playerId, lap, position`) is broadcast; the client shows a red "NAME OUT" lower third and "OUT"
  in the tower.
- The race is complete when every car is finished or out (then the usual 2 s `DONE_TICKS`).
- **Classification:** cars still in (finished by finish tick, then by progress) first, then the
  out cars in reverse elimination order — the first car out is last. Points as usual (§5).

## 5. Points and the championship

| Place | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Points | 25 | 18 | 15 | 12 | 10 | 8 | 6 | 4 | 2 | 1 |

`Scoring.pointsFor`. Points are added at the race classification.

**Teams and the constructors' championship (E-GAME-9).** Every driver is in one of four teams
(`PlayerInfo.team`, 0–3, sent in the PlayerInfo flags bits 2–3). The server deals seats round the
teams (seat % 4); in the lobby a driver may pick another team (`SET_TEAM`, ignored once the
championship has started). A team's total is the sum of its drivers' points
(`Scoring.teamTotals`, `Session.teamTotals()`); the standings screen shows the constructors' table
when at least one team has two drivers. Team totals are derived from driver points, so no new
message carries them. Car colours stay per seat.

**Fastest lap (E-GAME-1).** The driver with the fastest completed race lap scores **+1**
(`Scoring.FASTEST_LAP_BONUS`) if classified in the top 10 (`FASTEST_LAP_MAX_PLACE`); otherwise
nobody gets it. Equal best laps go to the better-placed driver, then the lower id
(`Scoring.fastestLapBonusHolder`, shared by server and client). The bonus is already inside the
`points` field of `PART_END` (wire unchanged); the classification shows a violet "+1 FL" chip.
Qualifying laps never score it. The champion is the highest total
after the last round; equal totals share the place (`Scoring.placementsFromScores`, competition
ranking 1, 1, 3).

## 6. Disconnects and reconnection

- A driver whose UDP goes silent for 5 s is marked disconnected; their car keeps its last input for
  a moment and then coasts (inputs become 0). They keep their seat and their points.
- A reconnecting client sends HELLO with its token and, after JOIN, receives `SESSION_START` plus
  the message for the current state: `STANDINGS`, `PART_START` (with the remaining countdown; the
  `RaceGame` resends `EVENT TRACK` and the next snapshot is a full one), `PART_END` or `SESSION_END`.
- If no connected human is left (and the championship started with humans), the server returns to LOBBY.

## 6a. Spectators (E-GAME-11)

- A client may join with **WATCH** (HELLO spectator flag). It gets no seat: an id 100–107, at most
  8 spectators (`Spectators`, `GameConstants.MAX_SPECTATORS`); a 9th is rejected "Spectators full".
- Spectators may arrive at any time, also mid-championship; after JOIN they get the same catch-up
  as a reconnecting driver (§6). They never count for readiness, the 2-driver minimum or "nobody
  left", are not in `SESSION_START` players and never score.
- They receive every session message and race event, and a snapshot per tick for the **leader's
  view**: own-car block = the current leader, remote list = every car. They view through TV
  cameras only, with a 200 ms interpolation delay (drivers 100 ms).
- They cannot drive: any INPUT_CMD (or other channel 2/3 message) from a spectator id is dropped and
  counted in `invalidMessages`. Closing TCP frees the spectator place.

## 7. Server shape

`Session` owns one `RaceGame` at a time:

```
startPart(part):
    race = new RaceGame(part, calendar[round])
    race.onStart(ctx, gridPlayers, START_COUNTDOWN_TICKS, part == QUALIFYING ? qualiSeconds * 30 : 0)
    broadcast PART_START(part, trackId, laps, countdown, duration, grid)
each tick while ON_TRACK:
    race.tick(tick); for each connected driver v: SNAPSHOT(part, tick, race.writeSnapshotFor(v))
    if race.isComplete() or ticksInState >= race.maxDurationTicks(): enterClassification()
on INPUT_CMD from p:   part byte must equal the running part, else invalidMessages++
on packet acked (tag = tick): race.onSnapshotAcked(p, tick)
enterClassification:
    placements = race.placements(); race part: points += Scoring.pointsFor(place)
    qualifying part: grid = ids sorted by placement
    broadcast PART_END(part, trackId, …, entries incl. bestLapTicks)
```

Every call into `RaceGame` is wrapped in `try/catch`; a crash ends that part with the grid order as
the classification and the championship goes on.

## 8. Client shape

| Message | Screen |
|---|---|
| `STANDINGS` | `StandingsScreen`: rows with animated points bars, "+25" chips, the next circuit drawn as a dot chain with a light running round it |
| `PART_START` | `GameScreen` hosting a `RaceView`; qualifying shows a session clock and a best-lap tower, the race shows start lights and gaps |
| `PART_END` | `ClassificationScreen`: STARTING GRID (P1…) after qualifying; positions, best laps and flying points after the race |
| `SESSION_END` | `FinalScreen`: championship podium |

Bots: `BotClient` creates a fresh `RaceBotBrain(partCode)` at every `PART_START` and finds its grid
slot from `ClientModel.grid`.
