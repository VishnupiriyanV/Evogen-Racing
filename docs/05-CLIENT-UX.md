# 05 · Client UX and visual design — Evogen Racing

**Direction: "Night race broadcast."** Graphite/carbon menus with white type and one cyan accent, a floodlit 3D night circuit with cyan
LED barriers, and an F1-style broadcast HUD (timing tower, start lights, lower thirds, telemetry).
Type is a motorsport sans (Titillium Web) plus Orbitron for numbers and the wordmark. Menus stay
composed, not bouncy (`pow2Out`/`pow3Out`, no `swingOut`/`bounceOut`): team cars turn slowly on graphite plinths,
points bars grow, rows slide in. No mascots: drivers are helmets, the podium shows the cars (redesign 2026-11-26).
Every texture and sound has a fallback, so the look holds even with an empty `assets/`.

## 1. Viewport and scaling

- Virtual resolution **960 × 540**, y-up. One `FitViewport(960, 540)` shared by the game camera
  and every Scene2D `Stage`. Window default 1280 × 720, resizable; **F11** toggles fullscreen.
- Fonts are generated at **2× size** and drawn with `font.getData().setScale(0.5f)`, linear filtering,
  `setUseIntegerPositions(false)` → crisp up to 1080p.
- Textures: linear filtering; generated textures at 2× and drawn at 1×.

## 2. Palette (`evogen.client.services.Palette`)

