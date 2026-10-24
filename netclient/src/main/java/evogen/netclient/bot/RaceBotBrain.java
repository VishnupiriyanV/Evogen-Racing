package evogen.netclient.bot;

import java.nio.ByteBuffer;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.MsgType;
import evogen.netclient.race.RacePredictor;
import evogen.netclient.race.SnapshotBuffer;

public final class RaceBotBrain {
    private static final double MAX_LANE = 0.35, MIN_NERVE = 0.92, MAX_NERVE = 1.04;
    private static final int MAX_DELAY = 2;
    /** With tyres on, races this long get one stop at half distance (qualifying has 255 laps: no stop). */
    private static final int MIN_LAPS_FOR_STOP = 4, QUALI_LAPS = 255;

    private Track track;
    private int seat;
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private RacePredictor predictor;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int lastTick = Integer.MIN_VALUE;
    private RaceDriver driver;
    private final double[] others = new double[2 * (RaceCodec.MAX_PLAYERS - 1)];
    private int otherCount;
    private final int[] towX = new int[RaceCodec.MAX_PLAYERS], towY = new int[RaceCodec.MAX_PLAYERS];
    private final int[] towH = new int[RaceCodec.MAX_PLAYERS], towS = new int[RaceCodec.MAX_PLAYERS];
    private int[] delayLine;
    private int delayPos;
    private final int partCode;
    private int[] pendingTrack;

    public RaceBotBrain(int partCode) {
        this.partCode = partCode;
    }

    /** grid: player ids in starting order; my index in it is my grid slot. */
    public void begin(int myPlayerId, int[] grid) {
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
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) {
            undecodable++;
            return;
        }
        snapshots.add(s.serverTick(), s.remotes());
        if (predictor == null) return;
        if (delayLine == null) {
            driver = new RaceDriver(track, act.random().nextDouble(-MAX_LANE, MAX_LANE),
                    act.random().nextDouble(MIN_NERVE, MAX_NERVE));
            delayLine = new int[1 + act.random().nextInt(MAX_DELAY)];
            if (track.tyres && track.laps >= MIN_LAPS_FOR_STOP && track.laps < QUALI_LAPS) driver.planPitStop(track.laps / 2, seat);
        }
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
        pendingTrack = null;
    }

    public void onTick(BotActions act) {
        if (predictor == null) tryTrack();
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
}
