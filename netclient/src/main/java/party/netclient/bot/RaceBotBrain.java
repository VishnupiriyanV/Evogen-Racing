package party.netclient.bot;

import java.nio.ByteBuffer;
import party.common.game.MinigameId;
import party.common.game.race.Buttons;
import party.common.game.race.CarState;
import party.common.game.race.RaceCodec;
import party.common.game.race.RaceSnapshot;
import party.common.game.race.Track;
import party.common.game.race.Tracks;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.race.RacePredictor;
import party.netclient.race.SnapshotBuffer;

/**
 * Drives like the autopilot in CarSimTest, through the same predictor a human client uses. Each bot
 * gets a small personality (target offset, reaction delay) so they do not drive in a perfect line.
 */
public final class RaceBotBrain implements BotBrain {
    private static final int SWITCH_DISTANCE = 45;
    private static final double STEER_DEADZONE = 0.06, BRAKE_ERROR = 0.9;
    private static final int SLOW_SPEED = 3 << 16;
    private static final int MAX_DELAY = 7;

    private Track track;
    private int seat;
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private RacePredictor predictor;
    private int target = 1;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int lastTick = Integer.MIN_VALUE;
    private double offsetX, offsetY;
    private double cornerNerve = 1.0; // how late this bot brakes: 0.9 careful .. 1.1 brave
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
            offsetX = act.random().nextDouble(-10, 10);
            offsetY = act.random().nextDouble(-10, 10);
            cornerNerve = act.random().nextDouble(0.9, 1.1);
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
        }
    }

    @Override
    public void onTick(BotActions act) {
        if (predictor == null || delayLine == null) return;
        // decide on what we see now, act a few ticks later (reaction time)
        int wanted = steer(predictor.predicted);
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

    private int steer(CarState s) {
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double tx = track.xs[target] + offsetX, ty = track.ys[target] + offsetY;
        if (Math.hypot(tx - px, ty - py) < SWITCH_DISTANCE) {
            target = (target + 1) % track.xs.length;
            tx = track.xs[target] + offsetX;
            ty = track.ys[target] + offsetY;
        }
        double want = Math.atan2(ty - py, tx - px);
        double have = s.heading / 65536.0 * 2 * Math.PI;
        double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
        int b = 0;
        if (err > STEER_DEADZONE) b |= Buttons.LEFT;
        else if (err < -STEER_DEADZONE) b |= Buttons.RIGHT;
        // look ahead: the sharper the coming bend, the lower the speed to brake down to (grip limit)
        int far = (target + Math.max(3, 120 * track.xs.length / 2400)) % track.xs.length;
        double bendWant = Math.atan2(track.ys[far] - py, track.xs[far] - px);
        double bend = Math.abs(Math.atan2(Math.sin(bendWant - have), Math.cos(bendWant - have)));
        double speed = s.speed / 65536.0;
        double limit = (bend > 0.8 ? 2.6 : bend > 0.5 ? 3.4 : bend > 0.3 ? 4.6 : 9) * cornerNerve;
        if (speed > limit + 0.2) b |= Buttons.BRAKE;
        else if (Math.abs(err) < BRAKE_ERROR || s.speed < SLOW_SPEED) b |= Buttons.THROTTLE | Buttons.ACTION;
        else b |= Buttons.BRAKE;
        return b;
    }
}
