package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import evogen.common.game.SessionCodec;

/**
 * How a circuit is lit: the sky, the fog (always the sky's horizon colour, or a band shows at the fog
 * distance), the ambient and sun light, and whether the floodlights are on. The time of day picks the base
 * look; rain greys and darkens it (overcast by day, a wetter night).
 */
public record Lighting(Color skyHorizon, Color skyZenith, boolean stars, Color ambient, Color sun,
                float sunX, float sunY, float sunZ, boolean floodlights, float crowdGlow) {

    public static Lighting of(int timeOfDay, boolean wet) {
        return switch (timeOfDay) {
            case SessionCodec.DAY -> wet
                    ? new Lighting(rgb("9AA3AE"), rgb("6C7682"), false, new Color(0.52f, 0.55f, 0.58f, 1f),
                            new Color(0.50f, 0.52f, 0.56f, 1f), -0.3f, -1f, -0.35f, false, 0.06f)
                    : new Lighting(rgb("BFD6EA"), rgb("3F7CC4"), false, new Color(0.58f, 0.60f, 0.66f, 1f),
                            new Color(1.0f, 0.96f, 0.88f, 1f), -0.45f, -0.85f, -0.35f, false, 0.06f);
            case SessionCodec.DUSK -> wet
                    ? new Lighting(rgb("6E6470"), rgb("232A3C"), false, new Color(0.34f, 0.32f, 0.38f, 1f),
                            new Color(0.58f, 0.48f, 0.46f, 1f), -0.7f, -0.45f, -0.25f, true, 0.2f)
                    : new Lighting(rgb("E0895A"), rgb("1B2752"), false, new Color(0.42f, 0.36f, 0.42f, 1f),
                            new Color(1.0f, 0.68f, 0.44f, 1f), -0.8f, -0.35f, -0.2f, true, 0.2f);
            default -> wet
                    ? new Lighting(rgb("0C1630"), rgb("010206"), true, new Color(0.22f, 0.24f, 0.32f, 1f),
                            new Color(0.52f, 0.56f, 0.66f, 1f), -0.25f, -1f, -0.4f, true, 0.32f)
                    : new Lighting(rgb("0C1630"), rgb("010206"), true, new Color(0.30f, 0.30f, 0.42f, 1f),
                            new Color(0.78f, 0.78f, 0.86f, 1f), -0.25f, -1f, -0.4f, true, 0.32f);
        };
    }

    private static Color rgb(String hex) {
        return Color.valueOf(hex);
    }
}
