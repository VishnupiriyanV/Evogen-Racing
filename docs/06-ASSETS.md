# 06 · Assets — what ships, where it came from, what could be better

**Rule:** every file is optional. The asset services generate a placeholder (or play silence) and log
`[Assets] missing: <path>` once, so the game starts and is playable with an empty `assets/` folder.
Licences and authors are in `assets/CREDITS.md`; this page is the map. Everything shipped is CC0 or
SIL OFL 1.1 (fonts), except the brand, which is original work for this project.

## 1. What is in `assets/` (about 6 MB)

```
assets/
  brand/        evogen-mark.svg  evogen-app-icon.svg  LOGO.md
    png/        evogen-stacked-1200.png  evogen-symbol-512.png  icon-512.png  icon-192.png  favicon-32.png  favicon-16.png
  fonts/        TitilliumWeb-Black.ttf  TitilliumWeb-Bold.ttf  Orbitron-Black.ttf  JetBrainsMono-Regular.ttf
  avatars/      avatar_0.png … avatar_7.png            Kenney Animal Pack portraits (no longer drawn: helmets are procedural, E-POL-3)
                helmet_0.png … helmet_7.png (optional)  white helmet art, tinted per team; absent → procedural helmet
  models/race/  raceCarWhite, grandStandCovered, overheadLights, lightPostLarge, bannerTowerGreen/Red,
                flagCheckers, pylon, tentLong, treeLarge, treeSmall,
                pitsGarage, pitsOfficeRoof (+ Textures/tankco.png)  (.obj/.mtl + Textures/)   Kenney Racing Kit
  models/pets/  pet_0 … pet_7 (.obj/.mtl + Textures/colormap.png)                               Kenney Cube Pets
  models/track/ tyre.obj/.mtl + textures/   scanned tyre for corner tyre stacks              Poly Haven
  textures/track/ asphalt.jpg  grass.jpg  gravel.jpg  concrete.jpg   photo-scanned surfaces   Poly Haven
  textures/sky/ night.jpg (4096 × 2048 panorama)                                              Poly Haven
  particles/    spark.png  star.png  circle.png  smoke.png                                       Kenney Particle Pack
  sfx/          hover select back ready countdown go coin thud finish checkpoint win_jingle lose_jingle
                engine engine_low engine_mid engine_high tyre   (.ogg)   domasx2 engine loops, BigSoundBank tyre
  music/        menu.ogg  lobby.ogg  race.ogg                                                   Juhani Junkala chiptunes
  CREDITS.md
packaging/      evogen.png (512)  evogen.ico (16/32/48/256)  evogen.icns (128–1024)   installer icons
```

Paths are constants in `evogen.client.services.AssetPaths` and the `Sfx` enum; do not rename files
without changing those.

## 2. How each kind is used

| Kind | Loaded by | Fallback when missing |
|---|---|---|
| Fonts | `Fonts` (FreeType, generated at 2×) | a system TTF through FreeType, then libGDX's built-in font |
| Brand PNGs | `Assets` (mipmapped), `BaseScreen.drawBrandLogo`, launcher window icon | "EVOGEN RACING" drawn as text; default window icon |
| Helmets, particles | `Assets.texture` (`avatars/helmet_<i>.png`, optional) | procedural helmet in the seat colour + badge; procedural glow dots |
| 3D models | `Models.file` (libGDX `ObjLoader`, V flipped) | boxes in the team colour (cars), nothing (scenery) |
| Track surfaces | `Assets.tiled` (mipmapped, repeating) → `RaceTextures`; photo textures are tiled tighter (`TrackDressing.PHOTO_*_TILE`) | `RaceTextures` generates grass, asphalt and gravel; walls go flat grey |
| Night sky | generated in `RaceTextures.nightSky` (gradient + stars) on an unlit inward sphere drawn first by `Scene3D`; `textures/sky/night.jpg` is no longer drawn (2026-11-16) | none needed |
| Tyre stacks | `Models.file(AssetPaths.MODEL_TYRE)`, 3-high stacks on the outside of gravel-trap corners (max 18) | none |
| Pit building | `AssetPaths.MODEL_PIT_GARAGE` / `MODEL_PIT_OFFICE` (Kenney Racing Kit, CC0), one garage per paddock row behind the barrier, an office at each end (`RaceScene3D.buildPaddock`, qualifying only) | the paddock strip and painted garage boxes without buildings |
| Sounds | `Audio.play`, `Audio.loop` for the engine layers and `tyre` (`EngineSound` crossfades `engine_low/mid/high`) | silence; any engine layer missing → the single `engine.ogg`, also missing → silence |
| Music | `Audio.music` (crossfade 0.5 s) | silence |

Multi-material Kenney OBJ files must have one group per material for libGDX's loader;
`tools/split_obj_groups.py` fixes a file that renders with one colour.

glTF models (Poly Haven, Sketchfab, itch.io) are converted with `tools/gltf2obj.py model.gltf
assets/models/<dir>/<name>.obj` (positions, normals, UVs, base-colour texture; node transforms applied).
Copy the base-colour texture into the `textures/` folder next to the OBJ. Keep models light: every
instance is drawn every frame and again for the shadow map.

