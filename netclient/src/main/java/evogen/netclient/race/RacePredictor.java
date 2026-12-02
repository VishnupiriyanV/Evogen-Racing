package evogen.netclient.race;

import evogen.common.game.race.CarCollisions;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.Slipstream;
import evogen.common.game.race.Track;
import evogen.common.math.FixedTrig;
import evogen.common.net.Seq;

public final class RacePredictor {
    private static final int PENDING = 256;

    private final Track track;
    public final CarState predicted = new CarState();
    public final CarState previous = new CarState();
    public final CarState lastAuthoritative = new CarState();
    private final int[] pendSeq = new int[PENDING], pendButtons = new int[PENDING], pendTow = new int[PENDING];
    private final int[] towX = new int[RaceCodec.MAX_PLAYERS], towY = new int[RaceCodec.MAX_PLAYERS];
    private final int[] towH = new int[RaceCodec.MAX_PLAYERS];
    private int towCount;
    /** Tow factor used by the last predicted tick, and how many predicted ticks were towed. */
    public int lastTow = Slipstream.NONE;
    public long towedTicks;
    private int pendStart, pendCount;
    private int nextSeq;
    public float lastCorrectionPx, maxCorrectionPx;
    public boolean hasAuthoritative;
    public boolean drsEligible;

    /** The other cars on a given server tick, for contact prediction. */
    public interface Remotes {
        /** Writes the remote cars on {@code serverTick} into {@code out}, returns how many. */
        int fill(int serverTick, CarState[] out);
    }

    private Remotes remotes;
    /** Server tick of the last authoritative state; pending input i is applied on baseTick + 1 + i. */
    private int baseTick = Integer.MIN_VALUE;
    /**
     * The other cars as my prediction sees them: taken on baseTick, then moved one tick per predicted tick (straight on
     * at their speed) and pushed by contacts, so a bump moves both cars as it does on the server.
     */
    private final CarState[] remoteBuf = new CarState[RaceCodec.MAX_PLAYERS - 1];
    private int remoteCount;
    private final CarState[] contactSet = new CarState[RaceCodec.MAX_PLAYERS];
    /** Predicted ticks on which my car touched another car. */
    public long predictedContacts;

    /** A weather change (Forecast via EVENT 1 TRACK): from server tick {@link #changeTick} the car steps on {@link #after}. */
    private int changeTick = Integer.MAX_VALUE;
    private Track before, after;

    public void setWeatherChange(int serverTick, Track wetOrDry) {
        before = track;
        after = wetOrDry;
        changeTick = serverTick;
    }

    /** The virtual safety car's window (EVENT 8 FLAG), absolute server ticks; the server limits inputs over it. */
    private int scFrom = Integer.MAX_VALUE, scTo = Integer.MIN_VALUE;

    public void setSafetyCar(int fromTick, int toTick) {
        scFrom = fromTick;
        scTo = toTick;
    }

    /**
     * The input as the server steps it on tick {@code t}: limited while the safety car is out. Like {@link #trackOn},
     * it assumes pending input i runs on baseTick + 1 + i; with a deeper server input buffer the window's two edges
     * can be off by that many ticks (a small correction there).
     */
    private int asStepped(int buttons, int t) {
        return baseTick != Integer.MIN_VALUE && t >= scFrom && t < scTo ? evogen.common.game.race.SafetyCar.limit(buttons, predicted) : buttons;
    }

    /** The track for server tick {@code t} (pending input i runs on baseTick + 1 + i). */
    private Track trackOn(int t) {
        return after != null && baseTick != Integer.MIN_VALUE && t >= changeTick ? after : before != null ? before : track;
    }

    public RacePredictor(Track track, int seat) {
        this.track = track;
        for (int i = 0; i < remoteBuf.length; i++) remoteBuf[i] = new CarState();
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
        int tow = Slipstream.towFactor(predicted, towX, towY, towH, towCount);
        pendTow[(pendStart + pendCount) & (PENDING - 1)] = tow;
        pendCount++;
        lastTow = tow;
        if (tow != Slipstream.NONE) towedTicks++;
        previous.copyFrom(predicted);
        CarSim.step(predicted, asStepped(b, baseTick + pendCount), false, trackOn(baseTick + pendCount), drsAllowedHere(predicted), tow);
        if (contact()) predictedContacts++;
        return seq;
    }

