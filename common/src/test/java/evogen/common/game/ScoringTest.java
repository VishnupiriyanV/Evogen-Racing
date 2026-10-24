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

    @Test void sprintPointsEightDownToOne() {
        for (int place = 1; place <= 8; place++) assertEquals(9 - place, Scoring.sprintPointsFor(place));
        assertEquals(0, Scoring.sprintPointsFor(9));
        assertEquals(0, Scoring.sprintPointsFor(0));
    }

    @Test void sprintGridReversesTheTopHalf() {
        assertEquals(java.util.List.of(1, 0), Scoring.reverseTopHalf(java.util.List.of(0, 1)), "2: both swap");
        assertEquals(java.util.List.of(5, 7, 9), Scoring.reverseTopHalf(java.util.List.of(7, 5, 9)), "3: top two");
        assertEquals(java.util.List.of(2, 3, 1, 0), Scoring.reverseTopHalf(java.util.List.of(3, 2, 1, 0)), "4: top two");
        java.util.List<Integer> sixteen = new java.util.ArrayList<>();
        for (int i = 0; i < 16; i++) sixteen.add(i);
        assertEquals(java.util.List.of(7, 6, 5, 4, 3, 2, 1, 0, 8, 9, 10, 11, 12, 13, 14, 15), Scoring.reverseTopHalf(sixteen), "16: top eight");
        assertEquals(java.util.List.of(4), Scoring.reverseTopHalf(java.util.List.of(4)));
    }

    @Test void teamTotalsSumTheDriversOfEachTeam() {
        assertEquals(Map.of(0, 30, 1, 18), Scoring.teamTotals(Map.of(0, 25, 1, 18, 2, 5), Map.of(0, 0, 1, 1, 2, 0)));
        assertEquals(Map.of(2, 0), Scoring.teamTotals(Map.of(), Map.of(7, 2)), "a driver without points still counts the team");
    }
}
