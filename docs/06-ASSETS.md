# 06 · Assets — what ships, where it came from, what could be better

**Rule:** every file is optional. The asset services generate a placeholder (or play silence) and log
`[Assets] missing: <path>` once, so the game starts and is playable with an empty `assets/` folder.
Licences and authors are in `assets/CREDITS.md`; this page is the map. Everything shipped is CC0 or
SIL OFL 1.1 (fonts), except the brand, which is original work for this project.

## 1. What is in `assets/` (about 4 MB)

```
assets/
  brand/        evogen-mark.svg  evogen-app-icon.svg  LOGO.md
    png/        evogen-stacked-1200.png  evogen-symbol-512.png  icon-512.png  icon-192.png  favicon-32.png  favicon-16.png
  fonts/        TitilliumWeb-Black.ttf  TitilliumWeb-Bold.ttf  Orbitron-Black.ttf  JetBrainsMono-Regular.ttf
  avatars/      avatar_0.png … avatar_7.png            driver portraits (Kenney Animal Pack Remastered)
  models/race/  raceCarWhite, grandStandCovered, overheadLights, lightPostLarge, bannerTowerGreen/Red,
                flagCheckers, pylon, tentLong, treeLarge, treeSmall  (.obj/.mtl + Textures/)   Kenney Racing Kit
  models/pets/  pet_0 … pet_7 (.obj/.mtl + Textures/colormap.png)                               Kenney Cube Pets
  particles/    spark.png  star.png  circle.png  smoke.png                                       Kenney Particle Pack
  sfx/          hover select back ready countdown go coin thud finish checkpoint win_jingle lose_jingle
                engine tyre   (.ogg)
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
| Avatars, particles | `Assets.texture` | coloured circle with a letter; procedural glow dots |
| 3D models | `Models.file` (libGDX `ObjLoader`, V flipped) | boxes in the team colour (cars), nothing (scenery) |
| Track surfaces | none — `RaceTextures` generates grass, asphalt, kerbs, gravel | always procedural |
| Sounds | `Audio.play`, `Audio.loop` for `engine` and `tyre` | silence |
| Music | `Audio.music` (crossfade 0.5 s) | silence |

Multi-material Kenney OBJ files must have one group per material for libGDX's loader;
`tools/split_obj_groups.py` fixes a file that renders with one colour.

## 3. Brand

The mark, app icon and wordmark are described in `assets/brand/LOGO.md`. To change the logo, edit the
SVG masters, then re-export: `rsvg-convert` for the PNG sizes, ImageMagick with the TTFs in
`assets/fonts` for the stacked wordmark, `magick … packaging/evogen.ico` for Windows, and a short
script that wraps PNGs in the ICNS container for macOS (ImageMagick cannot write `.icns`). Keep the
stacked PNG's layout (mark in x 470–730 / y 20–280, wordmark from y 318): the menu crops those regions.

## 4. Sound notes

- `sfx/engine.ogg` is one 0.68 s loop (domasx2's `loop_2`). `RaceView` pitches it from 0.6 to about 2.0
  with speed. libGDX caps pitch at 0.5–2.0, which is why a single loop starts to sound thin at the top.
- `sfx/tyre.ogg` is 1.5 s cut from BigSoundBank #0500 with 40 ms fades so it loops without clicks.
- Music is Ogg Vorbis q4 so the client zip stays small; keep new tracks under about 1 MB each.

## 5. Suggested downloads (optional)

None of these are needed. Each would make the game look or sound more like a racing game; check the
licence on the page before adding a file, add it to `assets/CREDITS.md`, and keep the target name.

| Improvement | Where to look | Licence to look for | Target |
|---|---|---|---|
| Racing music (electronic / synthwave instead of chiptune) | opengameart.org, filter *Music* + licence CC0; freemusicarchive.org (check each track) | CC0 (CC-BY is fine if credited) | `music/race.ogg`, `music/menu.ogg`, `music/lobby.ogg` |
| Engine with several RPM layers (crossfade instead of extreme pitch) | the remaining domasx2 loops (`loop_0` … `loop_5`, opengameart.org/content/racing-car-engine-sound-loops) are already CC0 and pitched differently; code would crossfade 2–3 of them (task E-POL-2) | CC0 | `sfx/engine_low.ogg`, `engine_mid.ogg`, `engine_high.ogg` |
| More car shapes per team | Kenney **Car Kit** (kenney.nl/assets/car-kit) — includes race cars in OBJ | CC0 | `models/cars/` + a model choice per team |
| Pit lane, tyre stacks, barriers | Kenney **Racing Kit** has more pieces than we ship (kenney.nl/assets/racing-kit) | CC0 | `models/race/` |
| Driver helmets instead of animal portraits | no verified CC0 helmet set yet; alternatively draw helmets procedurally in the team colour (task E-POL-3) | CC0 / OFL | `avatars/helmet_0..7.png` |
| Crowd / ambience bed under the race | opengameart.org or freesound.org, *ambience* + CC0 | CC0 | `sfx/crowd.ogg` (loop) |
| Collision and kerb sounds | Kenney **Impact Sounds** (kenney.nl/assets/impact-sounds), already the source of `thud` | CC0 | `sfx/kerb.ogg`, `sfx/crash.ogg` |

Fallbacks still apply to everything added later: a missing or broken file must never stop the game.
