package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import party.client.services.AssetPaths;
import party.client.services.Assets;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;

/**
 * An animal inside a ring of the seat colour (docs/05 §12). Without the image, a filled circle in
 * the seat colour with the animal's initial.
 */
public final class AvatarRenderer {
    private static final String INITIALS = "DPFPPRMB";

    private final TextureFactory tex;
    private final Assets assets;
    private final Fonts fonts;
    private final Color tmp = new Color();

    public AvatarRenderer(TextureFactory tex, Assets assets, Fonts fonts) {
        this.tex = tex;
        this.assets = assets;
        this.fonts = fonts;
    }

    public void draw(Batch batch, int avatarIdx, int colorIdx, float cx, float cy, float size, float alpha) {
        Color seat = Palette.player(colorIdx);
        float r = size / 2;
        batch.setColor(tmp.set(seat).mul(1, 1, 1, alpha));
        batch.draw(tex.circle, cx - r, cy - r, size, size);
        float inner = size - Math.max(6f, size * 0.1f) * 2;
        String path = AssetPaths.avatar(Math.floorMod(avatarIdx, 8));
        if (assets.has(path)) {
            batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, alpha));
            batch.draw(tex.circle, cx - inner / 2, cy - inner / 2, inner, inner);
            batch.setColor(tmp.set(1, 1, 1, alpha));
            batch.draw(assets.texture(path), cx - inner / 2, cy - inner / 2, inner, inner);
        } else {
            batch.setColor(tmp.set(seat).lerp(Palette.BG_DEEP, 0.25f).mul(1, 1, 1, alpha));
            batch.draw(tex.circle, cx - inner / 2, cy - inner / 2, inner, inner);
            FontStyle style = size >= 90 ? FontStyle.TITLE_48 : size >= 50 ? FontStyle.TITLE_32 : FontStyle.BODY_16;
            fonts.drawCentered(batch, style, String.valueOf(INITIALS.charAt(Math.floorMod(avatarIdx, 8))),
                    cx, cy, tmp.set(Palette.TEXT).mul(1, 1, 1, alpha));
        }
        batch.setColor(Color.WHITE);
    }
}
