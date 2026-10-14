# Mini Party — Logo Guidelines (compact)

> One page. Written for non-designers.

## 1. The logo
- **Idea:** Four rounded petals — the four player colours — meeting at a coral spark: the players
  brought together at the moment the party starts. The mark and the lobby's player-identity system
  (colour + shape badge) are the same four colours, so the logo and the UI read as one thing.
- **Versions**: horizontal (primary) · stacked · symbol-only · wordmark-only.
- **Files**: `assets/brand/*.svg` (masters, RGB) · `assets/brand/variants/` (colour swaps, square,
  favicon, app icon, PNG exports, web-icon set). Use the symbol (`miniparty-symbol.svg`) for icons.

## 2. Clear space
Keep a clear zone of **1 × cap height** of the wordmark around the logo on every side (for the
symbol-only version, use **half the symbol's height**). The zone scales with the logo — never a fixed
distance.

## 3. Minimum size
| Version | Screen | Print |
|---|---|---|
| Horizontal | 120 px wide | 30 mm wide |
| Stacked | 72 px wide | 18 mm wide |
| Symbol | 16 px (use `miniparty-favicon.svg` / `miniparty-symbol-small.svg`) | 5 mm |

## 4. Colour
| Name | HEX | RGB | CMYK (approx.) | Use |
|---|---|---|---|---|
| Coral | `#FF7A59` | 255 122 89 | 0 52 65 0 | the spark, CTA — the mark's ownable detail |
| Player amber | `#E5A44A` | 229 164 74 | 10 36 78 0 | seat 0 petal |
| Player blue | `#58B4E8` | 88 180 232 | 62 22 0 9 | seat 1 petal |
| Player green | `#5BC98D` | 91 201 141 | 55 0 30 21 | seat 2 petal |
| Player purple | `#AE92F5` | 174 146 245 | 29 40 0 4 | seat 3 petal |
| Plum (ink) | `#151023` | 21 16 35 | 40 54 0 86 | dark backgrounds, one-colour ink |
| Milk (paper) | `#F2EEF7` | 242 238 247 | 2 4 0 3 | the wordmark on dark |

Pantone matches are approximations — verify against a physical guide before print.

**Approved logo/background pairs:** full colour on Plum `#151023` (primary) · full colour on Milk
`#F2EEF7` · white version on Plum or Coral · black version on white. On photos or busy backdrops, use
the app-icon version (mark on a Plum tile).

**One-colour version:** the four petals and the spark merge into one solid four-lobed bloom (that is
intended — the shape still reads). Use `miniparty-symbol-black.svg`, `-white.svg`, or `-mono-<hex>.svg`.

## 5. Typography
- Wordmark: **Lilita One** (the game's own display font), outlined in `miniparty-wordmark.svg` — never
  retype it.
- Headlines: Lilita One · Body: Nunito ExtraBold · Race/technical: Orbitron. Web fallback stack:
  `system-ui, sans-serif`.
- Licences: all SIL OFL 1.1 (see `assets/CREDITS.md`).

## 6. Don'ts
Don't stretch, squash, rotate or recolour outside the palette · don't add shadows, outlines, glows or
gradients · don't rearrange or resize the parts of a lockup · don't place on busy backgrounds without
the tile container · don't recreate the wordmark by typing it, and don't recolour individual petals
outside the four seat colours.

## 6b. Usage in-game
The game already draws the "MINI PARTY" wordmark in code (Lilita One, cycling player colours) on the
Splash and Connect screens. The new symbol can be dropped in as an app icon (`miniparty-app-icon.svg`),
a splash mark (`miniparty-symbol.svg`) or a favicon; wiring it into `AssetPaths`/`SplashScreen` is a
separate, optional step.

## 7. Master files
`assets/brand/` — SVGs are the masters; PNGs are exports. Original artwork for the Mini Party project.
