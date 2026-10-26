package evogen.server.games;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import evogen.common.game.PlayerInfo;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Paddock;
import evogen.common.game.race.RaceCodec;
import evogen.common.net.MsgType;
import static org.junit.jupiter.api.Assertions.*;

/** Qualifying from the garages: cars leave one after another, and every human voting ends the session. */
class QualifyingPaddockTest {
    private static final int COUNTDOWN = 90, DURATION = 30 * 120;

    private final FakeContext ctx = new FakeContext();
    private final RaceGame game = new RaceGame(WeekendPart.QUALIFYING, 0);
    private final int[] seq = new int[4];

    private void start(boolean... bots) {
        ctx.tick = 1000;
        List<PlayerInfo> seats = new ArrayList<>();
        for (int i = 0; i < bots.length; i++) seats.add(new PlayerInfo(i, "P" + i, 0, i, bots[i], true));
        game.onStart(ctx, seats, COUNTDOWN, DURATION);
    }

    private void tickAll(int ticks) {
        for (int t = 0; t < ticks; t++) {
            for (int p = 0; p < 3; p++) {
                ByteBuffer b = ByteBuffer.allocate(8);
                RaceCodec.writeInput(b, new int[] {seq[p]}, new int[] {Buttons.THROTTLE}, 1);
                seq[p] = (seq[p] + 1) & 0xFFFF;
                b.flip();
                game.onMessage(p, MsgType.INPUT_CMD, b);
            }
            game.tick(++ctx.tick);
        }
    }

    private void vote(int p, boolean skip) {
        ByteBuffer b = ByteBuffer.allocate(1);
        RaceCodec.writeVoteSkip(b, skip);
        b.flip();
        game.onMessage(p, MsgType.VOTE_SKIP, b);
    }

    private static boolean moved(CarState c, int x, int y) {
        return c.x != x || c.y != y;
    }

    @Test void carsLeaveTheirGaragesOneAfterAnother() {
        start(false, false, false);
        int[] x = new int[3], y = new int[3];
        for (int p = 0; p < 3; p++) {
            x[p] = game.car(p).x;
            y[p] = game.car(p).y;
        }
        tickAll(COUNTDOWN + 2);
        assertTrue(moved(game.car(0), x[0], y[0]), "slot 0 leaves at lights out");
        assertFalse(moved(game.car(1), x[1], y[1]), "slot 1 still waits");
        tickAll(Paddock.releaseTick(1));
        assertTrue(moved(game.car(1), x[1], y[1]), "slot 1 leaves 1.5 s later");
        assertFalse(moved(game.car(2), x[2], y[2]), "slot 2 still waits");
        tickAll(Paddock.releaseTick(1));
        assertTrue(moved(game.car(2), x[2], y[2]));
    }

    @Test void everyHumanVotingEndsQualifying() {
        start(false, false, true);
        tickAll(COUNTDOWN + 5);
        vote(0, true);
        vote(2, true);                                              // a bot's vote does not count
        tickAll(RaceGame.DONE_TICKS + 5);
        assertFalse(game.isComplete(), "one of two humans voted");
        vote(0, false);
        vote(1, true);
        tickAll(RaceGame.DONE_TICKS + 5);
        assertFalse(game.isComplete(), "player 0 took the vote back");
        vote(0, true);
        tickAll(RaceGame.DONE_TICKS + 1);
        assertTrue(game.isComplete(), "both humans voted: qualifying is over");
        assertTrue(ctx.log.stream().anyMatch(l -> l.contains("every driver voted")));
    }

    @Test void aDisconnectedDriverIsNotWaitedFor() {
        start(false, false);
        tickAll(COUNTDOWN + 5);
        vote(0, true);
        game.onConnectionChanged(1, false);
        tickAll(RaceGame.DONE_TICKS + 1);
        assertTrue(game.isComplete());
    }
}
