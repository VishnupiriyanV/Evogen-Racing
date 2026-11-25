package evogen.client.three;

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
import evogen.client.services.AssetPaths;
import evogen.client.services.Assets;
import evogen.client.services.Palette;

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

    public static Material glow(Color c) {
        return new Material(ColorAttribute.createDiffuse(c), ColorAttribute.createEmissive(c));
    }

    public static Material translucent(Color c, float alpha) {
        return new Material(ColorAttribute.createDiffuse(c), ColorAttribute.createEmissive(c),
                new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, alpha));
    }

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

    public Model custom(String key, java.util.function.Consumer<ModelBuilder> parts) {
        return cache.computeIfAbsent("custom:" + key, k -> {
            builder.begin();
            parts.accept(builder);
            return own(builder.end());
        });
    }

    public static MeshPartBuilder part(ModelBuilder b, String id, Material m) {
        return b.part(id, GL20.GL_TRIANGLES, ATTRS, m);
    }

    public evogen.client.services.Assets assets() {
        return assets;
    }

    private static final int RED_MIN = 110;
    private static final float RED_DOMINANCE = 0.5f, PAINT_FULL = 225f;
    private final Map<Integer, com.badlogic.gdx.graphics.Texture> liveries = new HashMap<>();
    private com.badlogic.gdx.graphics.Pixmap liveryBase;

    /**
     * A car in a team's colours: the f2002 model with its red paint recoloured per team, else the Kenney
     * car with its grey panels tinted, else a coloured box. Material ids stay "livery"/"grey".
     */
    public ModelInstance teamCar(int colorIdx) {
        Model m = file(AssetPaths.CAR_MODEL);
        if (m != null) {
            ModelInstance inst = new ModelInstance(m);
            com.badlogic.gdx.graphics.Texture t = livery(colorIdx);
            if (t != null) {
                for (Material mat : inst.materials) {
                    if (mat.id.equals("livery")) mat.set(com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute.createDiffuse(t));
                }
            }
            return inst;
        }
        m = file(AssetPaths.CAR_FALLBACK);
        if (m != null) {
            ModelInstance inst = new ModelInstance(m);
            for (Material mat : inst.materials) {
                if (mat.id.equals("grey")) mat.set(ColorAttribute.createDiffuse(Palette.player(colorIdx)));
            }
            return inst;
        }
        return new ModelInstance(box("car-fallback-" + colorIdx, 0.7f, 0.35f, 1.4f, plain(Palette.player(colorIdx))));
    }

    private com.badlogic.gdx.graphics.Texture livery(int colorIdx) {
        com.badlogic.gdx.graphics.Texture cached = liveries.get(colorIdx);
        if (cached != null) return cached;
        if (liveryBase == null) {
            if (!assets.exists(AssetPaths.CAR_LIVERY)) return null;
            liveryBase = new com.badlogic.gdx.graphics.Pixmap(com.badlogic.gdx.Gdx.files.internal(AssetPaths.CAR_LIVERY));
        }
        com.badlogic.gdx.graphics.Pixmap p = new com.badlogic.gdx.graphics.Pixmap(liveryBase.getWidth(), liveryBase.getHeight(),
                com.badlogic.gdx.graphics.Pixmap.Format.RGBA8888);
        p.setBlending(com.badlogic.gdx.graphics.Pixmap.Blending.None);
        Color team = Palette.player(colorIdx);
        for (int y = 0; y < p.getHeight(); y++) {
            for (int x = 0; x < p.getWidth(); x++) {
                int c = liveryBase.getPixel(x, y);
                int r = c >>> 24, g = (c >>> 16) & 0xFF, b = (c >>> 8) & 0xFF, a = c & 0xFF;
                if (r > RED_MIN && g < r * RED_DOMINANCE && b < r * RED_DOMINANCE) {
                    float k = Math.min(1.15f, r / PAINT_FULL);
                    c = (Math.min(255, (int) (team.r * 255 * k)) << 24) | (Math.min(255, (int) (team.g * 255 * k)) << 16)
                            | (Math.min(255, (int) (team.b * 255 * k)) << 8) | a;
                }
                p.drawPixel(x, y, c);
            }
        }
        com.badlogic.gdx.graphics.Texture t = new com.badlogic.gdx.graphics.Texture(p, true);
        t.setFilter(com.badlogic.gdx.graphics.Texture.TextureFilter.MipMapLinearLinear, com.badlogic.gdx.graphics.Texture.TextureFilter.Linear);
        p.dispose();
        liveries.put(colorIdx, t);
        return t;
    }

    /** Materials named "..._glow" in an OBJ (LED heads, light strips) shine at night: emissive = their diffuse. */
    static final String GLOW_SUFFIX = "_glow";

    public Model file(String path) {
        Model m = assets.model(path);
        if (m == null) return null;
        for (Material mat : m.materials) {
            if (mat.id == null || !mat.id.endsWith(GLOW_SUFFIX) || mat.has(ColorAttribute.Emissive)) continue;
            ColorAttribute d = (ColorAttribute) mat.get(ColorAttribute.Diffuse);
            if (d != null) mat.set(ColorAttribute.createEmissive(d.color));
        }
        return m;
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
        liveries.values().forEach(com.badlogic.gdx.graphics.Texture::dispose);
        if (liveryBase != null) liveryBase.dispose();
    }
}
