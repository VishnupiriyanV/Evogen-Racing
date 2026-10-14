package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.race.RaceCodec;
import party.common.game.race.RaceSnapshot;
import party.common.game.race.RemoteCar;
import party.common.game.race.Track;
import party.common.game.race.Tracks;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.race.RacePredictor;
import party.netclient.race.SnapshotBuffer;

/**
 * Drives through the same predictor a human client uses; the driving itself is RaceDriver. Each bot
 * gets a small personality (lane, corner bravery, reaction delay) so they do not drive in one line.
 */
public final class RaceBotBrain implements BotBrain {
    private static final double MAX_LANE = 0.35, MIN_NERVE = 0.92, MAX_NERVE = 1.04;
    /** Reaction time 1-2 ticks; longer delays make bang-bang steering weave from side to side. */
    private static final int MAX_DELAY = 2;

    private Track track;
    private int seat;
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private RacePredictor predictor;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int lastTick = Integer.MIN_VALUE;
    private RaceDriver driver;
    private final double[] others = new double[6];
    private int otherCount;
    private int[] delayLine;
    private int delayPos;

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        for (int i = 0; i < seatPlayerIds.length; i++) if (seatPlayerIds[i] == myPlayerId) seat = i;
    }

    @Override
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
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) return;
        snapshots.add(s.serverTick(), s.remotes());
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

    @Override
    public void onTick(BotActions act) {
        if (predictor == null || delayLine == null) return;
        // decide on what we see now, act a few ticks later (reaction time)
        int wanted = driver.drive(predictor.predicted, others, otherCount);
        int b = delayLine[delayPos];
        delayLine[delayPos] = wanted;
        delayPos = (delayPos + 1) % delayLine.length;
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        predictor.predict(b, allowed);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) MinigameId.NEON_RACE.code);
        RaceCodec.writeInput(out, seqs, buttons, n);
        act.sendInput(out.array(), out.position());
    }
}
