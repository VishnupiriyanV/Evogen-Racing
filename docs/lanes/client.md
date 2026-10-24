# Lane: client (E-POL-1..3, E-PLAT-1..4)

## Done
- [x] E-POL-1 Prediction on/off debug key
- [x] E-POL-2 Layered engine sound
- [x] E-POL-3 Team helmets instead of animal portraits

## Log
- 2026-10-24 — E-POL-1: **P** on track toggles `DebugFlags.predictionOff` (pink toast). When off, `RaceView` keeps predicting and sending inputs but draws/follows `predictor.lastAuthoritative` (car, chase/TV camera, minimap dot). CSV gains a 27th column `prediction` (`on`/`off`). `./gradlew build` green.
- 2026-10-24 — E-POL-2: new `EngineSound` starts `engine_low/mid/high.ogg` (domasx2 loop_0/2/5, CC0, downloaded from opengameart and converted with ffmpeg) together and crossfades them by speed (low 0–40 %, mid 30–80 %, high 70 %+, equal-power over each 10 % overlap, per-layer pitch 0.8–1.3); any missing layer → old single `engine.ogg`. `RaceView.updateEngineSound` delegates to it. `./gradlew build` green.
- 2026-10-24 — E-POL-3: `AvatarRenderer` draws a procedural side-view helmet (shell in seat colour, visor, gloss, one of 8 stripe patterns picked by `avatarIdx`) with the seat's shape badge on the shell; `TextureFactory` generates the masks (128 px, 4×4 supersampled). `avatars/helmet_<i>.png` replaces it, tinted, when present. Podium shows a helmet next to each name. `./gradlew build` green.

## Decisions
- E-POL-1: P is handled in `GlobalKeys` only when `targetScreen()` is a `GameScreen`, so typing a P in the connect/name text fields never toggles it. The CSV column is written by `EvogenGame.writeCsvRow` from `debug.predictionOff` (also outside the track, where it is just the current setting); `CsvLogger` (netclient) header/COLUMNS changed — the card says "add a column to the CSV row", which lives there. Appended last so existing column indices in `tools/plot.py` stay valid.
- E-POL-1: the authoritative pose is drawn as-is (no interpolation between snapshots) — the point of the experiment is to feel the raw round trip.
- E-POL-2: the layer logic lives in a new class `core/.../games/race/EngineSound.java` (not on the card's list) so the `RaceView` edit stays three lines. Speed is smoothed instead of pitch (same `SOUND_SMOOTHING` factor), so all three layers move together. `engine_mid.ogg` is the same loop as `engine.ogg`; kept both so the fallback works when only the layer files are deleted.
- E-POL-3: two small additions outside the card's list: `AssetPaths.helmet(int)` (paths live there by rule) and one line in `FinalScreen` drawing a 28 px helmet beside each podium name, because the podium otherwise only shows the 3D Cube Pets and the card asks for helmets on the podium. The 3D pets (menu/podium mascots) and the old `avatar_*.png` preload were left alone. The `AvatarRenderer(tex, assets, fonts)` constructor signature is unchanged (fonts now unused) so `EvogenGame` needs no edit. Stripe colour is white, or `BG_DEEP` on light shells (luma > 0.62); the badge is light with a dark outline so it reads on any stripe.

## Measurements

## Human checks
- E-POL-1: at the `wifi` preset (F5, 150 ms) the car visibly lags key presses with P → OFF and not with P → ON.
- E-POL-1: F7 capture while toggling P; the CSV `prediction` column shows both `on` and `off`.
- E-POL-2: accelerate from the grid to top speed (and through DRS) — the engine sounds continuous, no audible layer switch, nothing chipmunked.
- E-POL-2: rename `assets/sfx` away and start the client — silent but playable; delete only `engine_high.ogg` — the single `engine.ogg` note comes back.
- E-POL-3: lobby, connect picker, standings, classification and podium show helmets; two drivers with the same colour (seats 0 and 16 never coexist, so check via colour-blind sim or seats 0/4 with similar hues) are told apart by the badge shape; a `helmet_0.png` dropped into `assets/avatars` is used and tinted.
