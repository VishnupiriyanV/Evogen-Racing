package evogen.client.three;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.math.Vector3;
import evogen.client.services.Palette;

public final class Avatars3D {
    public static final float HEIGHT = 1.5f;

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
        Model m = models.file("models/race/raceCarWhite.obj");
        if (m == null) return new ModelInstance(models.box("car-fallback-" + colorIdx, 0.7f, 0.35f, 1.4f, Models.plain(Palette.player(colorIdx))));
        ModelInstance inst = new ModelInstance(m);
        for (com.badlogic.gdx.graphics.g3d.Material mat : inst.materials) {
            if (mat.id.equals("grey")) mat.set(com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createDiffuse(Palette.player(colorIdx)));
        }
        return inst;
    }

    public ModelInstance base(int colorIdx) {
        Color c = Palette.player(colorIdx);
        com.badlogic.gdx.graphics.g3d.Material m = new com.badlogic.gdx.graphics.g3d.Material(
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createDiffuse(c),
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createEmissive(c.r * 0.45f, c.g * 0.45f, c.b * 0.45f, 1f));
        return new ModelInstance(models.cylinder("pet-base-" + colorIdx, 1.8f, 0.12f, 1.8f, 32, m));
    }

    public static void place(ModelInstance pet, ModelInstance base, Vector3 at, float yawDeg, float scale) {
        pet.transform.setToTranslation(at.x, at.y + (base != null ? 0.12f * scale : 0), at.z).rotate(Vector3.Y, yawDeg).scale(scale, scale, scale);
        if (base != null) base.transform.setToTranslation(at.x, at.y + 0.06f * scale, at.z).scale(scale, scale, scale);
    }
}
