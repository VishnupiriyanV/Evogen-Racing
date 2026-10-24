# Lane "rules" — E-GAME-1, E-GAME-10, E-GAME-8, E-GAME-9, E-GAME-11

Branch `lane-rules` (from `evogen-racing` a3f66f5). The merger copies these lines into `docs/STATUS.md`.

## Done

- [x] E-GAME-1 Fastest-lap bonus point

## Log

- 2026-10-24 — E-GAME-1: race classification gives +1 to the fastest race lap if that driver is in the top 10 (`Scoring.fastestLapBonusHolder`, shared by `Session` and `ClassificationScreen`); bonus rides in the existing `PART_END.points` field (wire unchanged); violet "+1 FL" chip on the classification. `SessionTest.fastestLapScoresOneExtraPoint` drives a car through `Session` (autopilot reads its own car from the SNAPSHOTs in the outbox). Live: headless server on 47140/47141, Neon, 3 bots, 3 laps: "fastest lap point: player 1 (355 ticks)", winner = player 1.

## Decisions

- E-GAME-1: the rule lives in `common` `Scoring.fastestLapBonusHolder` (file not on the card) so the client chip and the server points can never disagree. Ties on best lap go to the better-placed driver, then the lower id (we do not track who set the time first). If the fastest lap belongs to a driver outside the top 10, nobody gets the point (F1 2019–2024 rule).

## Measurements

- E-GAME-1: none (no wire change).

## Human checks

- E-GAME-1: 🧑 the race classification shows the violet "+1 FL" chip next to the fastest-lap driver's name and the flying "+26" for a winner with the fastest lap (normal and compact 16-row layout).
