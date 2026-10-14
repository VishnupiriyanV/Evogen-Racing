package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.MathUtils;
import party.client.services.AssetPaths;
import party.client.services.Assets;
import party.client.services.Palette;

/** A fixed pool of simple particles (docs/05 §9). No allocation after construction. */
public final class Particles {
    public static final int MAX = 600;

    private static final class P {
        float x, y, vx, vy, life, maxLife, size, rotation, spin, gravity;
        final Color color = new Color();
        Texture texture;
        boolean additive, rect;
    }

    private final P[] pool = new P[MAX];
    private int count;
    private final TextureFactory tex;
    private final Assets assets;
    private final Color tmp = new Color();

    public Particles(TextureFactory tex, Assets assets) {
        this.tex = tex;
        this.assets = assets;
        for (int i = 0; i < MAX; i++) pool[i] = new P();
    }

    private P spawn() {
        if (count >= MAX) return null;
        P p = pool[count++];
        p.rotation = 0;
        p.spin = 0;
        p.rect = false;
        p.additive = false;
        p.texture = tex.circle;
        return p;
    }

    /** The particle image if it was downloaded, else the generated shape. */
    private Texture image(String path, Texture fallback) {
        return assets.has(path) ? assets.texture(path) : fallback;
    }

    public void burst(float x, float y, int n, float speedMin, float speedMax, float gravity, float life, Color... colors) {
        Texture spark = image(AssetPaths.PARTICLE_SPARK, tex.circle);
        for (int i = 0; i < n; i++) {
            P p = spawn();
            if (p == null) return;
            if (spark != tex.circle) {
                p.texture = spark;
                p.additive = true;
            }
            float a = MathUtils.random(MathUtils.PI2), s = MathUtils.random(speedMin, speedMax);
            p.x = x; p.y = y; p.vx = MathUtils.cos(a) * s; p.vy = MathUtils.sin(a) * s;
            p.life = p.maxLife = life * MathUtils.random(0.7f, 1.2f);
            p.size = spark != tex.circle ? MathUtils.random(10f, 20f) : MathUtils.random(4f, 9f);
            p.gravity = gravity;
            p.color.set(colors[i % colors.length]);
        }
    }

    public void confetti(float x, float y, int n) {
        for (int i = 0; i < n; i++) {
            P p = spawn();
            if (p == null) return;
            p.x = x + MathUtils.random(-40f, 40f); p.y = y;
            p.vx = MathUtils.random(-160f, 160f); p.vy = MathUtils.random(120f, 420f);
            p.life = p.maxLife = MathUtils.random(2f, 3.5f);
            p.size = MathUtils.random(6f, 11f);
            p.gravity = -380f;
            p.rect = true;
            p.texture = null;
            p.rotation = MathUtils.random(360f);
            p.spin = MathUtils.random(-540f, 540f);
            p.color.set(i % 5 == 4 ? Palette.GOLD : Palette.player(i % 4));
        }
    }

    public void sparkle(float x, float y, int n) {
        Texture star = image(AssetPaths.PARTICLE_STAR, tex.glow);
        for (int i = 0; i < n; i++) {
            P p = spawn();
            if (p == null) return;
            float a = MathUtils.random(MathUtils.PI2), s = MathUtils.random(20f, 120f);
            p.x = x; p.y = y; p.vx = MathUtils.cos(a) * s; p.vy = MathUtils.sin(a) * s;
            p.life = p.maxLife = MathUtils.random(0.4f, 0.9f);
            p.size = MathUtils.random(10f, 22f);
            p.gravity = 0;
            p.texture = star;
            p.additive = true;
            p.rotation = MathUtils.random(360f);
            p.spin = MathUtils.random(-180f, 180f);
            p.color.set(Palette.GOLD);
        }
    }

    public void dust(float x, float y) {
        Texture smoke = image(AssetPaths.PARTICLE_SMOKE, tex.circle);
        for (int i = 0; i < 6; i++) {
            P p = spawn();
            if (p == null) return;
            float a = MathUtils.random(MathUtils.PI2), sp = MathUtils.random(15f, 50f);
            p.x = x; p.y = y; p.vx = MathUtils.cos(a) * sp; p.vy = MathUtils.sin(a) * sp + 20;
            p.life = p.maxLife = MathUtils.random(0.5f, 0.9f);
            p.size = MathUtils.random(18f, 32f);
            p.gravity = 0;
            p.texture = smoke;
            p.rotation = MathUtils.random(360f);
            p.spin = MathUtils.random(-90f, 90f);
            p.color.set(Palette.TEXT_MUTED).a = 0.6f;
        }
    }

    public void update(float delta) {
        for (int i = 0; i < count; ) {
            P p = pool[i];
            p.life -= delta;
            if (p.life <= 0) {
                pool[i] = pool[--count];
                pool[count] = p;
                continue;
            }
            p.vy += p.gravity * delta;
            p.x += p.vx * delta;
            p.y += p.vy * delta;
            p.rotation += p.spin * delta;
            i++;
        }
    }

    public void draw(Batch batch) {
        drawPass(batch, false);
        batch.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        drawPass(batch, true);
        batch.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        batch.setColor(Color.WHITE);
    }

    private void drawPass(Batch batch, boolean additive) {
        for (int i = 0; i < count; i++) {
            P p = pool[i];
            if (p.additive != additive) continue;
            float k = p.life / p.maxLife;
            tmp.set(p.color).a = Math.min(1f, k * 2f) * p.color.a;
            batch.setColor(tmp);
            float s = p.size;
            if (p.rect) {
                TextureRegion w = tex.white;
                batch.draw(w, p.x - s / 2, p.y - s / 4, s / 2, s / 4, s, s / 2, 1, 1, p.rotation);
            } else {
                batch.draw(p.texture, p.x - s / 2, p.y - s / 2, s / 2, s / 2, s, s, 1, 1, p.rotation,
                        0, 0, p.texture.getWidth(), p.texture.getHeight(), false, false);
            }
        }
    }

    public void clear() { count = 0; }
}
