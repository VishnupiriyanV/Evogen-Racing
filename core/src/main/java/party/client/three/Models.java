package party.client.three;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.utils.Disposable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import party.client.services.Assets;

/**
 * Procedural 3D models (boxes, cylinders, spheres, cones) with plain or glowing materials, cached,
 * plus models from files via the asset service. Everything a game shows has a procedural fallback,
 * so the game runs with no model files at all.
 */
public final class Models implements Disposable {
    public static final long ATTRS = VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal;

    private final ModelBuilder builder = new ModelBuilder();
    private final Map<String, Model> cache = new HashMap<>();
    private final List<Model> owned = new ArrayList<>();
    private final Assets assets;

    public Models(Assets assets) {
        this.assets = assets;
    }

    public static Material plain(Color c) {
        return new Material(ColorAttribute.createDiffuse(c), ColorAttribute.createSpecular(0.15f, 0.15f, 0.15f, 1f),
                FloatAttribute.createShininess(12f));
    }

    /** Lit by itself: neon tubes, lamps, glowing gems. */
    public static Material glow(Color c) {
        return new Material(ColorAttribute.createDiffuse(c), ColorAttribute.createEmissive(c));
    }

    public static Material translucent(Color c, float alpha) {
        return new Material(ColorAttribute.createDiffuse(c), ColorAttribute.createEmissive(c),
                new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, alpha));
    }

    /** Visible from both sides (ribbons and walls built from single quads). */
    public static Material doubleSided(Material m) {
        m.set(com.badlogic.gdx.graphics.g3d.attributes.IntAttribute.createCullFace(GL20.GL_NONE));
        return m;
    }

    public Model box(String key, float w, float h, float d, Material m) {
        return cache.computeIfAbsent("box:" + key, k -> own(builder.createBox(w, h, d, m, ATTRS)));
    }

    public Model cylinder(String key, float w, float h, float d, int divisions, Material m) {
        return cache.computeIfAbsent("cyl:" + key, k -> own(builder.createCylinder(w, h, d, divisions, m, ATTRS)));
    }

    public Model sphere(String key, float d, int divisions, Material m) {
        return cache.computeIfAbsent("sph:" + key, k -> own(builder.createSphere(d, d, d, divisions, divisions, m, ATTRS)));
    }

    public Model cone(String key, float w, float h, float d, int divisions, Material m) {
        return cache.computeIfAbsent("cone:" + key, k -> own(builder.createCone(w, h, d, divisions, m, ATTRS)));
    }

    /** Builds a multi-part model once: the callback adds parts with the given builder. */
    public Model custom(String key, java.util.function.Consumer<ModelBuilder> parts) {
        return cache.computeIfAbsent("custom:" + key, k -> {
            builder.begin();
            parts.accept(builder);
            return own(builder.end());
        });
    }

    /** A part with its own material inside a custom model. */
    public static MeshPartBuilder part(ModelBuilder b, String id, Material m) {
        return b.part(id, GL20.GL_TRIANGLES, ATTRS, m);
    }

    /** The model in a file (OBJ), or null if it is missing: callers then use a procedural one. */
    public Model file(String path) {
        return assets.model(path);
    }

    public static ModelInstance tint(ModelInstance inst, Color c) {
        for (Material m : inst.materials) {
            ColorAttribute d = (ColorAttribute) m.get(ColorAttribute.Diffuse);
            if (d != null) d.color.set(c);
            else m.set(ColorAttribute.createDiffuse(c));
        }
        return inst;
    }

    private Model own(Model m) {
        owned.add(m);
        return m;
    }

    @Override
    public void dispose() {
        owned.forEach(Model::dispose);
    }
}
