package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import evogen.client.services.AssetPaths;
import evogen.client.services.Assets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

final class RaceTextures implements Disposable {
    private static final int SIZE = 256, SMALL = 128;
    private static final long SEED = 0x5EED_CAFEL;

    /** Photo textures from the asset service when present, otherwise generated ones; concrete may be null. */
    final Texture grass, asphalt, gravel, concrete, lightPool, sky, crowd;
    private final boolean photo;
    private final List<Texture> generated = new ArrayList<>();

    RaceTextures(Assets assets, Lighting lighting) {
        Texture g = assets.tiled(AssetPaths.TEX_GRASS), a = assets.tiled(AssetPaths.TEX_ASPHALT);
        Texture gr = assets.tiled(AssetPaths.TEX_GRAVEL);
        photo = g != null && a != null && gr != null;
        grass = g != null ? g : own(repeat(grass()));
        asphalt = a != null ? a : own(repeat(asphalt()));
        gravel = gr != null ? gr : own(repeat(gravel()));
        concrete = assets.tiled(AssetPaths.TEX_CONCRETE);
        lightPool = own(clamp(lightPool()));
        sky = own(clamp(sky(lighting)));
        crowd = own(repeat(crowd()));
    }

    /** Photo textures cover more ground per tile than the generated ones. */
    boolean photographic() {
        return photo;
    }

    private Texture own(Texture t) {
        generated.add(t);
        return t;
    }

