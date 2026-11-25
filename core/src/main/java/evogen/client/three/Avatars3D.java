package evogen.client.three;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.math.Vector3;
import evogen.client.services.Palette;

public final class Avatars3D {
    public static final float HEIGHT = 1.5f;
    private static final float PLINTH_TINT = 0.10f, PLINTH_GLOW = 0.05f;

    private final Models models;

    public Avatars3D(Models models) {
        this.models = models;
    }

    public ModelInstance pet(int avatarIdx, int colorIdx) {
        Model m = models.file("models/pets/pet_" + Math.floorMod(avatarIdx, 8) + ".obj");
        if (m != null) return new ModelInstance(m);
        return new ModelInstance(models.box("pet-fallback-" + colorIdx, 1.2f, 1.3f, 1.2f, Models.plain(Palette.player(colorIdx))));
    }

    /** The Racing Kit car with its grey body panels painted in the player's team colour. */
    public ModelInstance car(int colorIdx) {
        return models.teamCar(colorIdx);
    }

    /** A graphite plinth with only a faint team-colour glow, so the car (not the stand) carries the colour. */
    public ModelInstance base(int colorIdx) {
        Color c = Palette.player(colorIdx);
        Color body = Palette.BG_DEEP.cpy().lerp(c, PLINTH_TINT);
        com.badlogic.gdx.graphics.g3d.Material m = new com.badlogic.gdx.graphics.g3d.Material(
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createDiffuse(body),
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createEmissive(c.r * PLINTH_GLOW, c.g * PLINTH_GLOW, c.b * PLINTH_GLOW, 1f));
        return new ModelInstance(models.cylinder("plinth-" + colorIdx, 1.8f, 0.12f, 1.8f, 48, m));
    }

    public static void place(ModelInstance pet, ModelInstance base, Vector3 at, float yawDeg, float scale) {
        pet.transform.setToTranslation(at.x, at.y + (base != null ? 0.12f * scale : 0), at.z).rotate(Vector3.Y, yawDeg).scale(scale, scale, scale);
        if (base != null) base.transform.setToTranslation(at.x, at.y + 0.06f * scale, at.z).scale(scale, scale, scale);
    }
}
