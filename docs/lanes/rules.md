# Lane "rules" — E-GAME-1, E-GAME-10, E-GAME-8, E-GAME-9, E-GAME-11

Branch `lane-rules` (from `evogen-racing` a3f66f5). The merger copies these lines into `docs/STATUS.md`.

## Done

- [x] E-GAME-1 Fastest-lap bonus point
- [x] E-GAME-10 Reverse-grid sprint option
- [x] E-GAME-8 Elimination mode

## Log

- 2026-10-24 — E-GAME-1: race classification gives +1 to the fastest race lap if that driver is in the top 10 (`Scoring.fastestLapBonusHolder`, shared by `Session` and `ClassificationScreen`); bonus rides in the existing `PART_END.points` field (wire unchanged); violet "+1 FL" chip on the classification. `SessionTest.fastestLapScoresOneExtraPoint` drives a car through `Session` (autopilot reads its own car from the SNAPSHOTs in the outbox). Live: headless server on 47140/47141, Neon, 3 bots, 3 laps: "fastest lap point: player 1 (355 ticks)", winner = player 1.
- 2026-10-24 — E-GAME-10: `--sprint=on` adds `WeekendPart.SPRINT(3)` between the qualifying classification and the race: half the race laps (min 1), grid = qualifying order with the top half reversed (`Scoring.reverseTopHalf`), points 8…1 (`Scoring.sprintPointsFor`), race grid stays the qualifying order; standings "+N" = sprint + race points. Tests: `SessionTest.sprintWeekendRunsQualifyingThenReverseGridSprintThenRace`, `sprintWithoutQualifyingReversesSeatOrder`, `ScoringTest.sprintGridReversesTheTopHalf` (2, 3, 4, 16 drivers). Live: Neon, 4 bots, `--laps=4 --sprint=on`: quali order [1,0,3,2] → sprint grid [0,1,3,2], 2 laps → race grid [1,0,3,2], 4 laps, no errors.
- 2026-10-24 — E-GAME-8: `--mode=elimination` (races and sprints): each time the leader completes lap 2, 3, … the last running car is out (`server/.../games/Elimination.java`; `RaceGame` stops simulating it, drops it from collisions and snapshots, ranks it behind every running car in reverse elimination order). New `EVENT 5 ELIMINATED {playerId, lap, position}` (broadcast; replayed to a reconnecting driver). `RaceView`: red "NAME OUT" / "YOU ARE OUT" lower third, `OUT` rows at the bottom of the tower, an out driver loses its predictor and watches on TV cameras. Tests: `RaceGameTest.eliminationRemovesLastCarEachLap` (4 cars, 4 laps: 3 out after laps 2/3/4, placements 1-2-3-4, snapshot has 0 remotes), `eliminationIsOffByDefaultAndNeverInQualifying`, `RaceCodecTest.eliminatedEventRoundTrip` (golden bytes). Live: Neon, 4 bots, `--laps=4 --mode=elimination`: players 3, 2, 0 out after laps 2, 3, 4; player 1 wins; classification {1=1, 0=2, 2=3, 3=4}; no errors.

## Decisions

- E-GAME-1: the rule lives in `common` `Scoring.fastestLapBonusHolder` (file not on the card) so the client chip and the server points can never disagree. Ties on best lap go to the better-placed driver, then the lower id (we do not track who set the time first). If the fastest lap belongs to a driver outside the top 10, nobody gets the point (F1 2019–2024 rule).
- E-GAME-10: "top half" = the first ⌈n/2⌉ grid places, but at least two, so a 2-driver sprint still swaps (n=3/4: P1↔P2; n=16: P8…P1). Sprint laps are set in `RaceGame.onStart` (one line, file not on the card), sprint points/reversal in `Scoring`. The race grid is the qualifying order (the sprint does not set it). No fastest-lap point in the sprint. `ServerConfig` gained a record component `boolean sprint` (last) — merger: other lanes adding components must keep `withPorts` in step. `ClassificationScreen` treats every non-qualifying part as a scored race ("SPRINT · TRACK" title). `tools/evogen.lua` knows part 3.
- E-GAME-8: "from lap 2" = the first car goes out when the leader completes lap 2; the final lap counts too, so with laps = cars the race ends with one finisher. Nobody goes out once only one car is left in. An out car is removed from the track (not frozen in place) so it cannot block anyone. Elimination logic sits in a new `Elimination` class; `RaceGame` got small guarded hooks. `ServerConfig` gained `String mode` (`race`|`elimination`, last component, after `sprint`) — **merger: E-GAME-7 kart lane may also add `--mode`; merge into one component with values race/elimination/kart.** EVENT sub-code 5 used (my range 5–9). `BroadcastHud.setOut(row)` added (tiny, not on the card).

## Measurements

- E-GAME-1: none (no wire change).
- E-GAME-10: none (no new message; part byte value 3 only).
- E-GAME-8: `EVENT 5` = 1 part + 1 code + 3 B = 5 B payload, one per eliminated car; snapshots shrink as cars go out.

## Human checks

- E-GAME-1: 🧑 the race classification shows the violet "+1 FL" chip next to the fastest-lap driver's name and the flying "+26" for a winner with the fastest lap (normal and compact 16-row layout).
- E-GAME-10: 🧑 with `--sprint=on` the client shows the sprint race (track banner, start lights) and a "SPRINT · <TRACK>" classification with points 8…1.
- E-GAME-8: 🧑 in an elimination race the "OUT" lower third appears, the out car vanishes, the tower shows `OUT` rows at the bottom, and an eliminated human switches to TV cameras with no engine sound.
