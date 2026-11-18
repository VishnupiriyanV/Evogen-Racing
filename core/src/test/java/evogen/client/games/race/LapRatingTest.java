package evogen.client.games.race;

import static org.junit.jupiter.api.Assertions.assertEquals;

import evogen.client.services.Palette;
import evogen.common.game.SessionCodec;
import org.junit.jupiter.api.Test;

class LapRatingTest {
    @Test
    void firstLapOfTheSessionIsTheSessionBest() {
        assertEquals(LapRating.SESSION_BEST, LapRating.of(900, 900, SessionCodec.NO_LAP));
    }

    @Test
    void fasterThanEveryoneIsPurpleEvenWhenAlsoMyBest() {
        assertEquals(LapRating.SESSION_BEST, LapRating.of(850, 850, 900));
        assertEquals(Palette.LAP_PURPLE, LapRating.SESSION_BEST.color());
    }

    @Test
    void myBestButNotTheSessionsIsGreen() {
        assertEquals(LapRating.PERSONAL_BEST, LapRating.of(950, 950, 900));
        assertEquals(Palette.SUCCESS, LapRating.PERSONAL_BEST.color());
    }

    @Test
    void tyingTheSessionBestIsNotANewOne() {
        assertEquals(LapRating.PERSONAL_BEST, LapRating.of(900, 900, 900));
    }

    @Test
    void slowerThanMyBestIsPlain() {
        assertEquals(LapRating.PLAIN, LapRating.of(1000, 950, 900));
        assertEquals(Palette.TEXT, LapRating.PLAIN.color());
    }
}
