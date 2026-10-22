# 04 · Minigame framework (the five-game pipeline)

Every minigame plugs into the same three interfaces: a server `Minigame`, a client
`ClientMinigame`, and a bot `BotBrain`. Adding the fifth costs no plumbing. The skill
`.claude/skills/add-minigame` is the step-by-step checklist.

## 1. Ids and metadata (`common`)

```java
package evogen.common.game;

public enum MinigameId {
    ROULETTE(1, "Russian Roulette", false),
    GOLD_RUSH(2, "Gold Rush", false),
    NEON_RACE(3, "Neon Race", true),
    KING_OF_THE_HILL(4, "King of the Hill", true),
    SHADOW_HUNT(5, "Shadow Hunt", true);

    public final int code; public final String displayName; public final boolean realtime;
    MinigameId(int code, String displayName, boolean realtime) { ... }
    public static MinigameId fromCode(int code) { ... throws IllegalArgumentException on unknown }
}
```

## 2. Server side

```java
package evogen.server.games;

public interface Minigame {
    MinigameId id();

    /** seats: players in seat order (index = seat). Called once, at MINIGAME_START. */
    void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks);

    /** A TURN_ACTION, NONCE or INPUT_CMD for this game. The gameId byte is already consumed. */
    void onMessage(int playerId, int type, ByteBuffer body);

    /** 30 Hz, server loop thread only. */
    void tick(int tick);

    /** Realtime games only: true while snapshots should be sent. */
    default boolean wantsSnapshots() { return false; }

    /** Write ONLY what this viewer may know: baselineTick i32 followed by the game body. */
    default void writeSnapshotFor(int viewerId, int serverTick, ByteBuffer out) {}

    /** The packet carrying the snapshot for 'tick' to 'viewerId' was acknowledged. */
    default void onSnapshotAcked(int viewerId, int tick) {}

    /** Connection lost / regained. On reconnect, send this player the full current state. */
    void onConnectionChanged(int playerId, boolean connected);

    boolean isComplete();

    /** playerId -> placement 1..N. Ties share a placement. Valid once isComplete() or on force-end. */
    Map<Integer, Integer> placements();

    /** Hard cap; Session force-ends the game after this many ticks (placements from current state). */
    int maxDurationTicks();
}
```

```java
public interface GameContext {
    int tick();
    void sendTo(int playerId, int channel, int type, byte[] body, int len);   // reliable channels 0..2
    void broadcast(int channel, int type, byte[] body, int len);              // to every connected seat
    boolean isConnected(int playerId);
    boolean isBot(int playerId);
    long rttMicros(int playerId);
    java.security.SecureRandom secureRandom();
    java.util.SplittableRandom random();
    ServerConfig config();
    void log(String message);
}
```

Body buffers: games keep one `ByteBuffer scratch = ByteBuffer.allocate(1200)` and do
`scratch.clear(); scratch.put((byte) id().code); ...; ctx.broadcast(CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());`
(`Connection.sendReliable` copies the bytes, so reusing `scratch` immediately is safe.)

### 2.1 How `Session` drives a game

```
enter MINIGAME:
    game = registry.create(id)
    broadcast MINIGAME_START(gameId, countdownTicks, seats)
    game.onStart(ctx, seats, countdownTicks)        // try/catch → force end on exception
each tick while MINIGAME:
    game.tick(tick)
    if game.wantsSnapshots(): for each connected seat v:
        out.clear(); out.put(gameId); out.putInt(tick); game.writeSnapshotFor(v, tick, out); out.flip();
        conn(v).sendUnreliable(MsgType.SNAPSHOT, out, tick, now)      // tag = tick
    if game.isComplete() or ticksInState >= game.maxDurationTicks(): → RESULTS
on Connection.onMessage(ch 2 or 3) from player p:
    gameId = body.get() & 0xFF; if (gameId != running.code) { count stale; return; }
    game.onMessage(p, type, body)
on Connection.onPacketAcked(seq, tag) from player p while realtime game running and tag >= 0:
    game.onSnapshotAcked(p, tag)
enter RESULTS:
    placements = game.placements() (fill any missing seat with last place)
    points = Scoring.pointsFor(placement); totals += points
    broadcast MINIGAME_END
```

## 3. Client side (`core`)

