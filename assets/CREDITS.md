# Credits

## Fonts (SIL Open Font License 1.1)
- Titillium Web Black and Bold — Accademia di Belle Arti di Urbino (github.com/google/fonts, ofl/titilliumweb);
  titles, buttons and body text
- Orbitron — Matt McInerney (ofl/orbitron; static Black 900 cut from the variable font with fontTools); HUD and wordmark
- JetBrains Mono — JetBrains (github.com/JetBrains/JetBrainsMono); diagnostics and lap times

## Art (CC0 1.0, Kenney — kenney.nl)
- Racing Kit — models/race/: raceCarWhite (every car, tinted per team in code), grandStandCovered,
  overheadLights, lightPostLarge, bannerTowerGreen, bannerTowerRed, flagCheckers, pylon, tentLong,
  treeLarge, treeSmall (+ Textures)
- Cube Pets — models/pets/pet_0..7 (drivers on the championship podium)
- Animal Pack Remastered — avatars/avatar_0..7.png (driver portraits: duck, penguin, frog, panda, pig, rabbit, monkey, bear)
- Particle Pack — particles/spark.png (spark_05), star.png (star_06), circle.png (circle_05), smoke.png (smoke_04)

## Photo textures, sky and scanned models (CC0 1.0, Poly Haven — polyhaven.com)
- textures/track/asphalt.jpg — "Asphalt Track" (asphalt_track), 1k diffuse, brightened (+50 %) and slightly desaturated
- textures/track/grass.jpg — "Leafy Grass" (leafy_grass), 1k diffuse, shifted greener for a mown circuit lawn
- textures/track/gravel.jpg — "Gravel Floor" (gravel_floor), 1k diffuse resized to 512 px (gravel traps)
- textures/track/concrete.jpg — "Brushed Concrete" (brushed_concrete), 1k diffuse resized to 512 px (barrier walls)
- textures/sky/night.jpg — HDRI "Moonless Golf" (moonless_golf), Poly Haven's tonemapped JPG resized to 4096 × 2048
- models/track/tyre.obj — "Old Tyre" (old_tyre), 1k glTF converted with tools/gltf2obj.py; texture resized to 512 px

## Brand (original, made for this project)
- assets/brand/: the Evogen Racing mark and app icon (SVG masters, PNG exports) and packaging/evogen.{png,ico,icns}.
  The wordmark is set in Orbitron Black and Titillium Web Black. See brand/LOGO.md.

## Audio
- Engine — domasx2, "Racing car engine sound loops" (opengameart.org/content/racing-car-engine-sound-loops),
  CC0 1.0; sfx/engine.ogg is loop_2, converted to Ogg Vorbis (single-loop fallback); the layered engine uses
  sfx/engine_low.ogg (loop_0), engine_mid.ogg (loop_2) and engine_high.ogg (loop_5), converted to Ogg Vorbis q5
  with ffmpeg and crossfaded by speed in code.
- Tyres — BigSoundBank #0500 "Tire squeal" (bigsoundbank.com/tire-squeal-s0500.html), CC0 1.0;
  sfx/tyre.ogg is 1.5 s cut from 4.05 s with 40 ms fades, played as a loop when cornering hard.
- Kenney (kenney.nl), CC0 1.0: UI Audio — hover (rollover2); Interface Sounds — select (select_002),
  back (back_002), ready (confirmation_001); Digital Audio — countdown (tone1), go (highUp),
  checkpoint (powerUp4); Impact Sounds — thud (impactSoft_heavy_001); Casino Audio — coin (chips-collide-2);
  Music Jingles — finish (jingles_NES03), win_jingle (jingles_SAX00), lose_jingle (jingles_SAX10)

## Music (CC0 1.0)
- MintoDog (opengameart.org), CC0 1.0, loudness-normalised (EBU R128, -10 LUFS) and re-encoded to Ogg Vorbis q3
  with ffmpeg:
  - menu.ogg — "Racing Game Menu" (opengameart.org/content/racing-game-menu), racing_game_menu_bpm165; menu and podium
  - lobby.ogg — "Darkness Road" (opengameart.org/content/darkness-road), darkness_road_bpm165; lobby, standings
    and classifications
  - race.ogg — "Pure Raceway" (opengameart.org/content/pure-raceway), pure_raceway_bpm160; on track
- Replaced 2026-11-26: Juhani Junkala's "5 Chiptunes (Action)" (CC0), which read as a party game.

## Car (CC0 1.0)
- som_natalino, "f2002" (som-natalino.itch.io/low): models/race/f2002/ — scaled to game size, turned 180°,
  unbranded livery ("no branding.png") resized to 1024 px; red paint recoloured per team at runtime

## Circuit layouts (LGPL-3.0)
- TUMFTM racetrack-database (github.com/TUMFTM/racetrack-database): real centrelines of Monza, Spa,
  Silverstone, Spielberg, Budapest (Hungaroring), Catalunya (Barcelona), Melbourne and Austin, resampled and scaled by tools/import_track.py into Tracks.java (the data keeps its LGPL-3.0 licence)

- sfx/rain.ogg — generated for Evogen Racing with ffmpeg (filtered pink/white noise), CC0.
