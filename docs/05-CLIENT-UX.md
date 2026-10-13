# 05 · Client UX and visual design

**Direction: "Neon Party Night."** Deep plum-black backgrounds, soft glows in the four player
colours, chunky rounded display type, everything bouncy (`swingOut`, `bounceOut`). Clean flat
shapes do most of the work; sprites add charm (animal avatars, gold, dirt). Every texture has a
procedural fallback, so the look holds even with no downloads.

## 1. Viewport and scaling

- Virtual resolution **960 × 540**, y-up. One `FitViewport(960, 540)` shared by the game camera
  and every Scene2D `Stage`. Window default 1280 × 720, resizable; **F11** toggles fullscreen.
- Fonts are generated at **2× size** and drawn with `font.getData().setScale(0.5f)`, linear filtering,
  `setUseIntegerPositions(false)` → crisp up to 1080p.
- Textures: linear filtering; generated textures at 2× and drawn at 1×.

## 2. Palette (`party.client.services.Palette`)

| Name | Hex | Use |
|---|---|---|
| `BG_DEEP` | `#0E0B16` | clear colour, letterbox |
| `BG` | `#151023` | screen backgrounds |
| `PANEL` | `#1E1830` | cards, panels (α 0.92) |
| `PANEL_LIGHT` | `#2A2240` | secondary buttons, rows |
| `STROKE` | `#3A3052` | outlines, dividers |
| `TEXT` | `#F2EEF7` | primary text |
| `TEXT_MUTED` | `#9B92A8` | secondary text |
| `CTA` | `#FF7A59` | primary buttons (coral) |
| `CTA_HOVER` | `#FF946F` | |
| `SUCCESS` | `#5BC98D` | ready, verified |
| `WARN` / `GOLD` | `#FFD34E` | timers ending, gold, 1st place |
| `DANGER` | `#FF5A3C` | errors, tamper, bang |
| `NEON_CYAN` | `#3CF2FF` | Neon Race edges |
| `VIOLET` | `#7B5CFF` | accents, King of the Hill |
| `DIAGNOSTIC` | `#FF6EA8` | **network diagnostics only** |

**Player identity = colour + shape badge** (colour-blind safe; badge also printed on cars/avatars):

| Seat / colorIdx | Colour | Badge |
|---|---|---|
| 0 | `#E5A44A` amber | triangle |
| 1 | `#58B4E8` blue | square |
| 2 | `#5BC98D` green | circle |
| 3 | `#AE92F5` purple | diamond |

`Palette.player(int colorIdx)` returns the `Color`; `BadgeRenderer.draw(shapes, colorIdx, x, y, size, color)` draws the badge.

Game accents (intro cards, titles): Roulette `#FF7A59`, Gold Rush `#FFD34E`, Neon Race `#3CF2FF`,
King of the Hill `#7B5CFF`, Shadow Hunt `#4FD1C5`.

## 3. Draw layers (every in-game frame, in this order)

| Layer | Content | Space | Notes |
|---|---|---|---|
| 0 | background | world | one fill / gradient / grid |
| 1 | static geometry (track, table, board) | world | cache in a `FrameBuffer` when expensive |
| 2 | remote players (interpolated, t = now − 100 ms) | world | |
| 3 | local player (predicted, t = now) | world | |
| 4 | effects (particles, trails, flashes) | world | first to cut if frames are slow |
| 5 | HUD (scores, timers, prompts, Scene2D buttons) | screen | |
| 6 | netgraph (F3) | screen | |
| 7 | debug ghosts, vectors, panels (F4) | world + screen | pink only |

Layers 2 and 3 run on different clocks — that split *is* the transport design made visible.

## 4. Typography (`Fonts`, FreeType from `assets/fonts/`)

| `FontStyle` | File | Virtual size | Use |
|---|---|---|---|
| `TITLE_96` | `LilitaOne-Regular.ttf` | 96 | logo |
| `TITLE_64`, `TITLE_48`, `TITLE_32` | LilitaOne | 64 / 48 / 32 | screen titles, big numbers |
| `BUTTON_24` | LilitaOne | 24 | buttons |
| `BODY_20`, `BODY_16` | `Nunito-ExtraBold.ttf` | 20 / 16 | text, labels |
| `RACE_96`, `RACE_24` | `Orbitron-Black.ttf` | 96 / 24 | race countdown, race HUD |
| `MONO_14` | `JetBrainsMono-Regular.ttf` | 14 | netgraph, debug |