    private static Texture repeat(Pixmap p) {
        Texture t = new Texture(p, true);
        p.dispose();
        t.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat);
        t.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear);
        return t;
    }

    private static Texture clamp(Pixmap p) {
        Texture t = new Texture(p);
        p.dispose();
        t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        return t;
    }

    private static float[][] noise(int size, int cells, Random r) {
        float[][] lattice = new float[cells][cells];
        for (float[] row : lattice) for (int i = 0; i < cells; i++) row[i] = r.nextFloat();
        float[][] out = new float[size][size];
        float step = size / (float) cells;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float fx = x / step, fy = y / step;
                int x0 = (int) fx, y0 = (int) fy;
                float tx = smooth(fx - x0), ty = smooth(fy - y0);
                int x1 = (x0 + 1) % cells, y1 = (y0 + 1) % cells;
                float a = lattice[y0 % cells][x0 % cells], b = lattice[y0 % cells][x1];
                float c = lattice[y1][x0 % cells], d = lattice[y1][x1];
                out[y][x] = lerp(lerp(a, b, tx), lerp(c, d, tx), ty);
            }
        }
        return out;
    }

    private static float smooth(float t) { return t * t * (3 - 2 * t); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private static Pixmap grass() {
        Random r = new Random(SEED);
        float[][] big = noise(SIZE, 4, r), mid = noise(SIZE, 16, r);
        Pixmap p = new Pixmap(SIZE, SIZE, Pixmap.Format.RGBA8888);
        for (int y = 0; y < SIZE; y++) {
            boolean stripe = (y / (SIZE / 2)) % 2 == 0;
            for (int x = 0; x < SIZE; x++) {
                float v = 0.55f + 0.25f * big[y][x] + 0.2f * mid[y][x] + (r.nextFloat() - 0.5f) * 0.35f;
                if (stripe) v *= 1.12f;
                p.setColor(0.11f * v, 0.30f * v, 0.13f * v, 1f);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    private static Pixmap asphalt() {
        Random r = new Random(SEED + 1);
        float[][] patches = noise(SIZE, 8, r);
        Pixmap p = new Pixmap(SIZE, SIZE, Pixmap.Format.RGBA8888);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float v = 0.8f + 0.2f * patches[y][x] + (r.nextFloat() - 0.5f) * 0.3f;
                if (r.nextInt(40) == 0) v += 0.35f;
                p.setColor(0.17f * v, 0.17f * v, 0.20f * v, 1f);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    private static Pixmap gravel() {
        Random r = new Random(SEED + 2);
        Pixmap p = new Pixmap(SMALL, SMALL, Pixmap.Format.RGBA8888);
        for (int y = 0; y < SMALL; y++) {
            for (int x = 0; x < SMALL; x++) {
                float v = 0.65f + r.nextFloat() * 0.35f;
                p.setColor(0.62f * v, 0.58f * v, 0.50f * v, 1f);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    /**
     * The lighting's horizon colour (the fog colour) to its zenith colour, mirrored about v = 0.5 so the sphere's UV
     * direction cannot matter; stars at night.
     */
    private static final int SKY_W = 1024, SKY_H = 512, STARS = 380;
    private static final float STAR_CLEAR = 0.1f;

    private static Pixmap sky(Lighting l) {
        Pixmap p = new Pixmap(SKY_W, SKY_H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        Color c = new Color();
        for (int y = 0; y < SKY_H; y++) {
            float up = Math.abs(y / (SKY_H - 1f) * 2f - 1f);
            c.set(l.skyHorizon()).lerp(l.skyZenith(), (float) Math.sqrt(up));
            p.setColor(c);
            p.fillRectangle(0, y, SKY_W, 1);
        }
        if (!l.stars()) return p;
        Random r = new Random(SEED + 7);
        for (int i = 0; i < STARS; i++) {
            int y = r.nextInt(SKY_H);
            float up = Math.abs(y / (SKY_H - 1f) * 2f - 1f);
            if (up < STAR_CLEAR) continue;
            float b = 0.35f + 0.65f * r.nextFloat();
            p.setColor(b * 0.85f, b * 0.9f, b, 1f);
            p.drawPixel(r.nextInt(SKY_W), y);
        }
        return p;
    }

    /** A packed bank of spectators: dark rows of heads in mixed shirt colours, a few bright flags. */
    private static final int CROWD_W = 256, CROWD_H = 128, CROWD_STEP = 6;
    private static final String[] SHIRTS = {"C8202A", "F2F2F5", "2D3A8C", "F5B800", "1F8A4C", "8A8F9C", "E8742A", "00A3B4"};

    private static Pixmap crowd() {
        Pixmap p = new Pixmap(CROWD_W, CROWD_H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        p.setColor(Color.valueOf("12141C"));
        p.fill();
        Random r = new Random(SEED + 11);
        Color c = new Color();
        for (int row = 0; row * CROWD_STEP < CROWD_H; row++) {
            for (int col = 0; col * CROWD_STEP < CROWD_W; col++) {
                int x = col * CROWD_STEP + (row % 2) * (CROWD_STEP / 2) + r.nextInt(2);
                int y = row * CROWD_STEP + r.nextInt(2);
                c.set(Color.valueOf(SHIRTS[r.nextInt(SHIRTS.length)])).mul(0.45f + 0.4f * r.nextFloat());
                p.setColor(c);
                p.fillRectangle(x - 2, y + 1, 5, 4);
                c.set(0.78f, 0.6f, 0.48f, 1f).mul(0.4f + 0.3f * r.nextFloat());
                p.setColor(c);
                p.fillCircle(x, y, 2);
            }
        }
        for (int i = 0; i < 14; i++) {
            c.set(Color.valueOf(SHIRTS[r.nextInt(SHIRTS.length)]));
            p.setColor(c);
            p.fillRectangle(r.nextInt(CROWD_W - 6), r.nextInt(CROWD_H - 6), 6, 4);
        }
        return p;
    }

    private static Pixmap lightPool() {
        Pixmap p = new Pixmap(SMALL, SMALL, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        float c = (SMALL - 1) / 2f;
        for (int y = 0; y < SMALL; y++) {
            for (int x = 0; x < SMALL; x++) {
                float d = (float) Math.hypot(x - c, y - c) / c;
                float a = d >= 1 ? 0 : (1 - d) * (1 - d);
                p.setColor(1f, 0.97f, 0.9f, a);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    @Override
    public void dispose() {
        for (Texture t : generated) t.dispose();
    }
}
