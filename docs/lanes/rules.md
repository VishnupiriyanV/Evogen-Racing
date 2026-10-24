# Lane "rules" — E-GAME-1, E-GAME-10, E-GAME-8, E-GAME-9, E-GAME-11

Branch `lane-rules` (from `evogen-racing` a3f66f5). The merger copies these lines into `docs/STATUS.md`.

## Done

- [x] E-GAME-1 Fastest-lap bonus point
- [x] E-GAME-10 Reverse-grid sprint option
- [x] E-GAME-8 Elimination mode
- [x] E-GAME-9 Team racing

## Log

- 2026-10-24 — E-GAME-1: race classification gives +1 to the fastest race lap if that driver is in the top 10 (`Scoring.fastestLapBonusHolder`, shared by `Session` and `ClassificationScreen`); bonus rides in the existing `PART_END.points` field (wire unchanged); violet "+1 FL" chip on the classification. `SessionTest.fastestLapScoresOneExtraPoint` drives a car through `Session` (autopilot reads its own car from the SNAPSHOTs in the outbox). Live: headless server on 47140/47141, Neon, 3 bots, 3 laps: "fastest lap point: player 1 (355 ticks)", winner = player 1.
- 2026-10-24 — E-GAME-10: `--sprint=on` adds `WeekendPart.SPRINT(3)` between the qualifying classification and the race: half the race laps (min 1), grid = qualifying order with the top half reversed (`Scoring.reverseTopHalf`), points 8…1 (`Scoring.sprintPointsFor`), race grid stays the qualifying order; standings "+N" = sprint + race points. Tests: `SessionTest.sprintWeekendRunsQualifyingThenReverseGridSprintThenRace`, `sprintWithoutQualifyingReversesSeatOrder`, `ScoringTest.sprintGridReversesTheTopHalf` (2, 3, 4, 16 drivers). Live: Neon, 4 bots, `--laps=4 --sprint=on`: quali order [1,0,3,2] → sprint grid [0,1,3,2], 2 laps → race grid [1,0,3,2], 4 laps, no errors.
- 2026-10-24 — E-GAME-8: `--mode=elimination` (races and sprints): each time the leader completes lap 2, 3, … the last running car is out (`server/.../games/Elimination.java`; `RaceGame` stops simulating it, drops it from collisions and snapshots, ranks it behind every running car in reverse elimination order). New `EVENT 5 ELIMINATED {playerId, lap, position}` (broadcast; replayed to a reconnecting driver). `RaceView`: red "NAME OUT" / "YOU ARE OUT" lower third, `OUT` rows at the bottom of the tower, an out driver loses its predictor and watches on TV cameras. Tests: `RaceGameTest.eliminationRemovesLastCarEachLap` (4 cars, 4 laps: 3 out after laps 2/3/4, placements 1-2-3-4, snapshot has 0 remotes), `eliminationIsOffByDefaultAndNeverInQualifying`, `RaceCodecTest.eliminatedEventRoundTrip` (golden bytes). Live: Neon, 4 bots, `--laps=4 --mode=elimination`: players 3, 2, 0 out after laps 2, 3, 4; player 1 wins; classification {1=1, 0=2, 2=3, 3=4}; no errors.
- 2026-10-24 — E-GAME-9: `PlayerInfo.team` (0–3) in flags bits 2–3, protocol 1 → 2; server deals seats round the teams (seat % 4), lobby-only `SET_TEAM` (0x18, TCP) with range check; `Scoring.teamTotals` / `Session.teamTotals()` (constructors' championship, logged at FINAL); lobby TEAM button + `T` key and team tag per seat; standings screen constructors' table when a team has 2+ drivers; `Palette.team/teamName` (AMBER, SKY, MINT, LILAC = first four seat colours). Tests: `SessionCodecTest.playerInfoCarriesTheTeamInFlagBits2And3`, `LobbyCodecTest.setTeam`/`lobbyStateKeepsTeams`, `ScoringTest.teamTotalsSumTheDriversOfEachTeam`, `SessionTest.constructorsChampionshipSumsTeammates`. Live: Neon, 6 bots, 2 laps: constructors {0=33, 1=27, 2=10, 3=19} = sums of the drivers' points (incl. the +1 FL), no errors.

## Decisions

- E-GAME-1: the rule lives in `common` `Scoring.fastestLapBonusHolder` (file not on the card) so the client chip and the server points can never disagree. Ties on best lap go to the better-placed driver, then the lower id (we do not track who set the time first). If the fastest lap belongs to a driver outside the top 10, nobody gets the point (F1 2019–2024 rule).
- E-GAME-10: "top half" = the first ⌈n/2⌉ grid places, but at least two, so a 2-driver sprint still swaps (n=3/4: P1↔P2; n=16: P8…P1). Sprint laps are set in `RaceGame.onStart` (one line, file not on the card), sprint points/reversal in `Scoring`. The race grid is the qualifying order (the sprint does not set it). No fastest-lap point in the sprint. `ServerConfig` gained a record component `boolean sprint` (last) — merger: other lanes adding components must keep `withPorts` in step. `ClassificationScreen` treats every non-qualifying part as a scored race ("SPRINT · TRACK" title). `tools/evogen.lua` knows part 3.
- E-GAME-8: "from lap 2" = the first car goes out when the leader completes lap 2; the final lap counts too, so with laps = cars the race ends with one finisher. Nobody goes out once only one car is left in. An out car is removed from the track (not frozen in place) so it cannot block anyone. Elimination logic sits in a new `Elimination` class; `RaceGame` got small guarded hooks. `ServerConfig` gained `String mode` (`race`|`elimination`, last component, after `sprint`) — **merger: E-GAME-7 kart lane may also add `--mode`; merge into one component with values race/elimination/kart.** EVENT sub-code 5 used (my range 5–9). `BroadcastHud.setOut(row)` added (tiny, not on the card).
- E-GAME-9: **protocol bump `LobbyCodec.PROTO_VERSION` 1 → 2** (merger: E-GAME-11 below bumps again to 3; reconcile with other lanes' bumps into one final number). `PlayerInfo` record gained a 7th component `int team`; a 6-arg constructor (team 0) keeps every existing call site and golden byte unchanged, plus `withConnected(boolean)`. **`SET_TEAM` uses code 0x18** (the lane's assigned 0x18–0x1B block) although it is a TCP lobby frame — the merger may renumber it into 0x59–0x5F. Four teams (2 bits) for up to 16 drivers; default team = seat % 4 so ≤ 4 drivers are four one-driver teams (the constructors' table is then hidden as redundant). Team totals are derived from driver totals (server `Session.teamTotals()`, client `Scoring.teamTotals` on `ClientModel.scores`) — no new standings message. Car colours stay per seat (3D untouched); "team colours" are the constructor colours in the lobby tag and the standings table. Files off the card: `LobbyCodec`, `MsgType`, `LobbyEvent`, `LobbyHandler`, `PlayerSlot`, `ClientSession.setTeam`, `ClientModel`, `Palette`, `tools/evogen.lua`.

## Measurements

- E-GAME-1: none (no wire change).
- E-GAME-10: none (no new message; part byte value 3 only).
- E-GAME-8: `EVENT 5` = 1 part + 1 code + 3 B = 5 B payload, one per eliminated car; snapshots shrink as cars go out.
- E-GAME-9: 0 extra bytes (team in spare flag bits); `SET_TEAM` frame = 2 + 1 + 1 = 4 B on TCP.

## Human checks

- E-GAME-1: 🧑 the race classification shows the violet "+1 FL" chip next to the fastest-lap driver's name and the flying "+26" for a winner with the fastest lap (normal and compact 16-row layout).
- E-GAME-10: 🧑 with `--sprint=on` the client shows the sprint race (track banner, start lights) and a "SPRINT · <TRACK>" classification with points 8…1.
- E-GAME-8: 🧑 in an elimination race the "OUT" lower third appears, the out car vanishes, the tower shows `OUT` rows at the bottom, and an eliminated human switches to TV cameras with no engine sound.
- E-GAME-9: 🧑 lobby TEAM button / `T` cycles the team and every seat card's tag updates; with 5+ drivers the standings screen shows the CONSTRUCTORS chips above the next-round card without overlapping the "NEXT ROUND" label.
