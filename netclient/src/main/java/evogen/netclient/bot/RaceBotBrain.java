package evogen.netclient.bot;

import java.nio.ByteBuffer;
import evogen.common.game.GameConstants;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.netclient.ServerClock;
import evogen.netclient.race.RacePredictor;
import evogen.netclient.race.SnapshotBuffer;

public final class RaceBotBrain {
    private static final double MAX_LANE = 0.35, MIN_NERVE = 0.92, MAX_NERVE = 1.04;
    private static final int MAX_DELAY = 2;
    /** Same default as the client's RaceView, so bot CSVs are comparable with a human client's. */
    public static final int DEFAULT_INTERP_DELAY_TICKS = 3;
    private static final double MS_PER_TICK = 1000.0 / GameConstants.TICK_HZ;

    private Track track;
    private int seat;
    private int myId = -1;
    private int[] grid = new int[0];
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final SnapshotBuffer.Pose pose = new SnapshotBuffer.Pose();
    private final ServerClock clock = new ServerClock();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private RacePredictor predictor;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int lastTick = Integer.MIN_VALUE;
    private RaceDriver driver;
    private final double[] others = new double[2 * (RaceCodec.MAX_PLAYERS - 1)];
    private int otherCount;
    private int[] delayLine;
    private int delayPos;
    private final int partCode;
    private int interpDelayTicks = DEFAULT_INTERP_DELAY_TICKS;
    private int lastSnapshotBytes;
    private int undecodable;

    public RaceBotBrain(int partCode) {
        this.partCode = partCode;
    }

    /** grid: player ids in starting order; my index in it is my grid slot. */
    public void begin(int myPlayerId, int[] grid) {
        myId = myPlayerId;
        this.grid = grid.clone();
        for (int i = 0; i < grid.length; i++) if (grid[i] == myPlayerId) seat = i;
    }

    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type == MsgType.EVENT && body.get() == RaceCodec.EV_TRACK) {
            int[] info = RaceCodec.readTrack(body);
            Track t = Tracks.byId(info[0]);
            track = t.laps == info[1] ? t : t.withLaps(info[1]);
            predictor = new RacePredictor(track, seat);
            return;
        }
        if (type != MsgType.SNAPSHOT || predictor == null) return;
        if (delayLine == null) {
            driver = new RaceDriver(track, act.random().nextDouble(-MAX_LANE, MAX_LANE),
                    act.random().nextDouble(MIN_NERVE, MAX_NERVE));
            delayLine = new int[1 + act.random().nextInt(MAX_DELAY)];
        }
        lastSnapshotBytes = body.limit() + Header.SIZE;
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) {
            undecodable++;
            return;
        }
        snapshots.add(s.serverTick(), s.remotes());
        clock.onSnapshot(s.serverTick(), System.nanoTime());
        if (s.serverTick() > lastTick) {
            lastTick = s.serverTick();
            phase = s.phase();
            predictor.drsEligible = s.drsEligible();
            predictor.reconcile(s.own(), s.lastProcessed());
            otherCount = 0;
            for (RemoteCar r : s.remotes()) {
                if (r == null || !r.present || otherCount == others.length / 2) continue;
                others[2 * otherCount] = r.qx / (double) RemoteCar.POS_SCALE;
                others[2 * otherCount + 1] = r.qy / (double) RemoteCar.POS_SCALE;
                otherCount++;
            }
        }
    }

    public void onTick(BotActions act) {
        if (predictor == null || delayLine == null) return;
        int wanted = driver.drive(predictor.predicted, others, otherCount);
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        predictor.predict(b, allowed);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) partCode);
        RaceCodec.writeInput(out, seqs, buttons, n);
        act.sendInput(out.array(), out.position());
    }

    /**
     * The same numbers, in the same order, as the client's RaceView.csvExtras():
     * pred_err_px, max_corr_px, pending_inputs, snap_buffer, extrapolating, snapshot_bytes, undecodable,
     * interp_delay_ms. The bot does not draw, so remote cars are sampled here the way the view samples them.
     */
    public Object[] csvExtras() {
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelayTicks : 0;
        int extrapolating = 0, minDepth = Integer.MAX_VALUE;
        for (int id : grid) {
            if (id == myId) continue;
            minDepth = Math.min(minDepth, snapshots.bufferDepth(id, renderTick));
            if (snapshots.sample(id, renderTick, pose) && pose.mode != SnapshotBuffer.Mode.INTERPOLATING) extrapolating++;
        }
        return new Object[] {
                predictor != null ? predictor.lastCorrectionPx : null,
                predictor != null ? predictor.maxCorrectionPx : null,
                predictor != null ? predictor.pendingCount() : null,
                minDepth == Integer.MAX_VALUE ? 0 : minDepth, extrapolating, lastSnapshotBytes, undecodable,
                Math.round(interpDelayTicks * MS_PER_TICK)};
    }
}
