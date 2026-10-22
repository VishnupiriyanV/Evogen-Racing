package party.client.games;

import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Disposable;
import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.netclient.ClientModel;

public interface ClientMinigame extends Disposable {
    MinigameId id();
    void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks);
    void onMessage(int type, ByteBuffer body);
    void fixedTick();
    void update(float delta);
    default void render3D(GameRenderContext r, float alpha) {}
    void drawWorld(GameRenderContext r, float alpha);
    void drawHud(GameRenderContext r);
    void drawDebug(GameRenderContext r);
    Actor buildUi(Skin skin);

    default boolean showsOwnCountdown() { return false; }
    default boolean netGraphLines(StringBuilder line2, StringBuilder line3) { return false; }
    default boolean drawsOwnBackground() { return false; }
    default boolean keyDown(int keycode) { return false; }
    default boolean keyUp(int keycode) { return false; }
    default void mouseMoved(float x, float y) {}
    default boolean click(float x, float y) { return false; }
    default Object[] csvExtras() { return null; }
}
