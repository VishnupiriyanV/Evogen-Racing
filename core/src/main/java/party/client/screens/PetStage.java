package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import party.client.MiniPartyGame;
import party.client.three.Avatars3D;
import party.client.three.Scene3D;

/**
 * The 3D players on the menu screens: each player's Cube Pet on its glowing seat ring, standing on
 * the floor under a 2D anchor point of the screen layout (so 2D cards and 3D pets line up).
 */
final class PetStage {
    private static final int MAX = 4;
    private static final float REFERENCE_DISTANCE = 11f;

    private final MiniPartyGame game;
    private final Scene3D scene;
    private final ModelInstance[] pets = new ModelInstance[MAX], bases = new ModelInstance[MAX];
    private final int[] petAvatar = {-1, -1, -1, -1};
    private final Array<ModelInstance> frame = new Array<>();
    private final Vector3 at = new Vector3(), center = new Vector3();

    PetStage(MiniPartyGame game) {
        this.game = game;
        this.scene = game.scene3D;
    }

    /** Menu lighting and a fixed camera looking at the floor in front of the cards. */
    void begin() {
        scene.disableShadows();
        scene.clearPointLights();
        scene.setMood(new Color(0.55f, 0.52f, 0.62f, 1f), new Color(0.95f, 0.92f, 0.88f, 1f));
        scene.setSunDirection(-0.3f, -1f, -0.6f);
        scene.camera.fieldOfView = 40;
        scene.camera.position.set(0, 3.2f, 9f);
        scene.camera.up.set(Vector3.Y);
        scene.camera.lookAt(0, 1.0f, 0);
        scene.camera.update();
        frame.clear();
    }

    /**
     * Adds the pet of a seat standing at a virtual-screen anchor (the point under its feet).
     * hop lifts it (world units); spin turns it (degrees, 0 = facing the camera).
     */
    void pet(int seat, int avatarIdx, int colorIdx, float vx, float vy, float scale, float hop, float spin) {
        if (pets[seat] == null || petAvatar[seat] != avatarIdx) {
            pets[seat] = game.renderContext.avatars3d.pet(avatarIdx, colorIdx);
            bases[seat] = game.renderContext.avatars3d.base(colorIdx);
            petAvatar[seat] = avatarIdx;
        }
        if (!scene.floorAt(vx, vy, at)) return;
        // same size on screen wherever the anchor is: scale with the distance from the camera
        scale *= at.dst(scene.camera.position) / REFERENCE_DISTANCE;
        at.y += hop * scale;
        Avatars3D.place(pets[seat], bases[seat], at, spin, scale);
        bases[seat].transform.setTranslation(at.x, 0.06f * scale, at.z);
        frame.add(pets[seat]);
        frame.add(bases[seat]);
    }

    void render() {
        if (frame.isEmpty()) return;
        scene.render(frame, center.setZero());
    }

    /** A gentle idle sway for pets, phase-shifted per seat. */
    static float sway(float time, int seat) {
        return MathUtils.sin(time * 1.6f + seat * 1.3f) * 18f;
    }
}