Generation: `parameter.size = virtualSize * 2`, `minFilter = magFilter = Linear`,
`characters = FreeTypeFontGenerator.DEFAULT_CHARS + "·…×–—"`; titles add `borderWidth = 2`,
`borderColor = #0E0B16` α 0.8, `shadowOffsetY = 3`, `shadowColor` black α 0.4. If a TTF is missing,
fall back to `new BitmapFont()` scaled to `virtualSize / 15f` and log once. **Never put emoji or
✓/✗ glyphs in game text** — draw icons or use words.

## 5. Procedural textures (`party.client.fx.TextureFactory`)

All generated once in `create()`, cached, disposed on exit.

```java
/** Anti-aliased rounded rectangle, white, for tinting. size includes the 1px AA edge. */
public static Texture roundedRect(int w, int h, int radius) {
    Pixmap pm = new Pixmap(w, h, Pixmap.Format.RGBA8888);
    pm.setBlending(Pixmap.Blending.None);
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
        float px = x + 0.5f, py = y + 0.5f;
        float qx = Math.max(Math.abs(px - w / 2f) - (w / 2f - radius), 0);
        float qy = Math.max(Math.abs(py - h / 2f) - (h / 2f - radius), 0);
        float d = (float) Math.sqrt(qx * qx + qy * qy) - radius;   // signed distance to the edge
        float a = MathUtils.clamp(0.5f - d, 0f, 1f);                // 1 inside, 0 outside, smooth edge
        pm.drawPixel(x, y, Color.rgba8888(1, 1, 1, a));
    }
    Texture t = new Texture(pm); t.setFilter(TextureFilter.Linear, TextureFilter.Linear); pm.dispose(); return t;
}
/** 9-patch from roundedRect(2r+2, 2r+2, r) with splits r on every side. */
public static NinePatch roundedPatch(int radius) { ... new NinePatch(new TextureRegion(tex), r, r, r, r) }
/** Soft radial glow: alpha = (1 - d)^2 for d in [0,1]. */
public static Texture glow(int size) { ... }
/** Full-screen vignette 256x144: alpha rises from 0 at the centre to 0.55 at the corners. */
public static Texture vignette() { ... }
/** 1x1 white pixel region for ShapeRenderer-free quads and skin drawables. */
public static TextureRegion white() { ... }
/** Comic burst star: n points, inner/outer radius, white, AA via supersampling 4x. */
public static Texture burst(int size, int points) { ... }
```

## 6. UI skin (`UiSkin.create(Fonts)`, built in code — no skin files needed)

| Style name | Widget | Look |
|---|---|---|
| `default` | `TextButton` | `roundedPatch(14)` tinted `CTA` / `CTA_HOVER` / darker 15 % down / `PANEL_LIGHT` disabled; `BUTTON_24`; padding 18 × 10 |
| `secondary` | `TextButton` | `PANEL_LIGHT` / `STROKE` hover; text `TEXT` |
| `small` | `TextButton` | like secondary, `BODY_16`, padding 10 × 6 |
| `default` | `Label` | `BODY_20`, `TEXT` |
| `muted`, `title`, `title-big`, `mono` | `Label` | `BODY_16` muted; `TITLE_48`; `TITLE_64`; `MONO_14` |
| `default` | `TextField` | background `roundedPatch(10)` tinted `PANEL_LIGHT`, focused `STROKE` border via second patch; cursor = white region 2 px; selection `VIOLET` α 0.5; `BODY_20` |
| `panel` | drawable | `roundedPatch(18)` tinted `PANEL` α 0.92 |
| `default` | `Slider` | track 6 px `STROKE`, knob 18 px circle `TEXT` (volume) |
| `default` | `ProgressBar` | 10 px rounded, background `STROKE`, knob-before `CTA` (loading) |

Button feel (attach a `ClickListener` subclass in `UiSkin.button(...)` helper): hover → scale 1.05
over 0.12 s (`swingOut`) + `Sfx.HOVER`; press → scale 0.95; release → 1.0 + `Sfx.SELECT`. Set
`button.setTransform(true)` and origin at the centre for scaling.

