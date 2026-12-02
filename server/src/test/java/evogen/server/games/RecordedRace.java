package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.MsgType;

/** Test driver: a RaceGame on a FakeContext with autopilot cars, lost inputs and one late disconnect. */
final class RecordedRace {
    static final int COUNTDOWN = 90;
    static final int START_TICK = 5000;
    static final int DROP_AT = 1500;

    final FakeContext ctx;
    final RaceGame game;
    final Track track;
    final int players;
    private final int[] seq = new int[GameConstants.MAX_PLAYERS];
    private final int[] target = new int[GameConstants.MAX_PLAYERS];

    RecordedRace(WeekendPart part, int trackId, int players, int durationTicks, String... args) {
        this.players = players;
        ctx = new FakeContext(args);
        ctx.tick = START_TICK;
        track = Tracks.byId(trackId);
        Arrays.fill(target, 1);
        game = new RaceGame(part, trackId);
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new PlayerInfo(players - 1 - i, "P" + i, 0, i, true, true));
        game.onStart(ctx, seats, COUNTDOWN, durationTicks);
    }

    private void send(int p, int buttons) {
        ByteBuffer b = ByteBuffer.allocate(8);
        RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {buttons}, 1);
        seq[p] = (seq[p] + 1) & 0xFFFF;
        b.flip();
        game.onMessage(p, MsgType.INPUT_CMD, b);
    }

    /** Steers at the next centreline point; ACTION always held so DRS opens wherever the server allows it. */
    private int autopilot(int p) {
        CarState s = game.car(p);
        double px = s.x / 65536.0, py = s.y / 65536.0;
        double tx = track.xs[target[p]], ty = track.ys[target[p]];
        for (int k = 0; k < 4 && Math.hypot(tx - px, ty - py) < 60; k++) {
            target[p] = (target[p] + 1) % track.xs.length;
            tx = track.xs[target[p]];
            ty = track.ys[target[p]];
        }
        double want = Math.atan2(ty - py, tx - px);
        double have = s.heading / 65536.0 * 2 * Math.PI;
        double err = Math.atan2(Math.sin(want - have), Math.cos(want - have));
        int b = Buttons.ACTION;
        if (err > 0.06) b |= Buttons.LEFT; else if (err < -0.06) b |= Buttons.RIGHT;
        boolean lazy = ctx.tick % 10 < p % 4;
        if ((Math.abs(err) < 0.9 || s.speed < (2 << 16)) && !lazy) b |= Buttons.THROTTLE;
        else if (Math.abs(err) >= 0.9) b |= Buttons.BRAKE;
        return b;
    }

    /** Runs until the part completes or maxTicks; returns the ticks run. */
    int run(int maxTicks) {
        int t = 0;
        for (; t < maxTicks && !game.isComplete(); t++) {
            for (int p = 0; p < players; p++) {
                if (p == 1 && t % 7 == 3) continue;            // a lost input: the server skips or repeats
                if (ctx.disconnected.contains(p)) continue;
                int b = autopilot(p);
                // odd drivers wait for lights out, even ones jump the start: the ranking then mixes penalised and clean
                if (p % 2 == 1 && t < COUNTDOWN) b &= ~Buttons.THROTTLE;
                send(p, b);
            }
            if (t == DROP_AT && players > 1) ctx.disconnected.add(players - 1);  // one driver drops: zero input from here on
            game.tick(++ctx.tick);
        }
        return t;
    }
}
