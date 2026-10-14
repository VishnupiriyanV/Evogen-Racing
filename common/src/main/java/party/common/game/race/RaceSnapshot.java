package party.common.game.race;

/** One decoded SNAPSHOT. remotes is indexed by player id; absent ids are not present. */
public record RaceSnapshot(int serverTick, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                           CarState own, RemoteCar[] remotes, int format, boolean drsEligible) {
    public static final int PHASE_COUNTDOWN = 0, PHASE_RUNNING = 1, PHASE_FINISHING = 2, PHASE_DONE = 3;
}
