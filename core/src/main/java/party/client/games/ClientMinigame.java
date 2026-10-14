package party.client.games;

import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Disposable;
import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.netclient.ClientModel;

/** Client side of one minigame (docs/04 §3). Render thread only. */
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
    /** 3D views draw their world here (batch not begun), before drawWorld and the HUD. */
    default void render3D(GameRenderContext r, float alpha) {}
    /** Layers 0-4, world space. */
    void drawWorld(GameRenderContext r, float alpha);
    /** Layer 5, screen space. */
    void drawHud(GameRenderContext r);
    /** Layer 7, only when F4 is on. */
    void drawDebug(GameRenderContext r);
    /** Optional Scene2D actors added to the GameScreen stage; may return null. */
    Actor buildUi(Skin skin);

    /** True if the view shows its own start countdown (GameScreen then skips READY?/START!). */
    default boolean showsOwnCountdown() { return false; }
    /** Extra netgraph lines (prediction, buffers); false = use the default. Called 4 times a second. */
    default boolean netGraphLines(StringBuilder line2, StringBuilder line3) { return false; }
    /** True if drawWorld paints the whole background itself (otherwise the party background is drawn). */
    default boolean drawsOwnBackground() { return false; }
    /** Keyboard input while this game runs; return true if used. */
    default boolean keyDown(int keycode) { return false; }
    default boolean keyUp(int keycode) { return false; }
    /** Mouse position in world coordinates, for hover effects. */
    default void mouseMoved(float x, float y) {}
    /** Mouse click in world coordinates; return true if used. */
    default boolean click(float x, float y) { return false; }
    /** Extra CSV columns: predErrPx, maxCorrPx, pendingInputs, snapBuffer, extrapolating, snapshotBytes, undecodable, interpDelayMs. */
    default Object[] csvExtras() { return null; }
}
