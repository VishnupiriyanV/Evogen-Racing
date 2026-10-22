# 06 · Assets — what to download, from where, renamed to what

**Rule:** every file below is optional. The asset services generate a placeholder (or play silence)
and log `[Assets] missing: <path> (using fallback)` once. So you can build everything first and drop
assets in at any time — the game picks them up on next launch.

**Your job (≈ 20–30 minutes):** download the packs, copy the chosen files into the repo's `assets/`
folder **with exactly the target names below**, and fill in `assets/CREDITS.md`. The agent never
downloads assets. Kenney packs are CC0 (credit appreciated, not required); fonts are SIL OFL 1.1.

## 1. Folder layout (target)

```
assets/
  fonts/        LilitaOne-Regular.ttf  Nunito-ExtraBold.ttf  Orbitron-Black.ttf  JetBrainsMono-Regular.ttf
  avatars/      avatar_0.png … avatar_7.png
  particles/    spark.png  star.png  circle.png  smoke.png
  goldrush/     dirt.png  hole.png  gold_big.png  gold_bar.png  nugget.png  pebbles.png  tnt.png  pickaxe.png
  roulette/     felt.png (optional texture)  crown.png
  icons/        game_1.png … game_5.png  crown.png
  sfx/          hover select back ready countdown go turn click spin bang verify tick dig coin thud boom finish checkpoint win_jingle lose_jingle  (.ogg)
  music/        lobby.ogg  race.ogg
  CREDITS.md
```

## 2. Fonts (Google Fonts, SIL Open Font License)

Download the family zip; use the file from its **`static/`** folder (FreeType uses a variable font's
default weight, which is not the one we want).

| Target | Family page | File in zip |
|---|---|---|
| `fonts/LilitaOne-Regular.ttf` | https://fonts.google.com/specimen/Lilita+One | `LilitaOne-Regular.ttf` |
| `fonts/Nunito-ExtraBold.ttf` | https://fonts.google.com/specimen/Nunito | `static/Nunito-ExtraBold.ttf` |
| `fonts/Orbitron-Black.ttf` | https://fonts.google.com/specimen/Orbitron | `static/Orbitron-Black.ttf` |
| `fonts/JetBrainsMono-Regular.ttf` | https://fonts.google.com/specimen/JetBrains+Mono | `static/JetBrainsMono-Regular.ttf` |

Fallback: libGDX's built-in font, scaled. Works, looks plain — fonts are the single biggest visual
upgrade per minute spent, so do these first.

## 3. Images

| Target | Source (all CC0) | What to pick | Fallback |
|---|---|---|---|
| `avatars/avatar_0..7.png` | **Kenney Animal Pack Redux** — https://kenney.nl/assets/animal-pack-redux | The *round* style (with or without outline — pick one and stay consistent). In order: duck, penguin, frog, panda, pig, rabbit, monkey, bear | coloured circle + initial |
| `particles/spark.png`, `star.png`, `circle.png`, `smoke.png` | **Kenney Particle Pack** — https://kenney.nl/assets/particle-pack | From the transparent PNG folder: one spark-like, one star, one soft circle/light, one smoke puff (names like `spark_*.png`, `star_*.png`, `circle_*.png`, `smoke_*.png`) | generated glow / square |
| `goldrush/dirt.png` | **Kenney Platformer Pack Redux** — https://kenney.nl/assets/platformer-pack-redux (or **New Platformer Pack**, https://kenney.nl/assets/new-platformer-pack) | a square dirt/ground tile (128 × 128) | brown rounded rect + speckles |
| `goldrush/hole.png` | same packs, or leave it | a dark hole/door/cave tile; else skip | dark ellipse |
| `goldrush/gold_big.png`, `gold_bar.png`, `nugget.png` | same platformer packs (item folder: coins, gems) | big = gold gem or coin stack, bar = gold coin, nugget = bronze/small coin | gold circles/polygons |
| `goldrush/pebbles.png`, `tnt.png` | same packs (rocks, bomb/TNT) or **Kenney Tiny Dungeon** / any CC0 rock and bomb | | grey dots / red rock pile |
| `goldrush/pickaxe.png` | **Kenney Game Icons** — https://kenney.nl/assets/game-icons, or any CC0 pickaxe from OpenGameArt | a tool icon | none (system cursor) |
| `icons/game_1..5.png`, `icons/crown.png` | **Kenney Game Icons** | 1 target/star, 2 trophy/gem, 3 flag/car, 4 crown/flag, 5 eye/torch; crown for the podium | big coloured initial; crown polygon |

