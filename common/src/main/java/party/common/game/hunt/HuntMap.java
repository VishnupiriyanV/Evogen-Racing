package party.common.game.hunt;

/** The Shadow Hunt map (docs/games/40 §2): 960 x 500, walls as integer AABBs {x, y, w, h}, y-up. */
public final class HuntMap {
    public static final int WIDTH = 960, HEIGHT = 500;

    public static final int[][] WALLS = {
            {120, 380, 200, 24}, {120, 120, 24, 200}, {640, 380, 200, 24}, {816, 120, 24, 200},
            {360, 250, 240, 24}, {460, 120, 24, 110}, {460, 300, 24, 110}, {240, 60, 160, 24},
            {560, 60, 160, 24}, {240, 440, 160, 24}, {560, 440, 160, 24}, {60, 250, 90, 24}};

    public static final int[] HUNTER_SPAWN = {480, 40};
    public static final int[][] HIDER_SPAWNS = {{80, 460}, {880, 460}, {880, 40}};

    private HuntMap() {}
}
