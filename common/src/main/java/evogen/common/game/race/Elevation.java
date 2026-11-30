package evogen.common.game.race;

/**
 * Approximate height profiles of the real circuits, for the 3D view (the simulation stays flat). Each profile is
 * control points along the lap from the start line, in per-mille of the lap, with the height in decimetres above the
 * lowest point. The total range of each one is the published figure (formula1.com "Highs and lows" and circuit
 * guides): Spa 102 m (Eau Rouge to Raidillon +40 m), Red Bull Ring 65 m (highest at Turn 3), Hungaroring 35 m (start
 * on the ridge, lowest near Turn 6), COTA 31 m (Turn 1 on the crest), Monza 12.8 m, Silverstone 11.3 m, Albert Park
 * 2.6 m. Barcelona's ~30 m is unverified. The landmarks sit on the corners found in each centreline (La Source at
 * 0.060 of Spa's lap, Turn 1 at 0.124 of COTA's ...); the shape between them is an estimate, not survey data.
 * Integers only, like the rest of this module.
 */
public final class Elevation {
    private Elevation() {}

    /** A profile: the real lap length in metres, then control points (permille, decimetres); first and last match. */
    public record Profile(int lapMetres, int[] permille, int[] decimetres) {
        public int rangeDecimetres() {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (int d : decimetres) {
                lo = Math.min(lo, d);
                hi = Math.max(hi, d);
            }
            return hi - lo;
        }
    }

    private static Profile p(int lapMetres, int... pairs) {
        int[] pm = new int[pairs.length / 2], dm = new int[pairs.length / 2];
        for (int i = 0; i < pm.length; i++) {
            pm[i] = pairs[2 * i];
            dm[i] = pairs[2 * i + 1];
        }
        return new Profile(lapMetres, pm, dm);
    }

    // permille, decimetres
    static final Profile SPA = p(7004,
            0, 750, 60, 720, 95, 380, 130, 700, 300, 1000, 355, 1020, 441, 720, 500, 600, 570, 450,
            660, 200, 730, 0, 800, 120, 889, 380, 970, 700, 1000, 750);
    static final Profile SPIELBERG = p(4318,
            0, 80, 106, 300, 250, 550, 328, 650, 450, 450, 515, 350, 555, 300, 633, 220, 704, 150, 800, 60,
            878, 0, 930, 20, 1000, 80);
    static final Profile HUNGARORING = p(4381,
            0, 340, 148, 240, 266, 140, 308, 120, 418, 60, 476, 30, 548, 0, 628, 60, 718, 150, 812, 240,
            872, 300, 939, 340, 1000, 340);
    static final Profile AUSTIN = p(5513,
            0, 40, 80, 60, 124, 310, 170, 240, 250, 170, 350, 120, 400, 80, 471, 30, 580, 0, 694, 10,
            780, 40, 870, 60, 922, 50, 975, 40, 1000, 40);
    static final Profile BARCELONA = p(4657,
            0, 180, 184, 100, 259, 140, 388, 180, 463, 80, 551, 160, 630, 300, 755, 20, 812, 100, 865, 140,
            934, 180, 1000, 180);
    static final Profile MONZA = p(5793,
            0, 40, 170, 20, 270, 40, 380, 70, 450, 110, 500, 128, 600, 80, 690, 40, 800, 10, 920, 0, 1000, 40);
    static final Profile SILVERSTONE = p(5891,
            0, 60, 150, 40, 200, 30, 340, 0, 380, 10, 530, 60, 660, 113, 690, 100, 860, 60, 970, 50, 1000, 60);
    static final Profile MELBOURNE = p(5278,
            0, 10, 200, 26, 500, 5, 800, 20, 1000, 10);

    /** The profile of a built-in circuit by name; null for a flat track (Neon Loop, custom tracks). */
    public static Profile of(String trackName) {
        if (trackName == null) return null;
        return switch (trackName) {
            case "Spa" -> SPA;
            case "Spielberg" -> SPIELBERG;
            case "Hungaroring" -> HUNGARORING;
            case "Austin" -> AUSTIN;
            case "Barcelona" -> BARCELONA;
            case "Monza" -> MONZA;
            case "Silverstone" -> SILVERSTONE;
            case "Melbourne" -> MELBOURNE;
            default -> null;
        };
    }
}
