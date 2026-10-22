package party.netclient.hill;

import party.common.game.hill.ArenaSim;
import party.common.game.hill.DiscState;
import party.common.net.Seq;

public final class DiscPredictor {
    private static final int PENDING = 256;
    private static final int RECENT = 3;
    private static final int NO_INPUT = 0xFFFF;
    private static final int FROZEN_BIT = 1 << 8;
    private static final int BUTTON_BITS = 0xFF;

    public final DiscState predicted = new DiscState();
    public final DiscState previous = new DiscState();
    public final DiscState lastAuthoritative = new DiscState();
    private final int[] pendSeq = new int[PENDING], pendButtons = new int[PENDING];
    private int pendStart, pendCount;
    private int nextSeq;
    public float lastCorrectionPx, maxCorrectionPx;
    public boolean hasAuthoritative;

    public DiscPredictor(int seat) {
        ArenaSim.reset(predicted, seat);
        previous.copyFrom(predicted);
        lastAuthoritative.copyFrom(predicted);
    }

    public int predict(int buttons, boolean allowed) {
        int b = allowed ? buttons & BUTTON_BITS : 0;
        int seq = nextSeq;
        nextSeq = Seq.next(nextSeq);
        if (pendCount == PENDING) popFront();
        int at = (pendStart + pendCount) & (PENDING - 1);
        pendSeq[at] = seq;
        pendButtons[at] = b | (allowed ? 0 : FROZEN_BIT);
        pendCount++;
        previous.copyFrom(predicted);
        ArenaSim.stepPlayer(predicted, b, !allowed);
        return seq;
    }

    public void reconcile(DiscState authoritative, int lastProcessed) {
        lastAuthoritative.copyFrom(authoritative);
        hasAuthoritative = true;
        if (lastProcessed != NO_INPUT) {
            while (pendCount > 0 && !Seq.isMoreRecent(pendSeq[pendStart], lastProcessed)) popFront();
        }
        int bx = predicted.x, by = predicted.y;
        boolean wasRespawning = predicted.respawning();
        predicted.copyFrom(authoritative);
        for (int i = 0; i < pendCount; i++) {
            int b = pendButtons[(pendStart + i) & (PENDING - 1)];
            ArenaSim.stepPlayer(predicted, b & BUTTON_BITS, (b & FROZEN_BIT) != 0);
        }
        float dx = (predicted.x - bx) / 65536f, dy = (predicted.y - by) / 65536f;
        lastCorrectionPx = (float) Math.sqrt(dx * dx + dy * dy);
        if (!wasRespawning && !predicted.respawning()) maxCorrectionPx = Math.max(maxCorrectionPx, lastCorrectionPx);
        previous.x += predicted.x - bx;
        previous.y += predicted.y - by;
    }

    public int recentInputs(int[] seqOut, int[] buttonsOut) {
        int n = Math.min(RECENT, pendCount);
        for (int i = 0; i < n; i++) {
            int idx = (pendStart + pendCount - 1 - i) & (PENDING - 1);
            seqOut[i] = pendSeq[idx];
            buttonsOut[i] = pendButtons[idx] & BUTTON_BITS;
        }
        return n;
    }

    public int pendingCount() { return pendCount; }

    private void popFront() {
        pendStart = (pendStart + 1) & (PENDING - 1);
        pendCount--;
    }
}
