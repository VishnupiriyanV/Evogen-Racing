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
    final Texture grass, asphalt, gravel, concrete, lightPool, nightSky, panels, crowd;
    private final boolean photo, adsLoaded;
    /** World units one repeat of the board texture covers: six 8:1 ads of 4 units each (boards are 0.5 tall), or the generated four 2:1 boards of 1 unit each. */
    float panelTile() { return adsLoaded ? 24f : 4f; }
    private final List<Texture> generated = new ArrayList<>();

    RaceTextures(Assets assets) {
        Texture g = assets.tiled(AssetPaths.TEX_GRASS), a = assets.tiled(AssetPaths.TEX_ASPHALT);
        Texture gr = assets.tiled(AssetPaths.TEX_GRAVEL);
        photo = g != null && a != null && gr != null;
        grass = g != null ? g : own(repeat(grass()));
        asphalt = a != null ? a : own(repeat(asphalt()));
        gravel = gr != null ? gr : own(repeat(gravel()));
        concrete = assets.tiled(AssetPaths.TEX_CONCRETE);
        lightPool = own(clamp(lightPool()));
        nightSky = own(clamp(nightSky()));
        Texture ads = assets.tiled(AssetPaths.TEX_ADS);
        adsLoaded = ads != null;
        panels = ads != null ? ads : own(repeat(panels()));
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

    /** Navy at the horizon (the fog colour) to near-black overhead, mirrored about v = 0.5 so the sphere's UV direction cannot matter. */
    static final Color SKY_HORIZON = Color.valueOf("0C1630"), SKY_ZENITH = Color.valueOf("010206");
    private static final int SKY_W = 1024, SKY_H = 512, STARS = 380;
    private static final float STAR_CLEAR = 0.1f;

    private static Pixmap nightSky() {
        Pixmap p = new Pixmap(SKY_W, SKY_H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        Color c = new Color();
        for (int y = 0; y < SKY_H; y++) {
            float up = Math.abs(y / (SKY_H - 1f) * 2f - 1f);
            c.set(SKY_HORIZON).lerp(SKY_ZENITH, (float) Math.sqrt(up));
            p.setColor(c);
            p.fillRectangle(0, y, SKY_W, 1);
        }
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

    /** Advertising boards along the wall: four abstract designs (no real brands) that repeat every 4 boards. */
    private static final int PANEL_W = 128, PANEL_H = 64, PANEL_COUNT = 4;
    private static final String[] PANEL_BG = {"C8202A", "F2F2F5", "00A3B4", "2D3A8C"};
    private static final String[] PANEL_FG = {"F2F2F5", "C8202A", "10131C", "F5B800"};

    private static Pixmap panels() {
        Pixmap p = new Pixmap(PANEL_W * PANEL_COUNT, PANEL_H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.None);
        for (int k = 0; k < PANEL_COUNT; k++) {
            int x0 = k * PANEL_W;
            p.setColor(Color.valueOf(PANEL_BG[k]));
            p.fillRectangle(x0, 0, PANEL_W, PANEL_H);
            p.setColor(Color.valueOf(PANEL_FG[k]));
            switch (k) {
                case 0 -> { // chevrons
                    for (int c = 0; c < 4; c++) for (int w = 0; w < 6; w++) {
                        int cx = x0 + 20 + c * 26 + w;
                        p.drawLine(cx, 8, cx + 14, PANEL_H / 2);
                        p.drawLine(cx + 14, PANEL_H / 2, cx, PANEL_H - 8);
                    }
                }
                case 1 -> { // diagonal stripes
                    for (int s = -PANEL_H; s < PANEL_W; s += 16) for (int w = 0; w < 7; w++) p.drawLine(x0 + s + w, PANEL_H, x0 + s + w + PANEL_H, 0);
                }
                case 2 -> { // ring and bar
                    p.fillCircle(x0 + 38, PANEL_H / 2, 22);
                    p.setColor(Color.valueOf(PANEL_BG[k]));
                    p.fillCircle(x0 + 38, PANEL_H / 2, 12);
                    p.setColor(Color.valueOf(PANEL_FG[k]));
                    p.fillRectangle(x0 + 70, 20, 46, 8);
                    p.fillRectangle(x0 + 70, 36, 30, 8);
                }
                default -> { // stacked blocks
                    for (int b = 0; b < 5; b++) p.fillRectangle(x0 + 12 + b * 21, 10 + (b % 2) * 14, 14, PANEL_H - 20 - (b % 2) * 14);
                }
            }
            p.setColor(0.04f, 0.05f, 0.08f, 1f);
            p.fillRectangle(x0, 0, PANEL_W, 4);
            p.fillRectangle(x0, PANEL_H - 4, PANEL_W, 4);
            p.fillRectangle(x0, 0, 3, PANEL_H);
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
