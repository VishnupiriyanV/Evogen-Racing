# Lane "rules" — E-GAME-1, E-GAME-10, E-GAME-8, E-GAME-9, E-GAME-11

Branch `lane-rules` (from `evogen-racing` a3f66f5). The merger copies these lines into `docs/STATUS.md`.

## Done

- [x] E-GAME-1 Fastest-lap bonus point
- [x] E-GAME-10 Reverse-grid sprint option

## Log

- 2026-10-24 — E-GAME-1: race classification gives +1 to the fastest race lap if that driver is in the top 10 (`Scoring.fastestLapBonusHolder`, shared by `Session` and `ClassificationScreen`); bonus rides in the existing `PART_END.points` field (wire unchanged); violet "+1 FL" chip on the classification. `SessionTest.fastestLapScoresOneExtraPoint` drives a car through `Session` (autopilot reads its own car from the SNAPSHOTs in the outbox). Live: headless server on 47140/47141, Neon, 3 bots, 3 laps: "fastest lap point: player 1 (355 ticks)", winner = player 1.
- 2026-10-24 — E-GAME-10: `--sprint=on` adds `WeekendPart.SPRINT(3)` between the qualifying classification and the race: half the race laps (min 1), grid = qualifying order with the top half reversed (`Scoring.reverseTopHalf`), points 8…1 (`Scoring.sprintPointsFor`), race grid stays the qualifying order; standings "+N" = sprint + race points. Tests: `SessionTest.sprintWeekendRunsQualifyingThenReverseGridSprintThenRace`, `sprintWithoutQualifyingReversesSeatOrder`, `ScoringTest.sprintGridReversesTheTopHalf` (2, 3, 4, 16 drivers). Live: Neon, 4 bots, `--laps=4 --sprint=on`: quali order [1,0,3,2] → sprint grid [0,1,3,2], 2 laps → race grid [1,0,3,2], 4 laps, no errors.

## Decisions

- E-GAME-1: the rule lives in `common` `Scoring.fastestLapBonusHolder` (file not on the card) so the client chip and the server points can never disagree. Ties on best lap go to the better-placed driver, then the lower id (we do not track who set the time first). If the fastest lap belongs to a driver outside the top 10, nobody gets the point (F1 2019–2024 rule).
- E-GAME-10: "top half" = the first ⌈n/2⌉ grid places, but at least two, so a 2-driver sprint still swaps (n=3/4: P1↔P2; n=16: P8…P1). Sprint laps are set in `RaceGame.onStart` (one line, file not on the card), sprint points/reversal in `Scoring`. The race grid is the qualifying order (the sprint does not set it). No fastest-lap point in the sprint. `ServerConfig` gained a record component `boolean sprint` (last) — merger: other lanes adding components must keep `withPorts` in step. `ClassificationScreen` treats every non-qualifying part as a scored race ("SPRINT · TRACK" title). `tools/evogen.lua` knows part 3.

## Measurements

- E-GAME-1: none (no wire change).
- E-GAME-10: none (no new message; part byte value 3 only).

## Human checks

- E-GAME-1: 🧑 the race classification shows the violet "+1 FL" chip next to the fastest-lap driver's name and the flying "+26" for a winner with the fastest lap (normal and compact 16-row layout).
- E-GAME-10: 🧑 with `--sprint=on` the client shows the sprint race (track banner, start lights) and a "SPRINT · <TRACK>" classification with points 8…1.
