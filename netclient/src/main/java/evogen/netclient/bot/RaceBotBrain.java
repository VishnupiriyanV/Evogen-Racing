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
    private final ByteBuffer out = ByteBuffer.allocate(RaceCodec.MAX_INPUT_BODY);
    private final int[] seqs = new int[RaceCodec.MAX_INPUTS], buttons = new int[RaceCodec.MAX_INPUTS];
    private int inputRedundancy = RaceCodec.DEFAULT_INPUT_REDUNDANCY;
    private RacePredictor predictor;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    /** Ticks this bot has stepped since lights out (the garage release follows it). */
    private int runningTicks;
    private int lastTick = Integer.MIN_VALUE;
    private RaceDriver driver;
    /** x, y (px), heading (rad), speed (px/tick) of each other car in the newest snapshot. */
    private final double[] others = new double[4 * (RaceCodec.MAX_PLAYERS - 1)];
    private int otherCount;
    private final int[] towX = new int[RaceCodec.MAX_PLAYERS], towY = new int[RaceCodec.MAX_PLAYERS];
    private final int[] towH = new int[RaceCodec.MAX_PLAYERS], towS = new int[RaceCodec.MAX_PLAYERS];
    private int[] delayLine;
    private int delayPos;
    private final int partCode;
    private int interpDelayTicks = DEFAULT_INTERP_DELAY_TICKS;
    /** Null = fixed delay (default, like a client after [ / ]); set = adaptive. */
    private InterpDelayController delayController;
    private int lastSnapshotBytes;
    /** Remote cars within this distance of my car count as near for the jump statistics. */
    public static final double NEAR_PX = 600;
    private final float[] beforeX = new float[RaceCodec.MAX_PLAYERS], beforeY = new float[RaceCodec.MAX_PLAYERS];
    private final boolean[] hadPose = new boolean[RaceCodec.MAX_PLAYERS];
    private double jumpNearSum, jumpFarSum;
    private int jumpNearCount, jumpFarCount;
    private int[] pendingTrack;

    public RaceBotBrain(int partCode) {
        this.partCode = partCode;
    }

    /** Adaptive interpolation delay instead of the fixed 3 ticks. */
    /** Inbound loss from the bot's connection, for the adaptive delay (gaps from skipped snapshots are not loss). */
    public void setTransportLossPct(double pct) {
        if (delayController != null) delayController.setTransportLossPct(pct);
    }

    public void setAdaptiveDelay(boolean on) {
        delayController = on ? new InterpDelayController(DEFAULT_INTERP_DELAY_TICKS) : null;
    }

    /** How many of the newest inputs each INPUT_CMD repeats, 1..RaceCodec.MAX_INPUTS. */
    public void setInputRedundancy(int n) {
        inputRedundancy = Math.max(1, Math.min(RaceCodec.MAX_INPUTS, n));
    }

    private boolean contactPrediction = true;
    private final evogen.netclient.race.TimeDilation dilation = new evogen.netclient.race.TimeDilation();

    /** Time dilation (on by default, off for the before/after experiment). */
    public void setTimeDilation(boolean on) { dilation.setEnabled(on); }

    /** Tick length multiplier for the bot's 30 Hz loop. */
    public double tickLengthFactor() { return predictor == null ? 1 : dilation.factor(); }

    /** Predict bumps with the other cars in a race; on by default, off for the before/after experiment. */
    public void setContactPrediction(boolean on) { contactPrediction = on; }

    /** grid: player ids in starting order; my index in it is my grid slot. */
    public void begin(int myPlayerId, int[] grid) {
        myId = myPlayerId;
        this.grid = grid.clone();
        for (int i = 0; i < grid.length; i++) if (grid[i] == myPlayerId) seat = i;
    }

    public void onMessage(int type, ByteBuffer body, BotActions act) {
        if (type == MsgType.EVENT) {
            int ev = body.get();
            if (ev == RaceCodec.EV_TRACK) {
                pendingTrack = RaceCodec.readTrack(body);
                tryTrack();
                return;
            }
            if (ev == RaceCodec.EV_FLAG && predictor != null) {
                int[] f = RaceCodec.readFlag(body);
                if (f[0] == RaceCodec.FLAG_VSC) predictor.setSafetyCar(f[1], f[2]);
                return;
            }
            body.position(body.position() - 1);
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
            driver.setDelay(delayLine.length);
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
            checkPresent(s.serverTick());
            otherCount = 0;
            for (RemoteCar r : s.remotes()) {
                if (r == null || !r.present || otherCount == others.length / 4) continue;
                others[4 * otherCount] = r.qx / (double) RemoteCar.POS_SCALE;
                others[4 * otherCount + 1] = r.qy / (double) RemoteCar.POS_SCALE;
                others[4 * otherCount + 2] = (r.qh << 8) * (2 * Math.PI / 65536.0);
                others[4 * otherCount + 3] = (r.qs << 8) / 65536.0;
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
    /** Snapshots whose delta baseline was missing (should stay 0; soak check). */
    public long undecodable;

    public String summary() {
        if (predictor == null) return "no track";
        return String.format("max correction %.2f px, last %.2f px, towed %d ticks%s",
                predictor.maxCorrectionPx, predictor.lastCorrectionPx, predictor.towedTicks, presentSummary());
    }

    /** A custom track's TRACK_DATA (channel 1) may arrive after the TRACK event (channel 2): wait for it. */
    private void tryTrack() {
        if (pendingTrack == null || predictor != null) return;
        Track t = RaceCodec.trackOf(pendingTrack);
        if (t == null) return;
        track = t;
        predictor = new RacePredictor(track, seat);
        // a weather change in the race (EVENT 1 TRACK's forecast): predict on the new track from that tick, as RaceView does
        if (pendingTrack.length > 4 && pendingTrack[3] >= 0) predictor.setWeatherChange(pendingTrack[3], track.withWeather(pendingTrack[4]));
        if (contactPrediction) predictor.setRemotes(this::remotesAt);   // every part has contact
        pendingTrack = null;
    }

    private int remotesAt(int serverTick, CarState[] out) {
        int n = 0;
        for (int id : grid) {
            if (id == myId || n == out.length) continue;
            if (snapshots.poseAtTick(id, serverTick, out[n])) remoteIds[n++] = id;
        }
        return n;
    }

    private final int[] remoteIds = new int[RaceCodec.MAX_PLAYERS];
    /** Predicted spots of near cars waiting for the snapshot of their tick: {tick, id, x, y} in px. */
    private final double[][] presentLog = new double[256][4];
    private int presentLogLen;
    private static final double PRESENT_NEAR_PX = 120;
    private final java.util.ArrayList<Double> presentErrors = new java.util.ArrayList<>();

    /** Where the contact prediction has each near car on the tick my newest input will meet it. */
    private void logPresent() {
        int tick = predictor.remoteTick();
        if (tick == Integer.MIN_VALUE) return;
        double mx = predictor.predicted.x / 65536.0, my = predictor.predicted.y / 65536.0;
        for (int i = 0; i < predictor.remoteCount() && presentLogLen < presentLog.length; i++) {
            CarState r = predictor.remote(i);
            double x = r.x / 65536.0, y = r.y / 65536.0;
            if (Math.hypot(x - mx, y - my) > PRESENT_NEAR_PX) continue;
            double[] e = presentLog[presentLogLen++];
            e[0] = tick; e[1] = remoteIds[i]; e[2] = x; e[3] = y;
        }
    }

    /** Compares logged spots with the snapshot that is exactly on their tick (the server's truth). */
    private void checkPresent(int newestTick) {
        int keep = 0;
        for (int k = 0; k < presentLogLen; k++) {
            double[] e = presentLog[k];
            int tick = (int) e[0], id = (int) e[1];
            RemoteCar[] row = tick <= newestTick ? snapshots.remotesAt(tick) : null;
            if (tick > newestTick) {
                double[] t = presentLog[keep++];
                if (t != e) System.arraycopy(e, 0, t, 0, 4);
            } else if (row != null && id < row.length && row[id] != null && row[id].present) {
                double x = row[id].qx / (double) RemoteCar.POS_SCALE, y = row[id].qy / (double) RemoteCar.POS_SCALE;
                presentErrors.add(Math.hypot(x - e[2], y - e[3]));
            }
        }
        presentLogLen = keep;
    }

    private String presentSummary() {
        if (presentErrors.isEmpty()) return "";
        double[] a = presentErrors.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        int over20 = 0;
        for (double v : a) if (v > 20) over20++;
        return String.format(", near-car present error p50 %.1f p95 %.1f max %.1f px (%d samples, %.1f %% over 20 px)",
                a[a.length / 2], a[(int) (a.length * 0.95)], a[a.length - 1], a.length, 100.0 * over20 / a.length);
    }

    public void onTick(BotActions act) {
        if (predictor == null) tryTrack();
        if (delayController != null) interpDelayTicks = delayController.update(System.nanoTime());
        if (predictor == null || delayLine == null) return;
        int wanted = driver.drive(predictor.predicted, others, otherCount, predictor.pendingCount());
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        if (allowed) runningTicks++;
        // qualifying from the garages: wait for this slot's release, as the server does
        if (track.hasPaddock() && runningTicks <= evogen.common.game.race.Paddock.releaseTick(seat)) allowed = false;
        predictor.predict(b, allowed);
        logPresent();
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
