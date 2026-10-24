package evogen.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import evogen.client.services.AssetPaths;
import evogen.client.services.Assets;
import evogen.client.services.Fonts;
import evogen.client.services.Palette;

/**
 * Driver portrait: a racing helmet in the team colour inside a seat-colour ring, with the seat's shape
 * badge on the side so identity is colour + shape (colour-blind rule). The avatar index only picks the
 * livery pattern. An {@code avatars/helmet_<i>.png} (white art) replaces the procedural helmet, tinted.
 */
public final class AvatarRenderer {
    private static final float HELMET_OF_INNER = 0.88f;
    /** Badge sits on the rear of the shell, in helmet-local -1..1 coordinates. */
    private static final float BADGE_X = -0.36f, BADGE_Y = -0.02f, BADGE_OF_HELMET = 0.24f, BADGE_OUTLINE = 1.35f;
    private static final float SHINE_ALPHA = 0.30f, VISOR_TINT = 0.18f, LIGHT_SHELL = 0.62f;

    private final TextureFactory tex;
    private final Assets assets;
    private final Color tmp = new Color();
    private final Color stripe = new Color();
    private final Boolean[] helmetFile = new Boolean[TextureFactory.HELMET_PATTERNS];

    public AvatarRenderer(TextureFactory tex, Assets assets, Fonts fonts) {
        this.tex = tex;
        this.assets = assets;
    }

    public void draw(Batch batch, int avatarIdx, int colorIdx, float cx, float cy, float size, float alpha) {
        Color seat = Palette.player(colorIdx);
        float r = size / 2;
        batch.setColor(tmp.set(seat).mul(1, 1, 1, alpha));
        batch.draw(tex.circle, cx - r, cy - r, size, size);
        float inner = size - Math.max(6f, size * 0.1f) * 2;
        batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, alpha));
        batch.draw(tex.circle, cx - inner / 2, cy - inner / 2, inner, inner);

        int pattern = Math.floorMod(avatarIdx, TextureFactory.HELMET_PATTERNS);
        float h = inner * HELMET_OF_INNER, x = cx - h / 2, y = cy - h / 2;
        if (hasHelmetFile(pattern)) {
            batch.setColor(tmp.set(seat).mul(1, 1, 1, alpha));
            batch.draw(assets.texture(AssetPaths.helmet(pattern)), x, y, h, h);
        } else {
            drawHelmet(batch, pattern, seat, x, y, h, alpha);
        }
        drawBadge(batch, colorIdx, cx + BADGE_X * h / 2, cy + BADGE_Y * h / 2, h * BADGE_OF_HELMET, alpha);
        batch.setColor(Color.WHITE);
    }

    private void drawHelmet(Batch batch, int pattern, Color seat, float x, float y, float h, float alpha) {
        boolean lightShell = 0.299f * seat.r + 0.587f * seat.g + 0.114f * seat.b > LIGHT_SHELL;
        stripe.set(lightShell ? Palette.BG_DEEP : Palette.TEXT);
        batch.setColor(tmp.set(seat).mul(1, 1, 1, alpha));
        batch.draw(tex.helmetShell, x, y, h, h);
        batch.setColor(tmp.set(stripe).mul(1, 1, 1, alpha));
        batch.draw(tex.helmetStripes[pattern], x, y, h, h);
        batch.setColor(tmp.set(1, 1, 1, SHINE_ALPHA * alpha));
        batch.draw(tex.helmetShine, x, y, h, h);
        batch.setColor(tmp.set(Palette.BG_DEEP).lerp(Palette.NEON_CYAN, VISOR_TINT).mul(1, 1, 1, alpha));
        batch.draw(tex.helmetVisor, x, y, h, h);
    }

    /** Dark outline then a light badge, so the shape reads on any shell colour or stripe. */
    private void drawBadge(Batch batch, int colorIdx, float bx, float by, float size, float alpha) {
        BadgeRenderer.draw(batch, tex, colorIdx, bx, by, size * BADGE_OUTLINE, tmp.set(Palette.BG_DEEP).mul(1, 1, 1, alpha));
        BadgeRenderer.draw(batch, tex, colorIdx, bx, by, size, tmp.set(Palette.TEXT).mul(1, 1, 1, alpha));
    }

    private boolean hasHelmetFile(int pattern) {
        if (helmetFile[pattern] == null) helmetFile[pattern] = assets.has(AssetPaths.helmet(pattern));
        return helmetFile[pattern];
    }
}
