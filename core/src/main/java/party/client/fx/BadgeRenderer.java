package party.client.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;

/** Seat badges (triangle, square, circle, diamond) so identity never depends on colour alone. */
public final class BadgeRenderer {
    private BadgeRenderer() {}

    /** Draws the badge for colorIdx centred on (x, y). */
    public static void draw(Batch batch, TextureFactory tex, int colorIdx, float x, float y, float size, Color color) {
        batch.setColor(color);
        batch.draw(tex.badges[Math.floorMod(colorIdx, 4)], x - size / 2, y - size / 2, size, size);
        batch.setColor(Color.WHITE);
    }
}
