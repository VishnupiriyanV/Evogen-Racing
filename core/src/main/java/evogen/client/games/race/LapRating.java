package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import evogen.client.services.Palette;

/** How a freshly completed lap compares: the session's best (purple), my own best (green) or neither. */
enum LapRating {
    SESSION_BEST, PERSONAL_BEST, PLAIN;

    /**
     * @param lapTicks          the lap just completed
     * @param personalBest      my best lap including this one (the server's figure)
     * @param sessionBestBefore fastest lap anyone had set before this one
     */
    static LapRating of(int lapTicks, int personalBest, int sessionBestBefore) {
        if (lapTicks < sessionBestBefore) return SESSION_BEST;
        return lapTicks <= personalBest ? PERSONAL_BEST : PLAIN;
    }

    Color color() {
        return switch (this) {
            case SESSION_BEST -> Palette.LAP_PURPLE;
            case PERSONAL_BEST -> Palette.SUCCESS;
            case PLAIN -> Palette.TEXT;
        };
    }
}