    /** Predict contact with other cars (every part has contact); null switches it off. */
    public void setRemotes(Remotes r) { remotes = r; }

    /** As {@link #reconcile(CarState, int)}, also telling which server tick the state is from (needed for contacts). */
    public void reconcile(CarState authoritative, int lastProcessed, int serverTick) {
        baseTick = serverTick;
        reconcile(authoritative, lastProcessed);
    }

    /** Takes the other cars as they were on baseTick (the start of every replay). */
    private void loadRemotes() {
        remoteCount = remotes == null || baseTick == Integer.MIN_VALUE ? 0 : Math.min(remotes.fill(baseTick, remoteBuf), remoteBuf.length);
    }

    /**
     * My car takes only this share of a predicted contact's push and speed change. The other cars carry on straight
     * from a snapshot a round trip old, so near a car their spot is off by tens of px (p95 13 px, max 60 on the wifi
     * preset) and many predicted contacts never happen on the server; each was a shove on my car that the next
     * snapshot took back. Wifi preset, 4 bots, Monza: corrections of 2 px or more fell from 1426 to 705, of 4 px or
     * more from 554 to 176, max 18.4 to 12.9 px. The rest of a real bump arrives with the reconcile, eased on screen.
     */
    private static final int OWN_CONTACT_NUM = 1, OWN_CONTACT_DEN = 2;

    /**
     * One predicted tick for the other cars, then contact as the server resolves it after every car has stepped.
     * Remote cars carry on straight at their speed: their inputs are unknown, and a guess that turns is worse
     * (measured on Monza and Spa with keyboard-like drivers: extrapolating the last turn rate is no better, and a
     * guess of the pressed keys only helps the median, not the tail). A car that has finished coasts on
     * the server and no longer collides, so its copy keeps moving but stays out of the contact set.
     */
    private boolean contact() {
        if (remoteCount == 0 || predicted.finished) return false;
        contactSet[0] = predicted;
        int k = 1;
        for (int i = 0; i < remoteCount; i++) {
            CarState r = remoteBuf[i];
            r.x += (int) (((long) FixedTrig.cos(r.heading) * r.speed) >> 16);
            r.y += (int) (((long) FixedTrig.sin(r.heading) * r.speed) >> 16);
            if (!r.finished) contactSet[k++] = r;
        }
        for (int i = k; i < contactSet.length; i++) contactSet[i] = null;
        if (k <= 1) return false;
        int x0 = predicted.x, y0 = predicted.y, s0 = predicted.speed, l0 = predicted.lat, d0 = predicted.damage;
        boolean touched = (CarCollisions.resolve(contactSet, track) & 1) != 0;
        predicted.damage = d0;   // contact here is a guess; damage from it is the server's to give
        if (touched) {
            predicted.x = x0 + (predicted.x - x0) * OWN_CONTACT_NUM / OWN_CONTACT_DEN;
            predicted.y = y0 + (predicted.y - y0) * OWN_CONTACT_NUM / OWN_CONTACT_DEN;
            predicted.speed = s0 + (predicted.speed - s0) * OWN_CONTACT_NUM / OWN_CONTACT_DEN;
            predicted.lat = l0 + (predicted.lat - l0) * OWN_CONTACT_NUM / OWN_CONTACT_DEN;
        }
        return touched;
    }

    public void reconcile(CarState authoritative, int lastProcessed) {
        lastAuthoritative.copyFrom(authoritative);
        hasAuthoritative = true;
        if (lastProcessed != 0xFFFF) {
            while (pendCount > 0 && !Seq.isMoreRecent(pendSeq[pendStart], lastProcessed)) popFront();
        }
        int bx = predicted.x, by = predicted.y, bh = predicted.heading;
        predicted.copyFrom(authoritative);
        loadRemotes();
        for (int i = 0; i < pendCount; i++) {
            int idx = (pendStart + i) & (PENDING - 1);
            CarSim.step(predicted, asStepped(pendButtons[idx], baseTick + 1 + i), false, trackOn(baseTick + 1 + i),
                    drsAllowedHere(predicted), pendTow[idx]);
            contact();
        }
        float dx = (predicted.x - bx) / 65536f, dy = (predicted.y - by) / 65536f;
        lastCorrectionPx = (float) Math.sqrt(dx * dx + dy * dy);
        maxCorrectionPx = Math.max(maxCorrectionPx, lastCorrectionPx);
        // the drawn car lerps previous -> predicted; moving both by the correction keeps the in-between frames
        // consistent with the view's eased offset (a heading left behind popped the car and the chase camera)
        previous.x += predicted.x - bx;
        previous.y += predicted.y - by;
        previous.heading = (previous.heading + predicted.heading - bh) & 0xFFFF;
    }

