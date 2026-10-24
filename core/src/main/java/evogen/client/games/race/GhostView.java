package evogen.client.games.race;

import com.badlogic.gdx.math.MathUtils;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import evogen.client.EvogenGame;
import evogen.common.game.race.CarState;
import evogen.common.game.race.GhostLap;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.Track;
import evogen.common.util.Log;

/**
 * Time trial (E-TOOL-6): the best lap saved by the server in ghosts/&lt;track&gt;.evr, re-simulated
 * locally one tick per prediction tick and restarted every time the driver starts a lap, plus the
 * gap to it at each checkpoint. Shown in a qualifying with a single driver when the file exists
 * on this machine (a hosted server or a server started from the same folder).
 */
final class GhostView {
    static final String DIR = "ghosts";

    private final GhostLap ghost;
    private boolean started;
    private int ownLap = -1, ownCp = -1, ownLapTicks;
    private int deltaTicks;
    private boolean hasDelta;
    private final float[] pose = new float[3];

    private GhostView(GhostLap ghost) {
        this.ghost = ghost;
    }

    /** The saved ghost for this track, or null (no file, unreadable, or another track). */
    static GhostView load(Track track) {
        String name = GhostLap.fileName(track.name);
        for (Path p : new Path[] {EvogenGame.outputPath(DIR).resolve(name), Path.of(DIR, name).toAbsolutePath()}) {
            if (!Files.isRegularFile(p)) continue;
            try {
                GhostLap g = new GhostLap(ReplayFile.read(ByteBuffer.wrap(Files.readAllBytes(p))));
                if (!g.track().name.equals(track.name)) continue;
                Log.info("ghost %s: best lap %d ticks", p, g.bestTicks());
                return new GhostView(g);
            } catch (Exception e) {
                Log.warn("ghost %s unreadable: %s", p, e);
            }
        }
        return null;
    }

    /** One prediction tick; {@code running} is true once the lights are out. */
    void tick(CarState own, boolean running) {
        if (!running) return;
        if (!started) {
            started = true;
            startLap(own);
        } else if (own.lap != ownLap) {
            // the crossing tick ends the old lap; the new one counts from the next tick, as on the server
            if (own.lap > ownLap) delta(0, ownLapTicks + 1);
            startLap(own);
            return;
        }
        ghost.step();
        ownLapTicks++;
        if (own.nextCp != ownCp) {
            if (ownCp != 0) delta(ownCp, ownLapTicks);
            ownCp = own.nextCp;
        }
    }

    private void startLap(CarState own) {
        ownLap = own.lap;
        ownCp = own.nextCp;
        ownLapTicks = 0;
        ghost.restart();
    }

    private void delta(int cp, int ticks) {
        deltaTicks = ticks - ghost.ticksAtCheckpoint(cp);
        hasDelta = true;
    }

    boolean hasDelta() { return hasDelta; }
    int deltaTicks() { return deltaTicks; }
    boolean visible() { return started; }

    /** Interpolated x, y (sim px) and heading (rad). */
    float[] pose(float alpha) {
        CarState a = ghost.previous(), c = ghost.car();
        if (ghost.lapDone()) alpha = 1f;
        pose[0] = MathUtils.lerp(a.x, c.x, alpha) / 65536f;
        pose[1] = MathUtils.lerp(a.y, c.y, alpha) / 65536f;
        int dh = (short) (c.heading - a.heading);
        pose[2] = (a.heading + dh * alpha) / 65536f * MathUtils.PI2;
        return pose;
    }
}
