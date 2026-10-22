# Evogen Racing — logo notes

- **Mark** (`evogen-mark.svg`): an italic "E" built from three racing stripes on a slanted spine. The
  middle stripe is violet `#7B5CFF`; two speed lines trail behind it. The cyan is the game's neon accent
  (`#3CF2FF`, gradient `#7DF7FF` → `#1FC8E0`).
- **Wordmark**: "EVOGEN" in Orbitron Black, white; "RACING" below in Titillium Web Black, cyan, widely spaced.
- **App icon** (`evogen-app-icon.svg`): the mark on a dark rounded square (`#1A1730` → `#0B0B12`).

Exports in `png/`: `evogen-stacked-1200.png` (mark in x 470–730 / y 20–280, wordmark from y 318; the
splash and connect screens crop these regions, see `BaseScreen.drawBrandLogo`), `evogen-symbol-512.png`,
`icon-512/192.png`, `favicon-32/16.png`. Installer icons are in `packaging/evogen.{png,ico,icns}`.

To regenerate: `rsvg-convert` for the SVGs and ImageMagick with the TTFs in `assets/fonts` for the
wordmark (see the commit that added these files).
