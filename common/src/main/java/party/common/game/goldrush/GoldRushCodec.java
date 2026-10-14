package party.common.game.goldrush;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import party.common.net.ByteIO;

/** Gold Rush payloads after the gameId byte (docs/games/20 §3). Events carry their code first. */
public final class GoldRushCodec {
    public static final int EV_PICKED = 1;
    public static final int EV_DIG_RESULT = 2;
    public static final int EV_PHASE_DUG = 3;
    public static final int EV_SHOWDOWN = 4;
    public static final int EV_STATE_SYNC = 9;

    public static final int STEP_PICKING = 0, STEP_DIGGING = 1, STEP_SHOWDOWN = 2;

    public record Prompt(int phase, int timeoutTicks, int availableMask) {}
    public record Action(int phase, int tile) {}
    public record Picked(int phase, int playerId) {}
    public record DigResult(int phase, int tile, int value, int share, int diggers) {}
    public record Dig(int playerId, int tile) {}
    public record PhaseDug(int phase, List<Dig> digs) {}
    public record Total(int playerId, int total) {}
    public record Showdown(int[] values, int[] dugByMask, List<Total> totals) {}
    public record MyResult(int tile, int value, int share) {}
    public record StateSync(int phase, int step, int ticksLeft, int availableMask, int[] dugByMask, int myPick,
                            int pickedPlayersMask, List<MyResult> myResults) {}

    private GoldRushCodec() {}

    public static void encodePrompt(ByteBuffer b, Prompt m) {
        ByteIO.putU8(b, m.phase());
        ByteIO.putU16(b, m.timeoutTicks());
        ByteIO.putU16(b, m.availableMask());
    }

    public static Prompt decodePrompt(ByteBuffer b) {
        return new Prompt(ByteIO.getU8(b), ByteIO.getU16(b), ByteIO.getU16(b));
    }

    public static void encodeAction(ByteBuffer b, Action m) {
        ByteIO.putU8(b, m.phase());
        ByteIO.putU8(b, m.tile());
    }

    public static Action decodeAction(ByteBuffer b) {
        return new Action(ByteIO.getU8(b), ByteIO.getU8(b));
    }

    public static void encodePicked(ByteBuffer b, Picked m) {
        ByteIO.putU8(b, EV_PICKED);
        ByteIO.putU8(b, m.phase());
        ByteIO.putU8(b, m.playerId());
    }

    public static Picked decodePicked(ByteBuffer b) {
        return new Picked(ByteIO.getU8(b), ByteIO.getU8(b));
    }

    public static void encodeDigResult(ByteBuffer b, DigResult m) {
        ByteIO.putU8(b, EV_DIG_RESULT);
        ByteIO.putU8(b, m.phase());
        ByteIO.putU8(b, m.tile());
        b.put((byte) m.value());
        b.put((byte) m.share());
        ByteIO.putU8(b, m.diggers());
    }

    public static DigResult decodeDigResult(ByteBuffer b) {
        return new DigResult(ByteIO.getU8(b), ByteIO.getU8(b), b.get(), b.get(), ByteIO.getU8(b));
    }

    public static void encodePhaseDug(ByteBuffer b, PhaseDug m) {
        ByteIO.putU8(b, EV_PHASE_DUG);
        ByteIO.putU8(b, m.phase());
        ByteIO.putU8(b, m.digs().size());
        for (Dig d : m.digs()) {
            ByteIO.putU8(b, d.playerId());
            ByteIO.putU8(b, d.tile());
        }
    }

    public static PhaseDug decodePhaseDug(ByteBuffer b) {
        int phase = ByteIO.getU8(b);
        int n = ByteIO.getU8(b);
        List<Dig> digs = new ArrayList<>(n);
        for (int i = 0; i < n; i++) digs.add(new Dig(ByteIO.getU8(b), ByteIO.getU8(b)));
        return new PhaseDug(phase, digs);
    }

    public static void encodeShowdown(ByteBuffer b, Showdown m) {
        ByteIO.putU8(b, EV_SHOWDOWN);
        for (int t = 0; t < GoldRushRules.TILES; t++) b.put((byte) m.values()[t]);
        for (int t = 0; t < GoldRushRules.TILES; t++) ByteIO.putU8(b, m.dugByMask()[t]);
        ByteIO.putU8(b, m.totals().size());
        for (Total t : m.totals()) {
            ByteIO.putU8(b, t.playerId());
            ByteIO.putI16(b, t.total());
        }
    }

    public static Showdown decodeShowdown(ByteBuffer b) {
        int[] values = new int[GoldRushRules.TILES];
        for (int t = 0; t < values.length; t++) values[t] = b.get();
        int[] dug = new int[GoldRushRules.TILES];
        for (int t = 0; t < dug.length; t++) dug[t] = ByteIO.getU8(b);
        int n = ByteIO.getU8(b);
        List<Total> totals = new ArrayList<>(n);
        for (int i = 0; i < n; i++) totals.add(new Total(ByteIO.getU8(b), ByteIO.getI16(b)));
        return new Showdown(values, dug, totals);
    }

    public static void encodeStateSync(ByteBuffer b, StateSync m) {
        ByteIO.putU8(b, EV_STATE_SYNC);
        ByteIO.putU8(b, m.phase());
        ByteIO.putU8(b, m.step());
        ByteIO.putU16(b, m.ticksLeft());
        ByteIO.putU16(b, m.availableMask());
        for (int t = 0; t < GoldRushRules.TILES; t++) ByteIO.putU8(b, m.dugByMask()[t]);
        b.put((byte) m.myPick());
        ByteIO.putU8(b, m.pickedPlayersMask());
        ByteIO.putU8(b, m.myResults().size());
        for (MyResult r : m.myResults()) {
            ByteIO.putU8(b, r.tile());
            b.put((byte) r.value());
            b.put((byte) r.share());
        }
    }

    public static StateSync decodeStateSync(ByteBuffer b) {
        int phase = ByteIO.getU8(b);
        int step = ByteIO.getU8(b);
        int ticksLeft = ByteIO.getU16(b);
        int available = ByteIO.getU16(b);
        int[] dug = new int[GoldRushRules.TILES];
        for (int t = 0; t < dug.length; t++) dug[t] = ByteIO.getU8(b);
        int myPick = b.get();
        int picked = ByteIO.getU8(b);
        int n = ByteIO.getU8(b);
        List<MyResult> results = new ArrayList<>(n);
        for (int i = 0; i < n; i++) results.add(new MyResult(ByteIO.getU8(b), b.get(), b.get()));
        return new StateSync(phase, step, ticksLeft, available, dug, myPick, picked, results);
    }
}