## 7. Shared background (`PartyBackground`)

Used by all menu screens: fill `BG`; 6 large glow sprites (radius 180–320) in the player colours at
α 0.10–0.16 drifting slowly on Lissajous paths (periods 18–40 s); a faint dot grid (every 32 px,
`STROKE` α 0.35); the vignette on top. Cheap, alive, never distracting.

## 8. Screens

All positions are in virtual pixels, origin bottom-left. "→" means "transitions to". Every
transition uses a 0.2 s fade-out to `BG_DEEP` and a 0.25 s fade-in, drawn by `MiniPartyGame`.

### 8.1 Splash / loading (`SplashScreen`)
Logo "MINI PARTY" (`TITLE_96`) centred at y 320: each letter drawn separately in the player colours
cycling, bobbing `sin(t*4 + i*0.5) * 6` px. Progress bar 400 × 12 at (280, 180). Tip text below
(`BODY_16`, muted), rotating every 2.5 s ("Press F3 at any time to see the network"). Loads textures
and sounds with an `AssetManager` (only files that exist), then generates fonts → Connect. Minimum
display 1.2 s so the animation is seen.

### 8.2 Connect (`ConnectScreen`)
- Logo `TITLE_64` at y 455 (same letter animation).
- Panel 560 × 300 centred at (480, 245):
  - "Your name" label + `TextField` (max 16, default from `Settings`).
  - Avatar row: 8 avatar buttons 56 px, gap 10, centred; selected one has a 4 px `CTA` ring and is
    scaled 1.15; hover wiggle ±6° over 0.3 s.
  - "Server address" + `TextField` (default last used, else `127.0.0.1`).
  - Buttons row: **HOST GAME** (`default`) and **JOIN** (`secondary`), each 220 × 56.
  - Status line under the buttons: spinner + "Connecting…" / error in `DANGER` with the hint
    "Check: server running? same network? firewall (docs/08)".
- Footer (480, 18): "F1 help · F11 fullscreen", muted.
- HOST: `ServerMain.startInBackground(defaultConfig)` then connect to `127.0.0.1`.
- On WELCOME → Lobby. On REJECT → status line shows the reason.

### 8.3 Lobby (`LobbyScreen`)
- Title "LOBBY" `TITLE_48` at (40, 500) left-aligned; at right (920, 505) right-aligned: when
  hosting, "Others join: 192.168.1.23" listing site-local IPv4 addresses (from `NetworkInterface`).
- Four seat cards, 200 × 270, at x = 35 + i·230, y = 140. Card: `panel` drawable; top stripe 8 px in
  the seat colour; badge top-right; avatar 112 px centred at card y + 175, bobbing ±4 px (each card
  phase-shifted); name `BODY_20` below; status chip at the bottom (`READY` green / `NOT READY` muted /
  `BOT` violet tag added beside); disconnected → whole card at α 0.4 with "OFFLINE".
- Empty seat: dashed rounded outline (`STROKE`, 10 px dashes), "Waiting for player…" pulsing α,
  and a small **Add bot** button.
- Bottom centre: **READY** toggle 300 × 64 at (330, 40): `CTA` "I'M READY" ↔ `SUCCESS` "READY!"
  with a stamp animation (scale 1.3 → 1.0 `bounceOut`). Top-left small **Leave** button (`small`).
- Countdown (LOBBY_STATE phase 1): huge number `TITLE_96` centre, scale 1.5 → 1.0 per second,
  tick sound; un-ready cancels.

### 8.4 Board (`BoardScreen`, 5 s)
- Title "ROUND 2 OF 3" `TITLE_48` at (40, 495); round dots at (40, 455): filled = played.
- Scoreboard (left, x 40–560, rows 70 px from y 380 down, sorted by score): avatar 52 px, name,
  bar growing from the old to the new score width over 0.8 s (`pow3Out`, max width 300 at the leader's
  score), number counting up, "+5" chip in `GOLD` fading in for `lastDelta > 0`.
