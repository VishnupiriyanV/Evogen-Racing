package evogen.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import evogen.client.EvogenGame;
import evogen.client.three.Avatars3D;
import evogen.client.three.Scene3D;

final class PetStage {
    private static final int MAX = evogen.common.game.GameConstants.MAX_PLAYERS;
    private static final float REFERENCE_DISTANCE = 11f;

    private final EvogenGame game;
    private final Scene3D scene;
    private final ModelInstance[] pets = new ModelInstance[MAX], bases = new ModelInstance[MAX];
    private final int[] petAvatar = new int[MAX];
    private final ModelInstance[] cars = new ModelInstance[MAX];
    private static final float CAR_SIZE = 1.3f;
    private final Array<ModelInstance> frame = new Array<>();
    private final Vector3 at = new Vector3(), center = new Vector3();

    PetStage(EvogenGame game) {
        this.game = game;
        java.util.Arrays.fill(petAvatar, -1);
        this.scene = game.scene3D;
    }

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

    void pet(int seat, int avatarIdx, int colorIdx, float vx, float vy, float scale, float hop, float spin) {
        if (pets[seat] == null || petAvatar[seat] != avatarIdx) {
            pets[seat] = game.renderContext.avatars3d.pet(avatarIdx, colorIdx);
            bases[seat] = game.renderContext.avatars3d.base(colorIdx);
            petAvatar[seat] = avatarIdx;
        }
        if (!scene.floorAt(vx, vy, at)) return;
        scale *= at.dst(scene.camera.position) / REFERENCE_DISTANCE;
        at.y += hop * scale;
        Avatars3D.place(pets[seat], bases[seat], at, spin, scale);
        bases[seat].transform.setTranslation(at.x, 0.06f * scale, at.z);
        frame.add(pets[seat]);
        frame.add(bases[seat]);
    }

    /** A team car on a coloured turntable, for screens that show the cars rather than the drivers. */
    void car(int slot, int colorIdx, float vx, float vy, float scale, float yawDeg) {
        if (cars[slot] == null) {
            cars[slot] = game.renderContext.avatars3d.car(colorIdx);
            bases[slot] = game.renderContext.avatars3d.base(colorIdx);
        }
        if (!scene.floorAt(vx, vy, at)) return;
        scale *= at.dst(scene.camera.position) / REFERENCE_DISTANCE;
        Avatars3D.place(cars[slot], bases[slot], at, yawDeg, scale * CAR_SIZE);
        bases[slot].transform.setToTranslation(at.x, 0.06f * scale, at.z).scale(scale, scale, scale);
        frame.add(cars[slot]);
        frame.add(bases[slot]);
    }

    void render() {
        if (frame.isEmpty()) return;
        scene.render(frame, center.setZero());
    }

    static float sway(float time, int seat) {
        return MathUtils.sin(time * 1.6f + seat * 1.3f) * 18f;
    }
}
