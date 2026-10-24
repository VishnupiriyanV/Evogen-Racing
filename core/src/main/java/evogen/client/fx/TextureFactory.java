package evogen.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.NinePatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Disposable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class TextureFactory implements Disposable {
    private static final int GLOW_SIZE = 128;
    private static final int CIRCLE_SIZE = 128;
    private static final int BADGE_SIZE = 64;
    private static final int HELMET_SIZE = 128;
    public static final int HELMET_PATTERNS = 8;
    private static final int SUPERSAMPLE = 4;

    private final List<Texture> owned = new ArrayList<>();
    private final Map<Integer, NinePatch> patches = new HashMap<>();
    private final Map<Integer, NinePatch> dashed = new HashMap<>();
    public final TextureRegion white;
    public final Texture glow;
    public final Texture circle;
    public final Texture ring;
    public final Texture vignette;
    public final Texture burst;
    public final Texture iris;
    public final Texture[] badges = new Texture[4];
    /** Side-view racing helmet facing right, in white masks to tint: shell, visor, gloss, 8 stripe patterns. */
    public final Texture helmetShell, helmetVisor, helmetShine;
    public final Texture[] helmetStripes = new Texture[HELMET_PATTERNS];

    public TextureFactory() {
        Pixmap px = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
        px.setColor(Color.WHITE);
        px.fill();
        white = new TextureRegion(own(px));
        glow = own(glowPixmap(GLOW_SIZE));
        circle = own(shapePixmap(CIRCLE_SIZE, (x, y) -> x * x + y * y <= 1));
        ring = own(shapePixmap(CIRCLE_SIZE, (x, y) -> {
            float d = x * x + y * y;
            return d <= 1 && d >= 0.72f;
        }));
        vignette = own(vignettePixmap());
        burst = own(burstPixmap(128, 10));
        iris = own(shapePixmap(256, (x, y) -> x * x + y * y > 0.98f));
        badges[0] = own(shapePixmap(BADGE_SIZE, (x, y) -> y >= -0.8f && y <= 0.9f - 0 && Math.abs(x) <= (0.9f - y) * 0.58f));
        badges[1] = own(shapePixmap(BADGE_SIZE, (x, y) -> Math.abs(x) <= 0.8f && Math.abs(y) <= 0.8f));
        badges[2] = own(shapePixmap(BADGE_SIZE, (x, y) -> x * x + y * y <= 0.85f));
        badges[3] = own(shapePixmap(BADGE_SIZE, (x, y) -> Math.abs(x) + Math.abs(y) <= 0.95f));
        helmetShell = own(shapePixmap(HELMET_SIZE, TextureFactory::inShell));
        helmetVisor = own(shapePixmap(HELMET_SIZE, TextureFactory::inVisor));
        helmetShine = own(shapePixmap(HELMET_SIZE, (x, y) -> inShell(x, y) && !inVisor(x, y)
                && sq((x + 0.12f) / 0.55f) + sq((y - 0.52f) / 0.16f) <= 1));
        for (int i = 0; i < HELMET_PATTERNS; i++) {
            int pattern = i;
            helmetStripes[i] = own(shapePixmap(HELMET_SIZE, (x, y) -> inShell(x, y) && !inVisor(x, y) && inStripe(pattern, x, y)));
        }
    }

    public NinePatch roundedPatch(int radius) {
        return patches.computeIfAbsent(radius, r -> {
            int size = 2 * r + 2;
            Texture t = own(roundedRectPixmap(size, size, r));
            return new NinePatch(new TextureRegion(t), r, r, r, r);
        });
    }

    public NinePatch dashedPatch(int radius) {
        return dashed.computeIfAbsent(radius, r -> {
            int size = 2 * r + 34;
            Texture t = own(dashedPixmap(size, r));
            return new NinePatch(new TextureRegion(t), r + 1, r + 1, r + 1, r + 1);
        });
    }

    private Texture own(Pixmap pm) {
        Texture t = new Texture(pm);
        t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        pm.dispose();
        owned.add(t);
        return t;
    }

    private static Pixmap roundedRectPixmap(int w, int h, int radius) {
        Pixmap pm = new Pixmap(w, h, Pixmap.Format.RGBA8888);
        pm.setBlending(Pixmap.Blending.None);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float px = x + 0.5f, py = y + 0.5f;
                float qx = Math.max(Math.abs(px - w / 2f) - (w / 2f - radius), 0);
                float qy = Math.max(Math.abs(py - h / 2f) - (h / 2f - radius), 0);
                float d = (float) Math.sqrt(qx * qx + qy * qy) - radius;
                float a = MathUtils.clamp(0.5f - d, 0f, 1f);
                pm.drawPixel(x, y, Color.rgba8888(1, 1, 1, a));
            }
        }
        return pm;
    }

    private static Pixmap dashedPixmap(int size, int radius) {
        Pixmap pm = new Pixmap(size, size, Pixmap.Format.RGBA8888);
        pm.setBlending(Pixmap.Blending.None);
        float half = size / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float px = x + 0.5f, py = y + 0.5f;
                float qx = Math.max(Math.abs(px - half) - (half - radius), 0);
                float qy = Math.max(Math.abs(py - half) - (half - radius), 0);
                float d = (float) Math.sqrt(qx * qx + qy * qy) - radius;
                float edge = MathUtils.clamp(1.5f - Math.abs(d + 1.5f), 0f, 1f);
                boolean dash = ((x + y) / 10) % 2 == 0;
                pm.drawPixel(x, y, Color.rgba8888(1, 1, 1, dash ? edge : 0));
            }
        }
        return pm;
    }

    private static Pixmap glowPixmap(int size) {
        Pixmap pm = new Pixmap(size, size, Pixmap.Format.RGBA8888);
        pm.setBlending(Pixmap.Blending.None);
        float c = size / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float d = Math.min(1f, (float) Math.hypot(x + 0.5f - c, y + 0.5f - c) / c);
                float a = (1 - d) * (1 - d);
                pm.drawPixel(x, y, Color.rgba8888(1, 1, 1, a));
            }
        }
        return pm;
    }

    private static Pixmap vignettePixmap() {
        int w = 256, h = 144;
        Pixmap pm = new Pixmap(w, h, Pixmap.Format.RGBA8888);
        pm.setBlending(Pixmap.Blending.None);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float dx = (x + 0.5f - w / 2f) / (w / 2f), dy = (y + 0.5f - h / 2f) / (h / 2f);
                float d = Math.min(1f, (float) Math.sqrt(dx * dx + dy * dy) / 1.4142f);
                pm.drawPixel(x, y, Color.rgba8888(0, 0, 0, 0.55f * d * d));
            }
        }
        return pm;
    }

    private static float sq(float v) { return v * v; }

    /** Dome with a flat rear rim plus a chin bar jutting forward; x points forward (right), y up, both in -1..1. */
    private static boolean inShell(float x, float y) {
        boolean dome = sq((x + 0.06f) / 0.82f) + sq((y - 0.10f) / 0.74f) <= 1 && y >= -0.40f;
        float cx = (x - 0.26f) / 0.52f, cy = (y + 0.33f) / 0.31f;
        boolean chin = x >= -0.20f && cx * cx * cx * cx + cy * cy * cy * cy <= 1;
        return dome || chin;
    }

    /** Wide visor opening on the front of the dome. */
    private static boolean inVisor(float x, float y) {
        float dx = (x - 0.48f) / 0.40f, dy = (y - 0.08f) / 0.19f;
        return dx * dx * dx * dx + dy * dy * dy * dy <= 1 && sq((x + 0.06f) / 0.76f) + sq((y - 0.10f) / 0.68f) <= 1;
    }

    /** The avatar index picks one of eight livery patterns; each reads differently at 24 px. */
    private static boolean inStripe(int pattern, float x, float y) {
        return switch (pattern) {
            case 0 -> y >= 0.30f && y <= 0.46f;
            case 1 -> (y >= 0.24f && y <= 0.32f) || (y >= 0.42f && y <= 0.50f);
            case 2 -> Math.abs(x + y * 0.9f + 0.05f) <= 0.15f;
            case 3 -> Math.abs(y - 0.30f + Math.abs(x + 0.15f) * 0.7f) <= 0.10f;
            case 4 -> y >= 0.40f;
            case 5 -> y <= -0.24f;
            case 6 -> x <= -0.42f;
            default -> sq(x + 0.40f) + sq(y - 0.30f) <= 0.016f || sq(x + 0.02f) + sq(y - 0.52f) <= 0.012f
                    || sq(x - 0.30f) + sq(y - 0.40f) <= 0.010f || sq(x + 0.62f) + sq(y + 0.02f) <= 0.010f;
        };
    }

    private interface Inside { boolean test(float x, float y); }

    private static Pixmap shapePixmap(int size, Inside inside) {
        Pixmap pm = new Pixmap(size, size, Pixmap.Format.RGBA8888);
        pm.setBlending(Pixmap.Blending.None);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int hits = 0;
                for (int sy = 0; sy < SUPERSAMPLE; sy++) {
                    for (int sx = 0; sx < SUPERSAMPLE; sx++) {
                        float fx = (x + (sx + 0.5f) / SUPERSAMPLE) / size * 2 - 1;
                        float fy = 1 - (y + (sy + 0.5f) / SUPERSAMPLE) / size * 2;
                        if (inside.test(fx, fy)) hits++;
                    }
                }
                pm.drawPixel(x, y, Color.rgba8888(1, 1, 1, hits / (float) (SUPERSAMPLE * SUPERSAMPLE)));
            }
        }
        return pm;
    }

    private static Pixmap burstPixmap(int size, int points) {
        return shapePixmap(size, (x, y) -> {
            float r = (float) Math.sqrt(x * x + y * y);
            float a = MathUtils.atan2(y, x);
            float spike = (float) Math.abs(Math.cos(a * points / 2f));
            return r <= 0.45f + 0.5f * spike * spike;
        });
    }

    @Override
    public void dispose() {
        owned.forEach(Texture::dispose);
    }
}