- Next-up card (right, 300 × 300 at (620, 120)): accent-coloured border, game icon (`icons/game_N.png`
  or a big coloured initial), name `TITLE_32`, one-line teaser; enters with scaleX 0 → 1 flip (0.4 s)
  after 0.5 s; "NEXT UP" label above it.

### 8.5 Intro (`IntroScreen`, 6 s)
- Game title `TITLE_64` in the accent colour slides in from x −400 to 60 at y 430 (`swingOut`, 0.5 s).
- Three rule lines (`BODY_20`) at y 330 / 290 / 250, each with a coloured bullet dot, staggered fade-in.
- Controls row at y 160: keycaps (rounded 44 × 44 `PANEL_LIGHT` squares with the key text, wider for
  SPACE) followed by their action label.
- Countdown ring bottom-right (870, 80), radius 40, "Starting in 5".

Intro text per game (`IntroCard`):

| Game | Lines | Controls |
|---|---|---|
| Roulette | "Six chambers. One bang flag." / "On your turn: PULL, or SPIN once per game." / "Last one standing wins. Every chamber is provably fair." | SPACE pull · S spin & pull |
| Gold Rush | "Nine hidden claims. Three digs." / "Only you see what you dig up." / "Most gold after the showdown wins." | Click / 1–9 dig |
| Neon Race | "Three laps. Hit every checkpoint." / "Ghost cars: no crashes, just speed." / "Leave the neon and you crawl." | W/A/S/D or arrows |
| King of the Hill | "Hold the shrinking zone alone to score." / "Dash into rivals to shove them out." / "Most points in 60 s wins." | W/A/S/D move · SPACE dash |
| Shadow Hunt | "One hunter, three hiders." / "The hunter only sees what is in their light." / "Survive 90 s, or tag them all." | W/A/S/D · SPACE scan |

### 8.6 Game (`GameScreen`)
Hosts the active `ClientMinigame`: owns the accumulator, calls `fixedTick/update/drawWorld/drawHud/
drawDebug`, adds the view's UI actors to its stage, shows toasts for PLAYER_STATUS, and the pause
overlay on **Esc** (dim α 0.6, panel with **Resume**, volume slider, **Leave game**).

### 8.7 Results (`ResultsScreen`, 5 s)
Title "RESULTS · <GAME>" in the accent colour. Rows sorted by placement (from y 370, 80 px apart):
medal circle 44 px (1st `GOLD`, 2nd `#C9D1E0`, 3rd `#D08A4E`, 4th `STROKE`) with the number, avatar,
name, "+5" which then flies (0.6 s, `pow2In`) to a running total on the right. Winner row gets a
gentle glow behind it.

### 8.8 Final (`FinalScreen`, 8 s)
Podium centred: blocks 160 wide — 2nd at x 240 (height 140), 1st at x 400 (height 200), 3rd at x
560 (height 100), base y 70, `PANEL_LIGHT` with the placement number in `TITLE_48`. Avatars (96 px)
drop onto the blocks (`bounceOut`, staggered 0.25 s) and keep hopping; a crown (polygon in `GOLD` or
`icons/crown.png`) lands on the winner. Title "<NAME> WINS!" `TITLE_64` at y 470. Confetti emitter
for the first 3 s. 4th place shown small at (800, 90). "Back to the lobby in 8" countdown.

## 9. Juice toolkit (`party.client.fx`)

- **`Particles`**: pooled array (max 600) of `{x, y, vx, vy, life, maxLife, size, rotation, spin, color, gravity, texture}`.
  `burst(x, y, count, Color... colors, speedMin, speedMax, gravity, life, texture)`, `confetti(x, y, count)`
  (small rotating rectangles in the four player colours + gold), `sparkle(x, y, count)` (gold glow dots,
  additive), `dust(x, y)`. Update in `update(delta)`; draw in layer 4 (additive for glow types).
- **`ScreenShake`**: `shake(amplitudePx, durationSec)`; offset = random direction × amplitude × (remaining/duration)²;
  applied to the camera position each frame, then restored.
- **Flash**: full-screen white quad with decaying alpha (`Flash.trigger(alpha, duration)`).
- **Tweens**: use Scene2D `Actions` with `Interpolation` for UI; for world objects keep simple
  `{from, to, t, duration, Interpolation}` structs updated in `update()`.

