package evogen.common.game.race;

/** The one shipped track. Verified offline: no overlapping segments, fits 960x540 with a 40 px HUD band on top. */
public final class Tracks {
    private Tracks() {}

    public static final Track NEON_LOOP = new Track(
        // centerline (y-up). Driving direction: index 0 -> 1 -> 2 ... (clockwise on screen)
        new int[]{160, 480, 800, 880, 860, 700, 560, 430, 420, 300, 150,  90, 100},
        new int[]{430, 440, 430, 350, 240, 210, 280, 240, 120,  70, 100, 240, 370},
        34,                                   // half width px (track is 68 px wide)
        new int[]{320, 860, 420,  90},        // checkpoints: 0 = finish, then 1, 2, 3 in order
        new int[]{435, 240, 120, 240},
        44,                                   // checkpoint radius px (covers full track width)
        new int[]{250, 250, 205, 205},        // start grid: P0 front-top, P1 front-bottom, P2/P3 second row
        new int[]{450, 420, 450, 420},
        0,                                    // heading east
        3                                     // laps
    );
}
