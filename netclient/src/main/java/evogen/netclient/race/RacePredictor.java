package evogen.netclient.race;

import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.net.Seq;

public final class RacePredictor {
    private static final int PENDING = 256;
    private static final int RECENT = 3;

    private final Track track;
    public final CarState predicted = new CarState();
    public final CarState previous = new CarState();
    public final CarState lastAuthoritative = new CarState();
    private final int[] pendSeq = new int[PENDING], pendButtons = new int[PENDING];
    private int pendStart, pendCount;
    private int nextSeq;
    public float lastCorrectionPx, maxCorrectionPx;
    public boolean hasAuthoritative;
    public boolean drsEligible;

    public RacePredictor(Track track, int seat) {
        this.track = track;
        predicted.reset(track, seat);
        previous.copyFrom(predicted);
        lastAuthoritative.copyFrom(predicted);
    }

    public int predict(int buttons, boolean allowed) {
        int b = allowed ? buttons : 0;
        int seq = nextSeq;
        nextSeq = Seq.next(nextSeq);
        if (pendCount == PENDING) popFront();
        pendSeq[(pendStart + pendCount) & (PENDING - 1)] = seq;
        pendButtons[(pendStart + pendCount) & (PENDING - 1)] = b;
        pendCount++;
        previous.copyFrom(predicted);
        CarSim.step(predicted, b, false, track, drsAllowedHere(predicted));
        return seq;
    }

    public void reconcile(CarState authoritative, int lastProcessed) {
        lastAuthoritative.copyFrom(authoritative);
        hasAuthoritative = true;
        if (lastProcessed != 0xFFFF) {
            while (pendCount > 0 && !Seq.isMoreRecent(pendSeq[pendStart], lastProcessed)) popFront();
        }
        int bx = predicted.x, by = predicted.y;
        predicted.copyFrom(authoritative);
        for (int i = 0; i < pendCount; i++) {
            CarSim.step(predicted, pendButtons[(pendStart + i) & (PENDING - 1)], false, track, drsAllowedHere(predicted));
        }
        float dx = (predicted.x - bx) / 65536f, dy = (predicted.y - by) / 65536f;
        lastCorrectionPx = (float) Math.sqrt(dx * dx + dy * dy);
        maxCorrectionPx = Math.max(maxCorrectionPx, lastCorrectionPx);
        previous.x += predicted.x - bx;
        previous.y += predicted.y - by;
    }

    private boolean drsAllowedHere(CarState s) {
        return drsEligible && track.drsZoneAt(s.x >> 16, s.y >> 16) >= 0;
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
