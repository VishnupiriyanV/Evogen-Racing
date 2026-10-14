package party.client.games.race;

import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import java.util.Random;

/**
 * Procedural surface textures for the night circuit: grass, asphalt, gravel and a soft light pool.
 * Generated from seeded noise so they look the same every run and need no files (assets stay
 * optional). All tile seamlessly and use Repeat wrapping.
 */
final class RaceTextures implements Disposable {
    private static final int SIZE = 256, SMALL = 128;
    private static final long SEED = 0x5EED_CAFEL;

    final Texture grass, asphalt, gravel, lightPool;

    RaceTextures() {
        grass = repeat(grass());
        asphalt = repeat(asphalt());
        gravel = repeat(gravel());
        lightPool = clamp(lightPool());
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

    /** Tileable value noise: a lattice of random values, smoothly interpolated, wrapping at the edge. */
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

    /** Night grass under floodlights: dark green, two mowing stripes per tile, blades as speckle. */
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

    /** Asphalt: blue-grey with fine aggregate speckle and faint darker patches. */
    private static Pixmap asphalt() {
        Random r = new Random(SEED + 1);
        float[][] patches = noise(SIZE, 8, r);
        Pixmap p = new Pixmap(SIZE, SIZE, Pixmap.Format.RGBA8888);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float v = 0.8f + 0.2f * patches[y][x] + (r.nextFloat() - 0.5f) * 0.3f;
                if (r.nextInt(40) == 0) v += 0.35f; // a light stone in the mix
                p.setColor(0.17f * v, 0.17f * v, 0.20f * v, 1f);
                p.drawPixel(x, y);
            }
        }
        return p;
    }

    /** Gravel trap: pale stones, coarse speckle. */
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

    /** A round soft spot of light: white with alpha falling off to the edge (drawn additively). */
    private static Pixmap lightPool() {
        Pixmap p = new Pixmap(SMALL, SMALL, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None); // store the alpha as written, do not blend onto clear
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
        grass.dispose();
        asphalt.dispose();
        gravel.dispose();
        lightPool.dispose();
    }
}
