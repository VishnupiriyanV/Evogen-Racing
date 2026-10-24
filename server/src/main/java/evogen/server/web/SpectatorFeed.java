package evogen.server.web;

import java.util.Arrays;
import java.util.List;
import evogen.common.game.GameConstants;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.server.games.RaceGame;
import evogen.server.session.PlayerSlot;
import evogen.server.session.Session;

/**
 * Turns the authoritative session into compact JSON for browser spectators, at 10 Hz. Runs on the
 * server loop thread (the only thread that may read {@link Session}); the strings go to
 * {@link SpectatorBridge}, which does all socket work.
 *
 * <pre>
 * {"t":"track","id":0,"name":"Monza","w":..,"h":..,"hw":..,"pts":[x0,y0,x1,y1,...]}
 * {"t":"state","state":"ON_TRACK","part":"RACE","round":1,"rounds":3,"laps":5,"tick":1234,
 *  "cars":[{"id":0,"n":"Ana","bot":false,"on":true,"x":..,"y":..,"h":0..65535,"lap":1,"fin":false,"best":-1}],
 *  "order":[0,2,1]}
 * </pre>
 * {@code round} is 1-based. Positions are world pixels (the sim's integer part); {@code best} is the best lap in ticks or -1.
 */
public final class SpectatorFeed {
    /** 30 Hz loop / 3 = 10 Hz to browsers. */
    public static final int EVERY_TICKS = GameConstants.TICK_HZ / 10;

    /** Finished cars rank above everyone still running, earlier finish first. */
    private static final double FINISHED_BONUS = 1e12;

    private final Session session;
    private final int rounds;
    private final SpectatorBridge bridge;
    private final StringBuilder sb = new StringBuilder(4096);
    private final Integer[] order = new Integer[GameConstants.MAX_PLAYERS];
    private final double[] progress = new double[GameConstants.MAX_PLAYERS];
    private RaceGame trackOf;

    public SpectatorFeed(Session session, int rounds, SpectatorBridge bridge) {
        this.session = session;
        this.rounds = rounds;
        this.bridge = bridge;
    }

    /** Server loop thread, after every session tick. */
    public void afterTick(int tick) {
        if (tick % EVERY_TICKS != 0) return;
        RaceGame race = session.state() == Session.State.ON_TRACK ? session.race() : null;
        if (race != null && race != trackOf && race.track() != null) {
            trackOf = race;
            bridge.publishTrack(trackJson(race.trackId(), race.track()));
        }
        bridge.publishState(stateJson(tick, race));
    }

    public String trackJson(int id, Track t) {
        sb.setLength(0);
        sb.append("{\"t\":\"track\",\"id\":").append(id).append(",\"name\":");
        str(t.name);
        sb.append(",\"w\":").append(t.worldW).append(",\"h\":").append(t.worldH).append(",\"hw\":").append(t.halfWidth)
                .append(",\"pts\":[");
        for (int i = 0; i < t.xs.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(t.xs[i]).append(',').append(t.ys[i]);
        }
        return sb.append("]}").toString();
    }

    public String stateJson(int tick, RaceGame race) {
        sb.setLength(0);
        sb.append("{\"t\":\"state\",\"state\":\"").append(session.state().name()).append('"');
        sb.append(",\"part\":").append(session.part() == null ? "null" : "\"" + session.part().name() + "\"");
        sb.append(",\"round\":").append(Math.min(rounds, session.round() + 1)).append(",\"rounds\":").append(rounds);
        sb.append(",\"laps\":").append(race != null && race.track() != null ? race.laps() : 0);
        sb.append(",\"tick\":").append(tick).append(",\"cars\":[");
        int n = 0;
        List<Integer> grid = session.grid();
        boolean first = true;
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            PlayerSlot s = session.slot(id);
            boolean inGrid = race != null && grid.contains(id);
            if (!s.occupied && !inGrid) continue;
            CarState c = inGrid ? race.carView(id) : null;
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"id\":").append(id).append(",\"n\":");
            str(s.name);
            sb.append(",\"bot\":").append(s.bot).append(",\"on\":").append(s.connected());
            if (c != null) {
                sb.append(",\"x\":").append(c.x >> 16).append(",\"y\":").append(c.y >> 16).append(",\"h\":").append(c.heading & 0xFFFF)
                        .append(",\"lap\":").append(c.lap).append(",\"fin\":").append(c.finished);
                int best = race.bestLapTicks(id);
                sb.append(",\"best\":").append(best >= evogen.common.game.SessionCodec.NO_LAP ? -1 : best);
                order[n] = id;
                progress[id] = race.isQualifying() ? -best : race.progressOf(id) + (c.finished ? FINISHED_BONUS - race.finishTickOf(id) : 0);
                n++;
            }
            sb.append('}');
        }
        sb.append("],\"order\":[");
        Arrays.sort(order, 0, n, (a, b) -> Double.compare(progress[b], progress[a]));
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            sb.append(order[i]);
        }
        return sb.append("]}").toString();
    }

    private void str(String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        sb.append('"');
    }
}