```java
package evogen.client.games;

public interface ClientMinigame extends Disposable {
    MinigameId id();
    /** Called on MINIGAME_START. */
    void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks);
    /** TURN_PROMPT / EVENT / PRIVATE_EVENT / REVEAL / COMMIT / SNAPSHOT for this game (gameId consumed). */
    void onMessage(int type, ByteBuffer body);
    /** Exactly 30 Hz from the GameScreen accumulator: sample input, predict, send. */
    void fixedTick();
    /** Every frame, before drawing: animations, interpolation clocks. */
    void update(float delta);
    void drawWorld(GameRenderContext r, float alpha);   // layers 0–4, world space (camera)
    void drawHud(GameRenderContext r);                  // layer 5, screen space
    void drawDebug(GameRenderContext r);                // layer 7, only when F4 is on
    /** Optional Scene2D actors (buttons) added to the GameScreen stage; may return null. */
    Actor buildUi(Skin skin);
}
```

`GameRenderContext` gives: `SpriteBatch batch`, `ShapeRenderer shapes`, `OrthographicCamera camera`,
`Assets assets`, `Fonts fonts`, `Audio audio`, `Particles particles`, `ScreenShake shake`,
`ClientSession session`, `ClientModel model`, `NetSnapshot net` (latest metrics),
`DebugFlags debug`. Views send with `session.sendReliable(CH_TURN, MsgType.TURN_ACTION, bytes)` or
`session.sendInput(bytes)`.

`ClientMinigameRegistry.create(MinigameId)` returns the view; unknown or unfinished games return
`StubView`. Each registry entry also supplies an `IntroCard` (title, three rule lines, control
keycaps, accent colour, icon path) used by `IntroScreen`.

## 4. Bots (`netclient`)

```java
package evogen.netclient.bot;

public interface BotBrain {
    void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks);
    void onMessage(int type, ByteBuffer body, BotActions out);
    void onTick(BotActions out);    // 30 Hz
}
public interface BotActions {
    void sendReliable(int channel, int type, byte[] body, int len);
    void sendInput(byte[] body, int len);
    java.util.SplittableRandom random();
    long nowNanos();
}
```

Bots act with small human-like delays (randomised 0.4–1.5 s for turn decisions) so the UI shows
"thinking" and races between bots look natural.

## 5. Stub game (keeps the 5-game playlist alive)

`StubGame` (server): `onStart` records the start tick; completes after 150 ticks; placements are a
random permutation from `ctx.random()`. `StubView` (client): shows the game's intro art/title in the
middle of the screen, "Coming soon — this round awards random points", a progress ring, and each
player's avatar doing an idle bob. `StubBotBrain` does nothing. `MinigameRegistry` maps
KING_OF_THE_HILL and SHADOW_HUNT to the stub until T13+ replaces them.

## 6. Reconnection catch-up

When a seat's connection comes back during a session (JOIN after WELCOME with `inSession = 1`),
`Session.onReconnected(p)` sends, in this order, reliably on channel 1:

1. `SESSION_START` (players, playlist)
2. The current state's message: `BOARD_STATE`, `MINIGAME_INTRO`, `MINIGAME_START`, `MINIGAME_END` or
   `SESSION_END` (with the *remaining* duration)
3. If a minigame is running: `game.onConnectionChanged(p, true)`, which must send that player a full
   `EVENT STATE_SYNC` (turn games) — including that player's own private information again — or
   simply let the next snapshot be full (realtime games: reset that viewer's baseline to −1).

The client treats these exactly like normal messages, so no special client code path exists beyond
"accept a SESSION_START while not in the lobby".

## 7. Lifecycle sequence (one round)

```
Server Session          Server Game             Client (ClientModel + screens)      Client View
BOARD_STATE ─────────────────────────────────► BoardScreen (5 s)
MINIGAME_INTRO ──────────────────────────────► IntroScreen (6 s, rules card)
MINIGAME_START ─────────► onStart ───────────► GameScreen ─────────────────────────► begin()
                          TURN_PROMPT/EVENT ──► route by gameId ───────────────────► onMessage()
                ◄──────── onMessage ◄──────── TURN_ACTION / INPUT_CMD ◄──────────── fixedTick()/buttons
                          isComplete
MINIGAME_END ────────────────────────────────► ResultsScreen (5 s)
```

## 8. Definition of done for any minigame

- [ ] Server game unit test: a fake `GameContext` + scripted actions reaches `isComplete()` and the
      expected placements.
- [ ] 4 headless bots finish the game 10 times in a row without exceptions (`BotMain` + `--playlist=<id>`).
- [ ] Human + 3 bots: playable, intro → game → results, scores correct.
- [ ] Works at preset `wifi` (150 ms / 5 %) without stuck states.
- [ ] Disconnect a client mid-game: game continues; reconnect restores the right state within 10 s.
- [ ] Debug overlay (F4) shows the game's networking concept.
- [ ] Visual checklist in the game's spec is complete.