Images are loaded as individual `Texture`s with linear filtering; no atlas is required for ~40 files.

## 4. Sounds (`.ogg`) and music

Kenney audio packs (CC0): **Interface Sounds** https://kenney.nl/assets/interface-sounds ,
**UI Audio** https://kenney.nl/assets/ui-audio , **Impact Sounds** https://kenney.nl/assets/impact-sounds ,
**Casino Audio** https://kenney.nl/assets/casino-audio , **Digital Audio** https://kenney.nl/assets/digital-audio ,
**Music Jingles** https://kenney.nl/assets/music-jingles . Listen and choose; suggested matches:

| Target | Suggested source |
|---|---|
| `hover`, `select`, `back` | Interface Sounds / UI Audio — soft clicks and a "back" blip |
| `ready`, `verify` | Interface Sounds — confirmation tones |
| `countdown`, `go`, `checkpoint` | Digital Audio — short beeps, a higher "go" tone, a power-up blip |
| `turn`, `tick` | Interface Sounds — light tick / notification |
| `click` | a dry metallic click (Interface Sounds "click"; or a CC0 "revolver click" on freesound.org) |
| `spin` | Casino Audio — dice shake/roll or a ratchet-like sound |
| `bang` | a **party popper** or cartoon pop (search freesound.org with the CC0 licence filter), layered feel; it is a flag gun |
| `dig` | Impact Sounds — gravel/dirt footstep, or a CC0 "shovel" sound |
| `coin` | Casino Audio chips, or Digital Audio pick-up |
| `thud`, `boom` | Impact Sounds — soft impact; heavy impact/explosion |
| `finish` | Music Jingles — short victory sting |
| `win_jingle`, `lose_jingle` | Music Jingles — a happy and a sad sting |
| `music/lobby.ogg`, `music/race.ogg` | OpenGameArt.org (filter licence CC0, search "loop"), or Kevin MacLeod at incompetech.com (CC BY 4.0 — credit required) |

Convert MP3/WAV to OGG with Audacity if needed (libGDX also plays MP3/WAV, but keep one format).

## 5. `assets/CREDITS.md` template

```markdown
# Credits
Fonts: Lilita One (Juan Montoreano), Nunito (Vernon Adams et al.), Orbitron (Matt McInerney),
JetBrains Mono (JetBrains) — SIL Open Font License 1.1.
Art: Kenney (kenney.nl) — Animal Pack Redux, Particle Pack, Platformer Pack Redux, Game Icons — CC0.
Audio: Kenney (kenney.nl) — Interface Sounds, Impact Sounds, Casino Audio, Digital Audio, Music Jingles — CC0.
<any freesound / OpenGameArt / incompetech items with author, URL and licence>
```

## 6. How the code finds assets (for the agent)

- `Assets.texture("avatars/avatar_3.png")` → `Texture`; if `Gdx.files.internal(path).exists()` is
  false, returns a cached generated placeholder chosen by folder (`avatars/` → coloured circle,
  `goldrush/` → per-name shape, anything else → grey square with a "?" — never pink).
- `Audio.play(Sfx.CLICK)` → `sfx/click.ogg` or nothing.
- `Fonts` → FreeType from `fonts/…` or the built-in font.
- All paths are constants in `evogen.client.services.AssetPaths` so a rename touches one file.
