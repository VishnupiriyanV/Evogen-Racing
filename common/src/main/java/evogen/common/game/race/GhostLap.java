package evogen.common.game.race;

/**
 * The best lap of a time trial, replayed from a ghost file: a single-car {@link ReplayFile} that runs
 * from the grid to the end of the best lap, whose only result holds the tick the lap ended
 * ({@code finishTick}) and its length ({@code bestLapTicks}). {@link #restart()} puts the ghost on the
 * line at the start of that lap; each {@link #step()} is one server tick, so it stays in step with the
 * driver's own lap timer. Integer only.
 */
public final class GhostLap {
    private final ReplaySim sim;
    private final int id, lapStart, lapEnd, bestTicks;
    private final int[] checkpointTicks;

    public GhostLap(ReplayFile file) {
        if (file.cars() != 1 || file.results.length != 1) throw new IllegalArgumentException("not a ghost file");
        ReplayFile.Result r = file.results[0];
        id = file.grid[0];
        bestTicks = r.bestLapTicks();
        lapEnd = r.finishTick();
        lapStart = lapEnd - bestTicks;
        if (bestTicks <= 0 || lapStart < file.countdownTicks || lapEnd > file.ticks) throw new IllegalArgumentException("bad ghost lap");
        sim = new ReplaySim(file);
        checkpointTicks = new int[sim.track().checkpointCount()];
        restart();
        int cp = sim.car(id).nextCp;
        while (step()) {
            if (sim.car(id).nextCp != cp) {
                checkpointTicks[cp] = lapTicks();
                cp = sim.car(id).nextCp;
            }
        }
        restart();
    }

    /** ghosts/monza.evr: one ghost per track, shared by the server and a client on the same machine. */
    public static String fileName(String trackName) {
        return trackName.toLowerCase().replace(' ', '-') + ReplayFile.EXTENSION;
    }

    /** Back to the line at the start of the best lap (re-simulates the out laps). */
    public void restart() {
        sim.seek(lapStart);
    }

    /** One tick of the lap; false once the lap is complete (the ghost then waits on the line). */
    public boolean step() {
        if (sim.tick() >= lapEnd) return false;
        return sim.step();
    }

    public CarState car() { return sim.car(id); }
    public CarState previous() { return sim.previous(id); }
    public Track track() { return sim.track(); }
    public int bestTicks() { return bestTicks; }
    /** Ticks into the ghost's lap. */
    public int lapTicks() { return sim.tick() - lapStart; }
    public boolean lapDone() { return sim.tick() >= lapEnd; }
    /** Ticks into the lap at which the ghost reached checkpoint {@code cp} (0 = the line, = bestTicks). */
    public int ticksAtCheckpoint(int cp) { return cp == 0 ? bestTicks : checkpointTicks[cp]; }
}
