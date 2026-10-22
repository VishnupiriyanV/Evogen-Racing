package party.netclient.hunt;

import party.common.game.hunt.HuntSim;
import party.common.game.hunt.HuntState;
import party.common.net.Seq;

public final class HuntPredictor {
    private static final int PENDING = 256;
    private static final int RECENT = 3;
    private static final int NO_INPUT = 0xFFFF;

    public final HuntState predicted = new HuntState();
    public final HuntState previous = new HuntState();
    public final HuntState lastAuthoritative = new HuntState();
    private final int[] pendSeq = new int[PENDING], pendButtons = new int[PENDING];
    private int pendStart, pendCount;
    private int nextSeq;
    private boolean hunter;
    public float lastCorrectionPx, maxCorrectionPx;
    public boolean hasAuthoritative;

    public void setRole(boolean isHunter) {
        hunter = isHunter;
    }

    public boolean isHunter() { return hunter; }

    public int predict(int buttons, boolean allowed) {
        int b = allowed ? buttons : 0;
        int seq = nextSeq;
        nextSeq = Seq.next(nextSeq);
        if (pendCount == PENDING) popFront();
        pendSeq[(pendStart + pendCount) & (PENDING - 1)] = seq;
        pendButtons[(pendStart + pendCount) & (PENDING - 1)] = b;
        pendCount++;
        previous.copyFrom(predicted);
        if (hasAuthoritative) HuntSim.step(predicted, b, hunter, !allowed);
        return seq;
    }

    public void reconcile(HuntState authoritative, int lastProcessed, boolean running) {
        lastAuthoritative.copyFrom(authoritative);
        boolean first = !hasAuthoritative;
        hasAuthoritative = true;
        if (lastProcessed != NO_INPUT) {
            while (pendCount > 0 && !Seq.isMoreRecent(pendSeq[pendStart], lastProcessed)) popFront();
        }
        int bx = predicted.x, by = predicted.y;
        predicted.copyFrom(authoritative);
        for (int i = 0; i < pendCount; i++) {
            HuntSim.step(predicted, pendButtons[(pendStart + i) & (PENDING - 1)], hunter, !running);
        }
        if (first) {
            previous.copyFrom(predicted);
            return;
        }
        float dx = (predicted.x - bx) / 65536f, dy = (predicted.y - by) / 65536f;
        lastCorrectionPx = (float) Math.sqrt(dx * dx + dy * dy);
        maxCorrectionPx = Math.max(maxCorrectionPx, lastCorrectionPx);
        previous.x += predicted.x - bx;
        previous.y += predicted.y - by;
    }

    private void popFront() {
        pendStart = (pendStart + 1) & (PENDING - 1);
        pendCount--;
    }

    public int recentInputs(int[] seqOut, int[] buttonsOut) {
        int n = Math.min(RECENT, pendCount);
        for (int i = 0; i < n; i++) {
            int idx = (pendStart + pendCount - 1 - i) & (PENDING - 1);
            seqOut[i] = pendSeq[idx];
            buttonsOut[i] = pendButtons[idx];
        }
        return n;
    }

    public int pendingCount() { return pendCount; }
}
