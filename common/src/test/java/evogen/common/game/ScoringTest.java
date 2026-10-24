package evogen.common.game;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScoringTest {
    @Test void pointsPerPlacement() {
        assertEquals(25, Scoring.pointsFor(1));
        assertEquals(18, Scoring.pointsFor(2));
        assertEquals(15, Scoring.pointsFor(3));
        assertEquals(12, Scoring.pointsFor(4));
        assertEquals(1, Scoring.pointsFor(10));
        assertEquals(0, Scoring.pointsFor(11));
        assertEquals(0, Scoring.pointsFor(0));
    }

    @Test void twoPlayers() {
        assertEquals(Map.of(0, 1, 1, 2), Scoring.placementsFromScores(Map.of(0, 10, 1, 3)));
        assertEquals(Map.of(0, 1, 1, 1), Scoring.placementsFromScores(Map.of(0, 7, 1, 7)));
    }

    @Test void threePlayersWithTieForSecond() {
        assertEquals(Map.of(0, 2, 1, 1, 2, 2), Scoring.placementsFromScores(Map.of(0, 4, 1, 9, 2, 4)));
    }

    @Test void fourPlayersCompetitionRanking() {
        // 9, 9, 4, 1 -> 1, 1, 3, 4
        assertEquals(Map.of(0, 1, 1, 1, 2, 3, 3, 4),
                Scoring.placementsFromScores(Map.of(0, 9, 1, 9, 2, 4, 3, 1)));
        assertEquals(Map.of(0, 4, 1, 3, 2, 2, 3, 1),
                Scoring.placementsFromScores(Map.of(0, -5, 1, 0, 2, 2, 3, 8)));
        assertEquals(Map.of(0, 1, 1, 1, 2, 1, 3, 1),
                Scoring.placementsFromScores(Map.of(0, 0, 1, 0, 2, 0, 3, 0)));
    }

    @Test void fastestLapBonusGoesToTheQuickestLapInsideTheTopTen() {
        assertEquals(1, Scoring.fastestLapBonusHolder(Map.of(0, 1, 1, 2), Map.of(0, 300, 1, 290)));
        assertEquals(0, Scoring.fastestLapBonusHolder(Map.of(0, 1, 1, 2), Map.of(0, 290, 1, 290)), "tie: better placed");
        assertEquals(-1, Scoring.fastestLapBonusHolder(Map.of(0, 1, 1, 2), Map.of(0, 0xFFFF, 1, 0xFFFF)), "no laps");
        java.util.Map<Integer, Integer> places = new java.util.HashMap<>(), laps = new java.util.HashMap<>();
        for (int id = 0; id < 11; id++) {
            places.put(id, id + 1);
            laps.put(id, 400 - id);
        }
        assertEquals(-1, Scoring.fastestLapBonusHolder(places, laps), "11th place sets the fastest lap: no bonus for anyone");
        laps.put(9, 100);
        assertEquals(9, Scoring.fastestLapBonusHolder(places, laps), "10th place still scores it");
    }
}
