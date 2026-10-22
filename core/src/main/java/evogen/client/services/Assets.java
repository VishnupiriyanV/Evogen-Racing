package evogen.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.assets.AssetManager;
import com.badlogic.gdx.assets.loaders.TextureLoader;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Disposable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import evogen.common.util.Log;

public final class Assets implements Disposable {
    private static final int PLACEHOLDER_SIZE = 64;

    private final AssetManager manager = new AssetManager();
    private final Map<String, Texture> placeholders = new HashMap<>();
    private final Set<String> warned = new HashSet<>();

    public void queueAll() {
        TextureLoader.TextureParameter linear = new TextureLoader.TextureParameter();
        linear.minFilter = Texture.TextureFilter.Linear;
        linear.magFilter = Texture.TextureFilter.Linear;
        for (String path : AssetPaths.allTextures()) {
            if (exists(path)) manager.load(path, Texture.class, path.startsWith(BRAND) ? mipmapped() : linear);
            else warnMissing(path);
        }
    }

    private static final String BRAND = "brand/";

    private static TextureLoader.TextureParameter mipmapped() {
        TextureLoader.TextureParameter p = new TextureLoader.TextureParameter();
        p.genMipMaps = true;
        p.minFilter = Texture.TextureFilter.MipMapLinearLinear;
        p.magFilter = Texture.TextureFilter.Linear;
        return p;
    }

    public boolean update() { return manager.update(); }
    public float progress() { return manager.getProgress(); }

    public boolean exists(String path) {
        return Gdx.files.internal(path).exists();
    }

    public Texture texture(String path) {
        if (manager.isLoaded(path)) return manager.get(path, Texture.class);
        if (exists(path)) {
            boolean brand = path.startsWith(BRAND);
            if (brand) manager.load(path, Texture.class, mipmapped());
            else manager.load(path, Texture.class);
            manager.finishLoadingAsset(path);
            Texture t = manager.get(path, Texture.class);
            if (!brand) t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            return t;
        }
        warnMissing(path);
        return placeholders.computeIfAbsent(path, Assets::placeholder);
    }

    /** A repeating, mipmapped texture for surfaces; null when the file is missing (callers fall back). */
    public Texture tiled(String path) {
        if (!exists(path)) {
            warnMissing(path);
            return null;
        }
        if (!manager.isLoaded(path)) {
            manager.load(path, Texture.class, mipmapped());
            manager.finishLoadingAsset(path);
        }
        Texture t = manager.get(path, Texture.class);
        t.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat);
        t.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear);
        return t;
    }

    public boolean has(String path) {
        return manager.isLoaded(path) || exists(path);
    }

    public com.badlogic.gdx.graphics.g3d.Model model(String path) {
        if (!exists(path)) {
            warnMissing(path);
            return null;
        }
        try {
            if (!manager.isLoaded(path)) {
                manager.load(path, com.badlogic.gdx.graphics.g3d.Model.class,
                        new com.badlogic.gdx.graphics.g3d.loader.ObjLoader.ObjLoaderParameters(true));
                manager.finishLoadingAsset(path);
            }
            return manager.get(path, com.badlogic.gdx.graphics.g3d.Model.class);
        } catch (RuntimeException e) {
            Log.warn("[Assets] cannot load model %s: %s", path, e.getMessage());
            return null;
        }
    }

    public TextureRegion region(String path) {
        return new TextureRegion(texture(path));
    }

    private void warnMissing(String path) {
        if (warned.add(path)) Log.info("[Assets] missing: %s (using fallback)", path);
    }

    private static Texture placeholder(String path) {
        Pixmap pm = new Pixmap(PLACEHOLDER_SIZE, PLACEHOLDER_SIZE, Pixmap.Format.RGBA8888);
        pm.setColor(new Color(0.55f, 0.52f, 0.6f, 1f));
        pm.fill();
        pm.setColor(new Color(0.35f, 0.32f, 0.4f, 1f));
        pm.drawRectangle(0, 0, PLACEHOLDER_SIZE, PLACEHOLDER_SIZE);
        Texture t = new Texture(pm);
        t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        pm.dispose();
        return t;
    }

    @Override
    public void dispose() {
        manager.dispose();
        for (Texture t : placeholders.values()) t.dispose();
    }
}