    /**
     * The other cars the next {@link #predict} checks for a slipstream: Q16.16 positions and
     * binary-angle headings, as last seen. Replays reuse the tow each input was predicted with, so a
     * wrong guess shows up as a correction, never as drift.
     */
    public void setTowCars(int[] xs, int[] ys, int[] headings, int n) {
        setTowCars(xs, ys, headings, null, n, 0);
    }

    /**
     * As above, but each car is first dead-reckoned {@code leadTicks} ahead along its heading at its
     * speed (Q16.16 px/tick). What we see of a remote car is old by the interpolation delay plus the
     * round trip, while the server decides the tow against where it is now, so the view passes
     * {@code interpDelay + pendingCount()}.
     */
    public void setTowCars(int[] xs, int[] ys, int[] headings, int[] speeds, int n, int leadTicks) {
        towCount = Math.min(n, towX.length);
        for (int i = 0; i < towCount; i++) {
            long ahead = speeds == null ? 0 : (long) speeds[i] * leadTicks;
            towX[i] = xs[i] + (int) ((FixedTrig.cos(headings[i]) * ahead) >> 16);
            towY[i] = ys[i] + (int) ((FixedTrig.sin(headings[i]) * ahead) >> 16);
            towH[i] = headings[i] & 0xFFFF;
        }
    }

    private final int[] fx = new int[RaceCodec.MAX_PLAYERS], fy = new int[RaceCodec.MAX_PLAYERS];
    private final int[] fh = new int[RaceCodec.MAX_PLAYERS], fs = new int[RaceCodec.MAX_PLAYERS];

    /** Convenience for float callers: positions in px, headings in radians, speeds in px/tick. */
    public void setTowCarsPx(float[] xs, float[] ys, float[] headingsRad, float[] speeds, int n, int leadTicks) {
        int m = Math.min(n, fx.length);
        for (int i = 0; i < m; i++) {
            fx[i] = Math.round(xs[i] * 65536f);
            fy[i] = Math.round(ys[i] * 65536f);
            fh[i] = (int) Math.round(headingsRad[i] / (2 * Math.PI) * 65536.0) & 0xFFFF;
            fs[i] = Math.round(speeds[i] * 65536f);
        }
        setTowCars(fx, fy, fh, fs, m, leadTicks);
    }

    private boolean drsAllowedHere(CarState s) {
        return drsEligible && track.drsZoneAt(s.x >> 16, s.y >> 16) >= 0;
    }

    private void popFront() {
        pendStart = (pendStart + 1) & (PENDING - 1);
        pendCount--;
    }

    public int recentInputs(int[] seqOut, int[] buttonsOut) {
        return recentInputs(seqOut, buttonsOut, RaceCodec.DEFAULT_INPUT_REDUNDANCY);
    }

    /** Newest up to {@code redundancy} (1..RaceCodec.MAX_INPUTS) pending inputs, newest first, for INPUT_CMD. */
    public int recentInputs(int[] seqOut, int[] buttonsOut, int redundancy) {
        int r = Math.max(1, Math.min(RaceCodec.MAX_INPUTS, redundancy));
        int n = Math.min(Math.min(r, pendCount), Math.min(seqOut.length, buttonsOut.length));
        for (int i = 0; i < n; i++) {
            int idx = (pendStart + pendCount - 1 - i) & (PENDING - 1);
            seqOut[i] = pendSeq[idx];
            buttonsOut[i] = pendButtons[idx];
        }
        return n;
    }

    public int pendingCount() { return pendCount; }

    /** How many other cars the contact prediction carries; {@link #remote(int)} is one on my latest predicted tick. */
    public int remoteCount() { return remoteCount; }

    public CarState remote(int i) { return remoteBuf[i]; }

    /** The server tick the {@link #remote(int)} copies are on now (baseTick plus one per predicted input). */
    public int remoteTick() { return baseTick == Integer.MIN_VALUE ? Integer.MIN_VALUE : baseTick + pendCount; }
}
