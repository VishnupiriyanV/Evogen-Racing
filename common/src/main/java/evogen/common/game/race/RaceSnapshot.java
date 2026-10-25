package evogen.common.game.race;

public record RaceSnapshot(int serverTick, int baselineTick, int phase, int ticksLeft, int lastProcessed,
                           CarState own, RemoteCar[] remotes, int format, boolean drsEligible, int inputBuffer) {
    public static final int PHASE_COUNTDOWN = 0, PHASE_RUNNING = 1, PHASE_FINISHING = 2, PHASE_DONE = 3;
}
