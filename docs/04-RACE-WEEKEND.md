# 04 · Race weekend and championship

Evogen Racing has one game: racing. A **championship** is a calendar of tracks; every track is a
**race weekend** of two parts — qualifying, then the race. This document is the rule book. The
netcode for the car on track is in `docs/race/race-netcode.md`; the bytes are in `docs/03-PROTOCOL.md`.

## 1. Words

| Word | Meaning |
|---|---|
| Calendar | ordered list of track ids, from `--calendar` (default `monza,spa,silverstone`; nine tracks in `Tracks.ALL`) or the host's track chips |
| Round | one track of the calendar (1-based on the wire) |
| Part | `WeekendPart`: QUALIFYING (code 1) or RACE (code 2) |
| Grid | player ids in starting order; index = grid slot = start position on the track (`Track.startX/Y[slot]`) |
| Classification | the ordered result of one part |

## 2. Flow

```
LOBBY → COUNTDOWN (3 s) → for each round:
          STANDINGS (6 s)            championship table + next track card
          ON_TRACK  qualifying       countdown 3 s + qualifying clock (--quali-seconds, default 60 s)
          CLASSIFICATION (6 s)       qualifying result = the grid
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
- When the first car finishes, the others have 20 s (`FINISHING_TICKS = 600`). Hard cap 150 s.
- **Classification:** finished cars by finish tick; unfinished by progress. Lap times are also timed
  and the fastest lap is shown in violet on the classification screen; it scores a bonus point (§5).

## 5. Points and the championship

| Place | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Points | 25 | 18 | 15 | 12 | 10 | 8 | 6 | 4 | 2 | 1 |

`Scoring.pointsFor`. Points are added at the race classification.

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
