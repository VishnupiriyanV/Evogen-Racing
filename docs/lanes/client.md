# Lane: client (E-POL-1..3, E-PLAT-1..4)

## Done
- [x] E-POL-1 Prediction on/off debug key

## Log
- 2026-10-24 — E-POL-1: **P** on track toggles `DebugFlags.predictionOff` (pink toast). When off, `RaceView` keeps predicting and sending inputs but draws/follows `predictor.lastAuthoritative` (car, chase/TV camera, minimap dot). CSV gains a 27th column `prediction` (`on`/`off`). `./gradlew build` green.

## Decisions
- E-POL-1: P is handled in `GlobalKeys` only when `targetScreen()` is a `GameScreen`, so typing a P in the connect/name text fields never toggles it. The CSV column is written by `EvogenGame.writeCsvRow` from `debug.predictionOff` (also outside the track, where it is just the current setting); `CsvLogger` (netclient) header/COLUMNS changed — the card says "add a column to the CSV row", which lives there. Appended last so existing column indices in `tools/plot.py` stay valid.
- E-POL-1: the authoritative pose is drawn as-is (no interpolation between snapshots) — the point of the experiment is to feel the raw round trip.

## Measurements

## Human checks
- E-POL-1: at the `wifi` preset (F5, 150 ms) the car visibly lags key presses with P → OFF and not with P → ON.
- E-POL-1: F7 capture while toggling P; the CSV `prediction` column shows both `on` and `off`.
