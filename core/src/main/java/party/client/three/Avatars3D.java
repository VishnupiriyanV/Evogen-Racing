package party.client.three;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.math.Vector3;
import party.client.services.Palette;

/**
 * Players in 3D: the Kenney Cube Pet that matches their avatar (duck -> chick, frog -> caterpillar,
 * bear -> polar bear, the rest by name) standing on a glowing ring in their seat colour.
 * Without the model files, a rounded block in the seat colour stands in.
 */
public final class Avatars3D {
    /** Height of a pet at scale 1, world units. */
    public static final float HEIGHT = 1.5f;

    private final Models models;

    public Avatars3D(Models models) {
        this.models = models;
    }

    /** A new instance of the pet for avatarIdx (callers keep it; the model is shared). */
    public ModelInstance pet(int avatarIdx, int colorIdx) {
        Model m = models.file("models/pets/pet_" + Math.floorMod(avatarIdx, 8) + ".obj");
        if (m != null) return new ModelInstance(m);
        return new ModelInstance(models.box("pet-fallback-" + colorIdx, 1.2f, 1.3f, 1.2f, Models.plain(Palette.player(colorIdx))));
    }

    /** The glowing seat-coloured ring a player stands on. */
    public ModelInstance base(int colorIdx) {
        Color c = Palette.player(colorIdx);
        // a softer glow than Models.glow: full emissive on top of the lit diffuse washes out to white
        com.badlogic.gdx.graphics.g3d.Material m = new com.badlogic.gdx.graphics.g3d.Material(
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createDiffuse(c),
                com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute.createEmissive(c.r * 0.45f, c.g * 0.45f, c.b * 0.45f, 1f));
        return new ModelInstance(models.cylinder("pet-base-" + colorIdx, 1.8f, 0.12f, 1.8f, 32, m));
    }

    /** Puts a pet (and optionally its base) at a world position, facing yawDeg (0 = towards +z). */
    public static void place(ModelInstance pet, ModelInstance base, Vector3 at, float yawDeg, float scale) {
        pet.transform.setToTranslation(at.x, at.y + (base != null ? 0.12f * scale : 0), at.z).rotate(Vector3.Y, yawDeg).scale(scale, scale, scale);
        if (base != null) base.transform.setToTranslation(at.x, at.y + 0.06f * scale, at.z).scale(scale, scale, scale);
    }
}