| Name | Hex | Use |
|---|---|---|
| `BG_DEEP` | `#08090B` | clear colour, letterbox |
| `BG` | `#0F1114` | screen backgrounds |
| `PANEL` | `#16191E` | cards, panels (α 0.92) |
| `PANEL_LIGHT` | `#232830` | secondary buttons, rows |
| `STROKE` | `#353C47` | outlines, dividers |
| `TEXT` | `#F2F4F7` | primary text |
| `TEXT_MUTED` | `#8A929E` | secondary text |
| `CTA` | `#22D3E6` | primary buttons (brand cyan), with `ON_CTA` `#061014` text on it |
| `CTA_HOVER` | `#6BE6F2` | |
| `SUCCESS` | `#2BB673` | ready, verified |
| `WARN` / `GOLD` | `#FFC83D` | timers ending, gold, 1st place |
| `DANGER` | `#FF5A3C` | errors, tamper, bang |
| `NEON_CYAN` | `#3CF2FF` | **the brand accent**: logo, titles on standings/classification, LED barriers, track card |
| `VIOLET` | `#7B5CFF` | logo middle stripe, fastest lap (with the HUD's `#A24BFF`) |
| `DIAGNOSTIC` | `#FF6EA8` | **network diagnostics only** |

**Player identity = colour + shape badge** (colour-blind safe; badge also printed on cars/avatars):

| Seat / colorIdx | Colour | Badge |
|---|---|---|
| 0 | `#E5A44A` amber | triangle |
| 1 | `#58B4E8` blue | square |
| 2 | `#5BC98D` green | circle |
| 3 | `#AE92F5` purple | diamond |

`Palette.player(int colorIdx)` returns the `Color`; `BadgeRenderer.draw(shapes, colorIdx, x, y, size, color)` draws the badge.

Team colour = seat colour: it paints the car's grey body panels, the timing-tower stripe, the
minimap dot, the points bar and a faint tint on the car plinths. `CTA` cyan stays the colour of primary buttons.

## 3. Draw layers (every in-game frame, in this order)

| Layer | Content | Space | Notes |
|---|---|---|---|
| 0 | background | world | one fill / gradient / grid |
| 1 | static geometry (the 3D circuit, built once by `RaceScene3D`) | world | minimap texture cached in a `FrameBuffer` |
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
| `TITLE_96` | `TitilliumWeb-Black.ttf` | 96 | text logo fallback |
| `TITLE_64`, `TITLE_48`, `TITLE_32` | Titillium Web Black | 64 / 48 / 32 | screen titles, big numbers |
| `BUTTON_24` | Titillium Web Black | 24 | buttons |
| `BODY_20`, `BODY_16` | `TitilliumWeb-Bold.ttf` | 20 / 16 | text, labels |
| `RACE_96`, `RACE_24` | `Orbitron-Black.ttf` | 96 / 24 | HUD numbers, timing tower header, track names |
| `MONO_14` | `JetBrainsMono-Regular.ttf` | 14 | netgraph, debug, lap times |

Generation: `parameter.size = virtualSize * 2`, `minFilter = magFilter = Linear`,
`characters = FreeTypeFontGenerator.DEFAULT_CHARS + "·…×–—"`; titles add `borderWidth = 2`,
`borderColor = #0E0B16` α 0.8, `shadowOffsetY = 3`, `shadowColor` black α 0.4. If a TTF is missing,
fall back to a system TTF through FreeType (then to `new BitmapFont()`) and log once. **Never put emoji or
✓/✗ glyphs in game text** — draw icons or use words.

## 5. Procedural textures (`evogen.client.fx.TextureFactory`)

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

Corners are tight: buttons radius 3, small buttons / fields / chips 2, panels 4 (big pill radii read as a
party game). Button feel (attach a `ClickListener` subclass in `UiSkin.button(...)` helper): hover → scale 1.02
over 0.10 s (`pow2Out`) + `Sfx.HOVER`; press → scale 0.97; release → 1.0 + `Sfx.SELECT`. Set
`button.setTransform(true)` and origin at the centre for scaling.

## 7. Shared background (`MenuBackground`)

Used by all menu screens: a vertical `BG_DEEP` → `BG` gradient (27 bands); one wide `CTA` glow at α 0.08
low on the screen (a horizon); nine thin white "speed lines" at α 0.045, tilted 26°, drifting right at
14 px/s; the vignette on top. Quiet and still enough to read as a broadcast set.

## 8. Screens

All positions are in virtual pixels, origin bottom-left. Every transition is an iris wipe drawn by
`EvogenGame` (0.3 s closing, 0.35 s opening) with the music crossfading at the same time.

```
Splash → Menu → Connect → Lobby → [ Standings → Game (qualifying) → Classification (grid)
                                     → Game (race) → Classification (points) ] × calendar → Final → Lobby
```

### 8.1 Splash (`SplashScreen`)
Brand logo, progress bar and a rotating tip while the `AssetManager` loads (minimum 1.2 s). Launch
options that connect (`--autohost`, `--autoconnect`, `--join`, `--host`) skip the menu.

### 8.2 Menu (`MenuScreen`)
- Stacked brand logo (`brand/png/evogen-stacked-1200.png`, drawn 440 wide with its bottom at y 318):
  the "E" mark slides in once (0.5 s, 40 px, `pow3Out`) and then holds still; text logo fallback (white
  "EVOGEN", cyan "RACING", static) when the PNG is missing.
- Buttons 300 wide: **PLAY** (→ Connect), **HOW TO PLAY** (opens the help overlay), **SETTINGS**
  (master / music / SFX volume in 10 % steps, fullscreen), **QUIT**. Enter = PLAY.
- Four team cars (the f2002 car in the seat colours) on graphite plinths at x 95 / 195 / 765 / 865,
  turning 12°/s in alternate directions (`PetStage.car`). **TRACK EDITOR** and **REPLAYS** sit in the
  top-right corner so they never cover the cars.
- Footer: "2-16 drivers · qualifying and races · one LAN (or Tailscale)".

### 8.3 Connect (`ConnectScreen`)
- Brand logo above a 560 × 328 panel at (200, 82):
  - "Your name" + `TextField` (max 16); avatar row of 8 helmet liveries.
  - "Address or invite" + `TextField` (IP, IP:port, `evogen://` link or invite code).
  - **Calendar (host)**: nine toggle chips in two rows of five — Neon Loop, Monza, Spa, Silverstone, Spielberg, Hungaroring, Barcelona, Melbourne, Austin. Lit = on the
    calendar; at least one stays lit; saved in `Settings.hostCalendar`. Only used when you host.
  - **HOST GAME** / **JOIN** / **WATCH** (150 × 52 each; WATCH joins as a spectator, E-GAME-11) and a status line (spinner, or the error + "Check: server
    running? same network? firewall (docs/08)").
- HOST starts an in-process server with `--calendar=<chips>` and joins 127.0.0.1.

### 8.4 Lobby (`LobbyScreen`)
- "LOBBY" title and **Leave**; invite card top right (code, link, LAN / WI-FI + TAILSCALE label,
  **COPY INVITE**).
- Four seat cards: seat-colour stripe and badge, the driver's helmet portrait, name, READY /
  NOT READY chip, BOT tag, OFFLINE when disconnected. Empty seat: "Waiting for player…" + **Add bot**.
- **READY UP** toggle (Enter / Space; reads "READY  ·  WAITING" once ready). LOBBY_STATE countdown shows a big 3-2-1.
- "n / 16 drivers · m watching" when spectators are connected. A spectator sees no READY or TEAM
  button, only "YOU ARE WATCHING" (`RACE_24`, cyan) at (480, 84).
- Team picker (E-GAME-9): **TEAM <NAME> [T]** button (190 × 40 at 648, 52; key **T**) cycles my team
  AMBER → SKY → MINT → LILAC (`Palette.team`/`teamName`: the first four seat colours). Each seat card
  shows a 14 px team tag with the team's initial left of the badge. Lobby only.

### 8.5 Standings (`StandingsScreen`, 6 s)
- "ROUND n OF N" with calendar dots (played rounds lit cyan); "DRIVERS' CHAMPIONSHIP".
- Rows sorted by points: position, avatar, name, a seat-colour bar growing from the old to the new
  total over 0.8 s, "N PTS", and a gold "+25" chip for last race's points.
- Next-round card (330 × 310, cyan border): track name in `RACE_24`, "QUALIFYING · RACE", and the
  circuit drawn as a chain of dots scaled into the card with a lit "car" running round it and a gold
  start/finish tick. "Qualifying in n" below.
- Constructors' table (E-GAME-9), only when some team has two or more drivers: "CONSTRUCTORS" at
  (600, 528) and up to four 159 × 26 chips in two columns ("1  AMBER   43", team-colour stripe,
  leader in gold), totals from `Scoring.teamTotals(scores, teams)`.

### 8.6 Game (`GameScreen` + `RaceView`)
`GameScreen` owns the 30 Hz accumulator and the menu overlay (**Esc**: titled MENU because the server keeps the race running; Resume, master / music / effects volume, Leave game with a "Really leave?" second click);
`RaceView` draws the 3D scene and the broadcast HUD (`BroadcastHud`, refreshed 4×/s):

| Element | Qualifying | Race |
|---|---|---|
| Banner on load | "QUALIFYING" | track name |
| Tower header | `TIME m:ss` (session clock from `ticksLeft`) | `LAP n / N` (leader's lap) |
| Tower rows | sorted by best lap; best lap time or `NO TIME` | position order; LEADER / +gap / +n LAP / FIN; elimination mode: out cars at the bottom with `OUT` |
| Lower thirds | PROVISIONAL POLE, PERSONAL BEST, LAP TIME, CHEQUERED FLAG | LAP n, FINAL LAP, FASTEST LAP, NAME FINISHES Pn; elimination: NAME OUT / YOU ARE OUT (live red, "ELIMINATED · Pn") |
| Start lights | five lights during the countdown | same |
| DRS box | AVAILABLE in any zone once running | AVAILABLE within 1 s of the car ahead |

Spectators (E-GAME-11): TV cameras only (`C` does nothing), camera hint "SPECTATOR · CAM TV",
no telemetry or DRS box, interpolation delay 200 ms.

Always: LIVE bug, telemetry (km/h, throttle and brake bars), minimap on the big circuits, camera hint
(`C` cycles chase / close chase / TV), "Finish within n s!" after the leader finishes, FINISHED Pn banner. Sound: engine
loop pitched by speed, tyre squeal when cornering hard (see `docs/race/race-netcode.md` §8).

**Track editor (`TrackEditorScreen`, E-GAME-6).** From the menu's TRACK EDITOR button (bottom right,
left of REPLAYS). Dark background, the world as a panel at (20, 40) scaled to 920 × 440; road in
muted grey at its real width, points as 4.5 px dots (cyan selected, green the first = finish line),
checkpoints gold. Title top left (`RACE_24`), name / points / width top right, status line bottom
left, key hints bottom right (`MONO_14`). Test-drive draws the car as a player-colour arrow with
LAP and km/h.

**Rain (E-GAME-5, wet tracks).** Mood ambient `#383D52`, sun `#858FA8`; road glazed with `#8FA8C8`
at α 0.16; 160 rain streaks 1.2 × 16 px, colour `(0.72, 0.80, 0.92, 0.32)`, falling ≈ 900 px/s with a
slight slant, drawn under the HUD; rain loop at volume 0.45.

### 8.7 Classification (`ClassificationScreen`, 6 s)
- After qualifying: "QUALIFYING · <TRACK>", "STARTING GRID", rows P1… with best lap; no points.
  Banner "SESSION COMPLETE". Footer "Lights out in n".
- After the race: "RACE · <TRACK>", "CLASSIFICATION", medal circles 1–3, best lap, "+25" flying into
  the points total, win/lose jingle for you. Banner "CHEQUERED FLAG". Footer "Next in n".
- After a sprint: "SPRINT · <TRACK>", "CLASSIFICATION", laid out like the race (points fly in).
- The fastest lap of the session is printed in violet. After the race, the driver who scored the
  fastest-lap point (`Scoring.fastestLapBonusHolder` on the entries) gets a violet "+1 FL" chip
  (58 × 22, `roundedPatch(10)`, `BODY_16`; 46 × 16 in compact rows) right of the name.

### 8.8 Final (`FinalScreen`, 10 s)
Championship podium: blocks 2nd / 1st / 3rd, each driver's team car appears on its block (on a graphite
plinth) once the block's reveal finishes, 2nd/3rd/1st staggered, ticker-tape confetti for 3 s. Title "<NAME>  ·  CHAMPION" (or "SHARED
CHAMPIONSHIP"). 4th and below shown small at the right. "Back to the lobby in n".

## 9. Juice toolkit (`evogen.client.fx`)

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
| `COIN`, `THUD` | `coin.ogg`, `thud.ogg` | points landing; car contact |
| `FINISH`, `CHECKPOINT` | `finish.ogg`, `checkpoint.ogg` | on track |
| `ENGINE`, `TYRE` | `engine.ogg`, `tyre.ogg` | **loops** (`Audio.loop` / `shapeLoop` / `stopLoop`): engine pitch 0.6–2.0 by speed, tyre volume by cornering |
| `WIN`, `LOSE` | `win_jingle.ogg`, `lose_jingle.ogg` | race classification / final |

Music: `music/menu.ogg` (menu, connect, podium), `music/lobby.ogg` (lobby, standings,
classifications), `music/race.ogg` (on track). `EvogenGame.musicFor` picks it per screen.

## 11. Overlays and keys

| Key | Action | Notes |
|---|---|---|
| F1 or **?** button | help overlay | championship rules, or the qualifying / race page while on track |
| F2 | screenshot | `Pixmap` from `ScreenUtils.getFrameBufferPixels(0,0,w,h,true)` → `PixmapIO.writePNG` to `reports/shots/shot-<time>.png`; toast with the path |
| F3 | netgraph | below |
| F4 | debug: server ghost car + Δ px, buffer bars, interp/prediction panel | see `docs/race/race-netcode.md` §8 |
| F5 | next conditioner preset | toast "Network: 150 ms / 5 %" |
| F6 | toggle UDP ↔ TCP transport | toast; netgraph shows "TCP" in `DANGER` colour |
| F7 | CSV capture on/off | toast with file path |
| F8 | add a bot to a free seat | lobby only; toast if full |
| F9 | add / remove a second local driver (split-screen) | lobby only; launch option `--split` does it on joining |
| F11 | fullscreen (remembered between launches) | |
| `[` / `]` | interpolation delay −/+ 1 tick | on track; shown in netgraph |
| C | chase → close chase → TV cameras; the camera hint shows for 2 s | on track |
| B (hold), `/` for the arrows driver, L1 on a pad | look behind | chase cameras only |
| V (driver 2 in split-screen: Enter; pad: Back) | vote to end qualifying (again: take the vote back) | qualifying, while it runs |
| P | prediction on/off (experiment 1) | on track; off = draw and follow the last server car, inputs still predicted and sent; pink toast; CSV `prediction` column |
| Esc | menu overlay | on track; back on menus; closes help first |

Driving keys: **W / ↑** throttle, **SPACE / S / ↓** brake, **A D / ← →** steer, **E / Shift** DRS.

**Split-screen** (task E-PLAT-3). F9 in the lobby opens a second `ClientSession` from this machine
(`LocalSeat`, name "<you> 2", next avatar) to the same server, so the server sees an ordinary extra
player (local + online players mix freely). Its ready flag mirrors yours. On track `GameScreen` shows two
full 960×540 `RaceView`s side by side, each letterboxed 16:9 into half of the game's letterbox
(`SplitScreenViews`: own viewport, 3D scene, particles, shake, flash, banner). Left = you: **WASD**,
Space/S brake, E / left Shift DRS, or pad 1. Right = driver 2: **arrows**, right Shift / right Ctrl DRS,
or pad 2. Until driver 2's own PART_START arrives the right half says "WAITING FOR DRIVER 2…". The
pause menu, F-keys and C (camera, left view) stay shared.

**Gamepad** (`GamepadInput`, gdx-controllers; task E-PLAT-1). Every connected pad is merged with the
keyboard in single-player (`DriverInput.merge(KeyboardDriver.ALL, gamepad.any)`); the pad still produces
digital `Buttons` bits (analogue steering is E-GAME-3).

| Pad | On track | In menus |
|---|---|---|
| Right trigger (> 0.3) or A / Cross | throttle | A / Cross clicks the focused widget |
| Left trigger (> 0.3) or B / Circle or X / Square | brake | B / Circle = Esc (back, closes pause) |
| Left stick X (deadzone 0.25) or D-pad ← → | steer | D-pad moves the focus ring (repeat after 0.4 s, every 0.15 s) |
| Right bumper or Y / Triangle | DRS | — |
| Start | Esc (pause menu) | — |

The focus ring is a 2 px pulsing `NEON_CYAN` outline drawn over the stage, 4 px outside the focused
actor; candidates are visible, touchable actors with a `ClickListener` (buttons, avatar picker, text
fields). A click is a real stage touch at the actor's centre. With no pad or no controller natives the
game logs `gamepads unavailable` once and plays with the keyboard.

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

## 12. Avatars (driver helmets)

Each driver picks one of eight helmet liveries (`AvatarRenderer`, task E-POL-3). The helmet is drawn
procedurally (`TextureFactory.helmetShell/Visor/Shine/Stripes`): a side-view shell in the **seat
colour**, a dark visor, a gloss highlight, a stripe pattern in white (dark on light shells) and the
seat's **shape badge** on the rear of the shell (dark outline, light fill). Identity is therefore
still colour + shape; the avatar index only changes the stripes. The helmet sits on a dark disc inside
a ring of the seat colour (6 px). Shown in the lobby, connect-screen picker, standings, classification
and next to each name on the podium; the 3D menu and podium show the team cars (no mascots).

| `avatarIdx` | Stripe pattern | Optional file (white art, tinted) |
|---|---|---|
| 0 | single crown band | `avatars/helmet_0.png` |
| 1 | twin pinstripes | `helmet_1.png` |
| 2 | diagonal sash | `helmet_2.png` |
| 3 | chevron | `helmet_3.png` |
| 4 | contrasting top cap | `helmet_4.png` |
| 5 | contrasting chin / lower rim | `helmet_5.png` |
| 6 | contrasting rear block | `helmet_6.png` |
| 7 | spots | `helmet_7.png` |

## 12. Browser spectator page (E-PLAT-4)

Served by the dedicated server when started with `--spectator-port=N` (`server/.../web/SpectatorBridge`,
page `server/src/main/resources/spectator/index.html`, no build step, no libraries). `GET /` returns the
page; `/ws` upgrades to a WebSocket (RFC 6455 by hand: `Sec-WebSocket-Accept` = base64(SHA-1(key +
GUID)), unmasked server text frames, ping/close answered, other client frames ignored, max 32 viewers).
`SpectatorFeed` builds JSON on the server loop thread every 3 ticks (10 Hz): a `track` message (name,
world size, half width, centre-line points) once per track per viewer, then `state` messages (session
phase, part, 1-based round, laps, cars with x / y / heading / lap / finished / best lap, and `order`).
The page: header with a red LIVE chip and phase/track/round; a timing tower (best lap in qualifying,
lap or FIN in the race) in team colours (same 16 as `Palette`); a canvas with the circuit (cyan glow
under dark asphalt, start dot) and arrow-shaped cars with three-letter codes, drawn 100 ms behind
and blended between the two newest states. Below 640 px wide the tower moves under the map.

## 13. Avatars (driver helmets)

Each driver picks one of eight helmet liveries (`AvatarRenderer`, task E-POL-3). The helmet is drawn
procedurally (`TextureFactory.helmetShell/Visor/Shine/Stripes`): a side-view shell in the **seat
colour**, a dark visor, a gloss highlight, a stripe pattern in white (dark on light shells) and the
seat's **shape badge** on the rear of the shell (dark outline, light fill). Identity is therefore
still colour + shape; the avatar index only changes the stripes. The helmet sits on a dark disc inside
a ring of the seat colour (6 px). Shown in the lobby, connect-screen picker, standings, classification
and next to each name on the podium; the 3D menu and podium show the team cars (no mascots).

| `avatarIdx` | Stripe pattern | Optional file (white art, tinted) |
|---|---|---|
| 0 | single crown band | `avatars/helmet_0.png` |
| 1 | twin pinstripes | `helmet_1.png` |
| 2 | diagonal sash | `helmet_2.png` |
| 3 | chevron | `helmet_3.png` |
| 4 | contrasting top cap | `helmet_4.png` |
| 5 | contrasting chin / lower rim | `helmet_5.png` |
| 6 | contrasting rear block | `helmet_6.png` |
| 7 | spots | `helmet_7.png` |

If `avatars/helmet_<i>.png` exists it replaces the procedural helmet, tinted in the seat colour, with the
badge still drawn on top. Bots pick a random free livery.

## Race view additions (2026-11-16)

- **Look:** a night race. Generated navy-to-black sky with stars (the photo panorama is no longer drawn),
  quadratic fog in the horizon colour (full at 110 units), a soft blob shadow under every car, a darker
  rubbered line down the road, skid marks and tyre smoke from the local car's slides and hard braking,
  additive glow on floodlight heads and brake lights. Speed cues on the chase cameras only: field of
  view up to +11° with speed, a very small shake above 85 % of top speed, a stronger vignette.
  All of it is in `RaceFx` (pooled, no per-frame allocation) and `RaceScene3D`.
- **HUD:** race position panel ("P2 / 3", "LAP 2 / 5", left, y 114–198); my lap time for 3 s after each
  lap, purple for the session best, green for a personal best; a WRONG WAY banner after 1 s against the
  track direction; name tags (team bar + 3-letter code) above other cars, fading from 14 to 40 units.
- **Damage (E-GAME-12, only when the server runs `--damage=on`):** a DMG bar and percentage above the DRS
  panel (green at 0, gold below 50 %, red from 50 %); a car at 50 % or more trails smoke for everyone.
- **Gamepad:** rumble on contact and on the grass (pads that support it).
- **Menus:** QUIT and Leave game ask for a second click.
- **Replay photo mode (2026-11-18):** P pauses a replay and hides every overlay for a clean F2 screenshot; the key hint shows for 2 s, P again returns.
- **Roadside dressing (2026-11-18):** crowd terraces (six steps, crowd on the risers and dark treads) beyond the outside wall for 48 units either side of the start line and the half-lap point; skipped where the wall is open or the bank would cross another part of the circuit. Generated at runtime, no files needed. (Advertising boards were tried and removed 2026-11-19.)