## 3. Brand

The mark, app icon and wordmark are described in `assets/brand/LOGO.md`. To change the logo, edit the
SVG masters, then re-export: `rsvg-convert` for the PNG sizes, ImageMagick with the TTFs in
`assets/fonts` for the stacked wordmark, `magick … packaging/evogen.ico` for Windows, and a short
script that wraps PNGs in the ICNS container for macOS (ImageMagick cannot write `.icns`). Keep the
stacked PNG's layout (mark in x 470–730 / y 20–280, wordmark from y 318): the menu crops those regions.

## 4. Sound notes

- The engine is three domasx2 loops played together (task E-POL-2): `engine_low.ogg` = `loop_0`
  (0.86 s), `engine_mid.ogg` = `loop_2` (0.68 s), `engine_high.ogg` = `loop_5` (0.63 s), mono Ogg Vorbis q5.
  `EngineSound` crossfades them by speed (fraction of `CarSim.MAX_SPEED`): low 0–40 %, mid 30–80 %,
  high 70 %+, equal-power (sine/cosine) over each 10 % overlap; each layer's pitch sweeps only
  0.8–1.3 across its own band.
- `sfx/engine.ogg` (also `loop_2`) is the fallback when any layer is missing: one loop pitched from 0.6 to
  about 2.0 with speed. libGDX caps pitch at 0.5–2.0, which is why a single loop sounds thin at the top.
- `sfx/tyre.ogg` is 1.5 s cut from BigSoundBank #0500 with 40 ms fades so it loops without clicks.
- Music is Ogg Vorbis q4 so the client zip stays small; keep new tracks under about 1 MB each.

## 5. Suggested downloads (optional)

None of these are needed. Each would make the game look or sound more like a racing game; check the
licence on the page before adding a file, add it to `assets/CREDITS.md`, and keep the target name.

| Improvement | Where to look | Licence to look for | Target |
|---|---|---|---|
| Racing music (electronic / synthwave instead of chiptune) | opengameart.org, filter *Music* + licence CC0; freemusicarchive.org (check each track) | CC0 (CC-BY is fine if credited) | `music/race.ogg`, `music/menu.ogg`, `music/lobby.ogg` |
| A realistic race car (the biggest remaining visual gap) | no modern F1 car was found that is both CC0 and downloadable without an account. Closest: the CC0 retro open-wheeler "f2002" on itch.io (som-natalino.itch.io/low, manual download); TurboSquid's free F1 models (check each licence); Sketchfab CC-BY cars (account needed, credit the author). Convert with `tools/gltf2obj.py`, keep it under ~20k triangles, name the body material `grey` so team colours apply | CC0, or CC-BY with credit | `models/race/raceCarWhite.obj` (replace) |
| More car shapes per team | Kenney **Car Kit** (kenney.nl/assets/car-kit) — includes race cars in OBJ | CC0 | `models/cars/` + a model choice per team |
| Tyre stacks, barriers | Kenney **Racing Kit** has more pieces than we ship (kenney.nl/assets/racing-kit) | CC0 | `models/race/` |
| Hand-drawn driver helmets (procedural ones ship since E-POL-3) | no verified CC0 helmet set yet; draw white art facing right on a transparent square | CC0 / OFL | `avatars/helmet_0..7.png` |
| Crowd / ambience bed under the race | opengameart.org or freesound.org, *ambience* + CC0 | CC0 | `sfx/crowd.ogg` (loop) |
| Collision and kerb sounds | Kenney **Impact Sounds** (kenney.nl/assets/impact-sounds), already the source of `thud` | CC0 | `sfx/kerb.ogg`, `sfx/crash.ogg` |

Fallbacks still apply to everything added later: a missing or broken file must never stop the game.

## Custom tracks (E-GAME-6)

`tracks/*.trk` are plain-text circuit files (format in `docs/race/race-netcode.md` §17), not assets:
the server reads them at start-up and sends them to clients as TRACK_DATA. `tracks/kidney.trk` is
the shipped example; the folder may be empty or missing.

## Rain loop (E-GAME-5)

`sfx/rain.ogg` (6 s, mono, 44.1 kHz) was generated for this project with ffmpeg from pink + white
noise (`anoisesrc`, high-pass 350 Hz, low-pass 7 kHz): no third-party material, CC0. Played as a loop
on wet tracks; if it is missing the game is silent there, like every other sound.
- Roadside boards and crowd are generated at runtime (RaceTextures.panels / crowd); no files needed.
- `textures/race/ads.png` (3072 × 64, six 512 × 64 ads): mock roadside ads for invented businesses (Kaapi Kadai, Namma Ooru Dosai, Chai Chuski, Vega Tyres, Tez Chalo Energy, Madras Mithai) in Tamil and Hindi with an English line. Drawn by `java tools/MakeAds.java`; text set in Noto Sans (SIL Open Font License). Missing file → generated abstract boards. The names are invented and not checked against real trademarks.
