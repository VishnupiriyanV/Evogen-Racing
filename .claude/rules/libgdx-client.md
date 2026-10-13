---
paths:
  - "core/**/*.java"
  - "lwjgl3/**/*.java"
---
# Rules for the libGDX client (`core`, `lwjgl3`)

1. **Render thread only.** Every libGDX call (textures, fonts, `SpriteBatch`, `ShapeRenderer`,
   `Stage`, audio) happens on the render thread inside `create()`, `render()`, `resize()`,
   `dispose()` or code they call. Network threads never touch these. To run something on the render
   thread from another thread use `Gdx.app.postRunnable(...)` — but prefer draining
   `ClientSession.pollEvents()` in `render()`.
2. **One virtual resolution: 960 x 540**, y-up, origin bottom-left. One `FitViewport(960, 540)` is
   shared by the game camera and every Scene2D `Stage` (letterboxed 16:9). Never read
   `Gdx.graphics.getWidth()` for layout.
3. **Fixed tick inside `render()`.** Client prediction runs from an accumulator at exactly 30 Hz:
   `acc += delta; while (acc >= TICK) { tick(); acc -= TICK; } alpha = acc / TICK;`
   Clamp `delta` to 0.25 s so a stall cannot cause a spiral of death.
4. **Assets via services only:** `Assets.texture(path)`, `Assets.region(path)`, `Audio.play(Sfx.X)`,
   `Fonts.get(FontStyle.X)`. These return placeholders/silence when a file is missing. Never call
   `new Texture("...")` directly in game code.
5. **Dispose** every `Texture`, `BitmapFont`, `SpriteBatch`, `ShapeRenderer`, `Stage`, `Sound`, `Music`
   you create, in the owner's `dispose()`.
6. **Batch discipline:** never have `SpriteBatch` and `ShapeRenderer` both begun at once. End one,
   begin the other. Set `shapeRenderer.setProjectionMatrix(camera.combined)` every frame.
7. **Blending:** for glow, `batch.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE)` (additive), and
   restore `GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA` afterwards. For `ShapeRenderer` alpha,
   `Gdx.gl.glEnable(GL20.GL_BLEND)` before `begin()`.
8. **No per-frame allocation in render loops:** reuse `Vector2`, `Color`, `StringBuilder`, `GlyphLayout`.
   Update HUD text at most 4 times per second.
9. Diagnostics (F3 netgraph, F4 ghosts) are drawn last, in screen space, and use pink `#FF6EA8`.
10. Do not use Box2D or any physics engine. Game simulation lives in `common` and is fixed-point.
