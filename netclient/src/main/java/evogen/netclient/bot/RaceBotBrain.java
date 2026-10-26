package evogen.netclient.bot;

import java.nio.ByteBuffer;
import evogen.common.game.GameConstants;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.netclient.ServerClock;
import evogen.netclient.race.InterpDelayController;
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
    private final ByteBuffer out = ByteBuffer.allocate(2 + 3 * RaceCodec.MAX_INPUTS);
    private final int[] seqs = new int[RaceCodec.MAX_INPUTS], buttons = new int[RaceCodec.MAX_INPUTS];
    private int inputRedundancy = RaceCodec.DEFAULT_INPUT_REDUNDANCY;
    private RacePredictor predictor;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    /** Ticks this bot has stepped since lights out (the garage release follows it). */
    private int runningTicks;
    private int lastTick = Integer.MIN_VALUE;
    private RaceDriver driver;
    private final double[] others = new double[2 * (RaceCodec.MAX_PLAYERS - 1)];
    private int otherCount;
    private final int[] towX = new int[RaceCodec.MAX_PLAYERS], towY = new int[RaceCodec.MAX_PLAYERS];
    private final int[] towH = new int[RaceCodec.MAX_PLAYERS], towS = new int[RaceCodec.MAX_PLAYERS];
    private int[] delayLine;
    private int delayPos;
    private final int partCode;
    private int interpDelayTicks = DEFAULT_INTERP_DELAY_TICKS;
    /** E-NET-4: null = fixed delay (default, like a client after [ / ]); set = adaptive. */
    private InterpDelayController delayController;
    private int lastSnapshotBytes;
    /** Remote cars within this distance of my car count as near for the jump statistics (E-NET-2). */
    public static final double NEAR_PX = 600;
    private final float[] beforeX = new float[RaceCodec.MAX_PLAYERS], beforeY = new float[RaceCodec.MAX_PLAYERS];
    private final boolean[] hadPose = new boolean[RaceCodec.MAX_PLAYERS];
    private double jumpNearSum, jumpFarSum;
    private int jumpNearCount, jumpFarCount;
    private int[] pendingTrack;

    public RaceBotBrain(int partCode) {
        this.partCode = partCode;
    }

    /** Adaptive interpolation delay (E-NET-4) instead of the fixed 3 ticks. */
    /** Inbound loss from the bot's connection, for the adaptive delay (gaps from skipped snapshots are not loss). */
    public void setTransportLossPct(double pct) {
        if (delayController != null) delayController.setTransportLossPct(pct);
    }

    public void setAdaptiveDelay(boolean on) {
        delayController = on ? new InterpDelayController(DEFAULT_INTERP_DELAY_TICKS) : null;
    }

    /** How many of the newest inputs each INPUT_CMD repeats (E-NET-3), 1..RaceCodec.MAX_INPUTS. */
    public void setInputRedundancy(int n) {
        inputRedundancy = Math.max(1, Math.min(RaceCodec.MAX_INPUTS, n));
    }

    private boolean contactPrediction = true;
    private final evogen.netclient.race.TimeDilation dilation = new evogen.netclient.race.TimeDilation();

    /** E-NET-5 time dilation (on by default, off for the before/after experiment). */
    public void setTimeDilation(boolean on) { dilation.setEnabled(on); }

    /** Tick length multiplier for the bot's 30 Hz loop. */
    public double tickLengthFactor() { return predictor == null ? 1 : dilation.factor(); }

    /** Predict bumps with the other cars in a race (E-NET-6); on by default, off for the before/after experiment. */
    public void setContactPrediction(boolean on) { contactPrediction = on; }

    /** grid: player ids in starting order; my index in it is my grid slot. */
    public void begin(int myPlayerId, int[] grid) {
        myId = myPlayerId;
        this.grid = grid.clone();
        for (int i = 0; i < grid.length; i++) if (grid[i] == myPlayerId) seat = i;
    }

    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type == MsgType.EVENT && body.get() == RaceCodec.EV_TRACK) {
            pendingTrack = RaceCodec.readTrack(body);
            tryTrack();
            return;
        }
        if (predictor == null) tryTrack();
        if (type != MsgType.SNAPSHOT) return;
        // store every snapshot, even before the TRACK event: the server may use any acked tick as a baseline
        lastSnapshotBytes = body.limit() + Header.SIZE;
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) {
            undecodable++;
            return;
        }
        if (predictor == null) {
            snapshots.add(s.serverTick(), s.remotes());
            return;
        }
        if (delayLine == null) {
            driver = new RaceDriver(track, act.random().nextDouble(-MAX_LANE, MAX_LANE),
                    act.random().nextDouble(MIN_NERVE, MAX_NERVE));
            delayLine = new int[1 + act.random().nextInt(MAX_DELAY)];
        }
        long now = System.nanoTime();
        double renderTick = clock.isSynced() ? clock.estimateTick(now) - interpDelayTicks : Double.NaN;
        if (!Double.isNaN(renderTick)) poseBefore(s, renderTick);
        snapshots.add(s.serverTick(), s.remotes());
        if (!Double.isNaN(renderTick)) jumpsAfter(s, renderTick);
        clock.onSnapshot(s.serverTick(), now);
        if (delayController != null) delayController.onSnapshot(s.serverTick(), now);
        dilation.onReport(s.inputBuffer());
        if (s.serverTick() > lastTick) {
            lastTick = s.serverTick();
            phase = s.phase();
            predictor.drsEligible = s.drsEligible();
            predictor.reconcile(s.own(), s.lastProcessed(), s.serverTick());
            otherCount = 0;
            for (RemoteCar r : s.remotes()) {
                if (r == null || !r.present || otherCount == others.length / 2) continue;
                others[2 * otherCount] = r.qx / (double) RemoteCar.POS_SCALE;
                others[2 * otherCount + 1] = r.qy / (double) RemoteCar.POS_SCALE;
                towX[otherCount] = r.qx << RemoteCar.POS_SHIFT;
                towY[otherCount] = r.qy << RemoteCar.POS_SHIFT;
                towH[otherCount] = r.finished() ? -1 : r.qh << 8;
                towS[otherCount] = r.qs << 8;
                otherCount++;
            }
            // bots have no interpolation: they predict the tow from the newest snapshot's remotes,
            // dead-reckoned one round trip (the pending inputs) ahead
            int n = 0;
            for (int i = 0; i < otherCount; i++) {
                if (towH[i] < 0) continue;
                towX[n] = towX[i];
                towY[n] = towY[i];
                towS[n] = towS[i];
                towH[n++] = towH[i];
            }
            predictor.setTowCars(towX, towY, towH, towS, n, predictor.pendingCount());
        }
    }

    /**
     * Visible jump of a remote car when a new sample for it arrives: where the car was drawn at the current
     * render time just before and just after adding the sample. 0 while interpolating with enough buffer;
     * large when a rarely-sent car had to dead-reckon and gets pulled back.
     */
    private void poseBefore(RaceSnapshot s, double renderTick) {
        RemoteCar[] rs = s.remotes();
        for (int id = 0; id < rs.length; id++) {
            hadPose[id] = id != myId && rs[id] != null && snapshots.sample(id, renderTick, pose);
            if (hadPose[id]) {
                beforeX[id] = pose.x;
                beforeY[id] = pose.y;
            }
        }
    }

    private void jumpsAfter(RaceSnapshot s, double renderTick) {
        double mx = predictor.predicted.x / 65536.0, my = predictor.predicted.y / 65536.0;
        for (int id = 0; id < hadPose.length; id++) {
            if (!hadPose[id] || !snapshots.sample(id, renderTick, pose)) continue;
            double jump = Math.hypot(pose.x - beforeX[id], pose.y - beforeY[id]);
            if (Math.hypot(pose.x - mx, pose.y - my) <= NEAR_PX) {
                jumpNearSum += jump;
                jumpNearCount++;
            } else {
                jumpFarSum += jump;
                jumpFarCount++;
            }
        }
    }

    /** One line for the bot log when the part ends: prediction corrections and slipstream use. */
    /** Snapshots whose delta baseline was missing (should stay 0; E-TOOL-3 soak check). */
    public long undecodable;

    public String summary() {
        if (predictor == null) return "no track";
        return String.format("max correction %.2f px, last %.2f px, towed %d ticks",
                predictor.maxCorrectionPx, predictor.lastCorrectionPx, predictor.towedTicks);
    }

    /** A custom track's TRACK_DATA (channel 1) may arrive after the TRACK event (channel 2): wait for it. */
    private void tryTrack() {
        if (pendingTrack == null || predictor != null) return;
        Track t = RaceCodec.trackOf(pendingTrack);
        if (t == null) return;
        track = t;
        predictor = new RacePredictor(track, seat);
        if (contactPrediction) predictor.setRemotes(this::remotesAt);   // every part has contact
        pendingTrack = null;
    }

    private int remotesAt(int serverTick, CarState[] out) {
        int n = 0;
        for (int id : grid) {
            if (id == myId || n == out.length) continue;
            if (snapshots.poseAtTick(id, serverTick, out[n])) n++;
        }
        return n;
    }

    public void onTick(BotActions act) {
        if (predictor == null) tryTrack();
        if (delayController != null) interpDelayTicks = delayController.update(System.nanoTime());
        if (predictor == null || delayLine == null) return;
        int wanted = driver.drive(predictor.predicted, others, otherCount);
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        if (allowed) runningTicks++;
        // qualifying from the garages: wait for this slot's release, as the server does
        if (track.hasPaddock() && runningTicks <= evogen.common.game.race.Paddock.releaseTick(seat)) allowed = false;
        predictor.predict(b, allowed);
        int n = predictor.recentInputs(seqs, buttons, inputRedundancy);
        out.clear();
        out.put((byte) partCode);
        RaceCodec.writeInput(out, seqs, buttons, n);
        act.sendInput(out.array(), out.position());
    }

    /**
     * The same numbers, in the same order, as the client's RaceView.csvExtras():
     * pred_err_px, max_corr_px, pending_inputs, snap_buffer, extrapolating, snapshot_bytes, undecodable,
     * interp_delay_ms. The bot does not draw, so remote cars are sampled here the way the view samples them.
     * Two bot-only cells follow: mean jump_near_px and jump_far_px since the previous call (null if none).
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
                Math.round(interpDelayTicks * MS_PER_TICK),
                takeMean(true), takeMean(false)};
    }

    private Object takeMean(boolean near) {
        int n = near ? jumpNearCount : jumpFarCount;
        if (n == 0) return null;
        float mean = (float) ((near ? jumpNearSum : jumpFarSum) / n);
        if (near) {
            jumpNearSum = 0;
            jumpNearCount = 0;
        } else {
            jumpFarSum = 0;
            jumpFarCount = 0;
        }
        return mean;
    }
}
