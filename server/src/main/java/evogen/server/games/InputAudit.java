package evogen.server.games;

import java.util.ArrayList;
import java.util.List;
import evogen.common.game.GameConstants;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.ReplayFile;

/**
 * Flags input streams no human on a keyboard produces. The server is authoritative, so these
 * inputs cannot teleport a car; the audit catches a modified client that drives with a script.
 *
 * <ul>
 * <li>RAPID: more than {@link #MAX_CHANGES_PER_SECOND} button changes in each of
 *     {@link #SUSTAIN_SECONDS} consecutive seconds (a human manages short bursts, not a minute of it).</li>
 * <li>FRAME_EXACT: the steering keys change on every single tick for {@link #FRAME_EXACT_TICKS}
 *     ticks in a row (a 30 Hz tap rhythm, i.e. a controller writing the input every frame).</li>
 * </ul>
 * Only the buttons count: the DRS bit in a replay is the server's decision, not an input.
 */
public final class InputAudit {
    public static final int MAX_CHANGES_PER_SECOND = 20;
    public static final int SUSTAIN_SECONDS = 3;
    public static final int FRAME_EXACT_TICKS = GameConstants.TICK_HZ;
    private static final int TICKS_PER_SECOND = GameConstants.TICK_HZ;
    private static final int STEER = Buttons.LEFT | Buttons.RIGHT;

    public enum Rule { RAPID, FRAME_EXACT }

    public record Flag(int playerId, Rule rule, int atTick, String detail) {}

    /** Streaming check for one car: feed it the buttons consumed every tick. */
    public static final class Stream {
        private final int playerId;
        private final List<Flag> flags = new ArrayList<>();
        private int tick, prev = -1, prevSteer = -1;
        private int changesThisSecond, fastSeconds, steerStreak;
        private boolean rapidFlagged, exactFlagged;
        private int maxChangesPerSecond;

        public Stream(int playerId) { this.playerId = playerId; }

        public void feed(int value) {
            int buttons = value & ReplayFile.BUTTON_BITS, steer = buttons & STEER;
            if (prev >= 0 && buttons != prev) changesThisSecond++;
            if (prevSteer >= 0 && steer != prevSteer) steerStreak++;
            else steerStreak = 0;
            if (steerStreak >= FRAME_EXACT_TICKS && !exactFlagged) {
                exactFlagged = true;
                flags.add(new Flag(playerId, Rule.FRAME_EXACT, tick, "steering changed on " + steerStreak + " ticks in a row"));
            }
            prev = buttons;
            prevSteer = steer;
            tick++;
            if (tick % TICKS_PER_SECOND == 0) endSecond();
        }

        private void endSecond() {
            maxChangesPerSecond = Math.max(maxChangesPerSecond, changesThisSecond);
            fastSeconds = changesThisSecond > MAX_CHANGES_PER_SECOND ? fastSeconds + 1 : 0;
            if (fastSeconds >= SUSTAIN_SECONDS && !rapidFlagged) {
                rapidFlagged = true;
                flags.add(new Flag(playerId, Rule.RAPID, tick, "more than " + MAX_CHANGES_PER_SECOND
                        + " button changes per second for " + fastSeconds + " s"));
            }
            changesThisSecond = 0;
        }

        public List<Flag> flags() { return flags; }
        public int maxChangesPerSecond() { return maxChangesPerSecond; }
    }

    private InputAudit() {}

    /** Audits every car of a replay; empty when nobody drove like a machine. */
    public static List<Flag> audit(ReplayFile file) {
        List<Flag> out = new ArrayList<>();
        for (int s = 0; s < file.cars(); s++) {
            Stream st = new Stream(file.grid[s]);
            for (int t = 0; t < file.ticks; t++) st.feed(file.value(s, t));
            out.addAll(st.flags());
        }
        return out;
    }
}