## 10. Audio (`Audio`, `Sfx` enum)

`Audio.play(Sfx s)` / `play(Sfx s, float volume, float pitch)`; missing file → silent no-op.
`Audio.music(String path)` crossfades over 0.5 s; looping. Volumes (master, music 0.5, sfx 0.8) in
`Settings`. Small random pitch variation (0.95–1.05) for repeated sounds (click, hover, tick).

| `Sfx` | File | When |
|---|---|---|
| `HOVER`, `SELECT`, `BACK` | `sfx/hover.ogg`, `select.ogg`, `back.ogg` | UI |
| `READY`, `COUNTDOWN`, `GO` | `ready.ogg`, `countdown.ogg`, `go.ogg` | lobby, race start |
| `TURN`, `CLICK`, `SPIN`, `BANG`, `VERIFY` | `turn.ogg`, `click.ogg`, `spin.ogg`, `bang.ogg`, `verify.ogg` | Roulette |
| `TICK`, `DIG`, `COIN`, `THUD`, `BOOM` | `tick.ogg`, `dig.ogg`, `coin.ogg`, `thud.ogg`, `boom.ogg` | Gold Rush |
| `FINISH`, `CHECKPOINT` | `finish.ogg`, `checkpoint.ogg` | Neon Race |
| `WIN`, `LOSE` | `win_jingle.ogg`, `lose_jingle.ogg` | results / final |

Music (optional): `music/lobby.ogg` (menus), `music/race.ogg` (Neon Race).

## 11. Overlays and keys

| Key | Action | Notes |
|---|---|---|
| F1 | help overlay | centred panel listing these keys |
| F2 | screenshot | `Pixmap` from `ScreenUtils.getFrameBufferPixels(0,0,w,h,true)` → `PixmapIO.writePNG` to `reports/shots/shot-<time>.png`; toast with the path |
| F3 | netgraph | below |
| F4 | debug ghosts / panels | per game (see game specs) |
| F5 | next conditioner preset | toast "Network: 150 ms / 5 %" |
| F6 | toggle UDP ↔ TCP transport | toast; netgraph shows "TCP" in `DANGER` colour |
| F7 | CSV capture on/off | toast with file path |
| F8 | add a bot to a free seat | lobby only; toast if full |
| F11 | fullscreen | |
| `[` / `]` | interpolation delay −/+ 1 tick | Neon Race; shown in netgraph |
| Esc | pause overlay | in game; back on menus |

**Netgraph** (`NetGraphOverlay`): panel 300 × 196 at (10, 10), `PANEL` α 0.85, pink 1 px border.
Rows (each 40 px high, 120-sample sparklines updated every frame from `NetSnapshot` history; text
refreshed at 4 Hz with a reused `StringBuilder`):
1. `RTT 62 ms ±7` — line of SRTT (0–400 ms) with a shaded jitter band.
2. `LOSS in 1.0 % out 0.9 %` — two lines (0–30 %).
3. `BW in 2.1 kB/s out 0.6 kB/s · 33/31 pkt/s` — two lines, auto-scaled.
4. Counters (`MONO_14`, two columns): `resend 12  dup 3  ooo 5  undec 0`, `pred 0.0 px  max 1.2 px`,
   `buf 3  delay 100 ms  extrap 0`, `preset 50 ms / 1 %  UDP  delta`.

**Toasts**: top-centre, max 3 stacked, rounded `PANEL` with a coloured left bar, slide down 0.2 s,
stay 2.5 s, fade.

## 12. Avatars

| `avatarIdx` | Animal | File | Fallback |
|---|---|---|---|
| 0 | Duck | `avatars/avatar_0.png` | circle in seat colour + "D" |
| 1 | Penguin | `avatar_1.png` | "P" |
| 2 | Frog | `avatar_2.png` | "F" |
| 3 | Panda | `avatar_3.png` | "P" |
| 4 | Pig | `avatar_4.png` | "P" |
| 5 | Rabbit | `avatar_5.png` | "R" |
| 6 | Monkey | `avatar_6.png` | "M" |
| 7 | Bear | `avatar_7.png` | "B" |

Avatars are drawn inside a circle of the seat colour (ring 6 px) so identity always follows the seat,
not the animal. Bots pick a random free animal.
