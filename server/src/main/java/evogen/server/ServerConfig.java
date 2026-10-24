package evogen.server;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import evogen.common.game.race.Tracks;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Ports;
import evogen.common.util.Log;

public record ServerConfig(int udpPort, int tcpPort, List<Integer> calendar, int laps, int qualiSeconds, int bots,
                           ConditionerProfile conditioner, String snapshotMode, long seed, String logDir,
                           int snapshotBudget, boolean priority) {

    /** 0 = each track's own lap count; -1 qualifying seconds = sized to the track's lap length. */
    public static final int TRACK_LAPS = 0;
    public static final int AUTO_QUALI = -1;
    /** The real circuits; the short Neon Loop is opt-in (--calendar=neon or the host's chips). */
    public static final String DEFAULT_CALENDAR = "monza,spa,silverstone";
    /** Bytes per SNAPSHOT datagram (header included) that interest management aims for (E-NET-2). */
    public static final int DEFAULT_SNAPSHOT_BUDGET = 400;
    public static final int MIN_SNAPSHOT_BUDGET = 64;

    public static ServerConfig defaults() {
        return parse(new String[0]);
    }

    public static ServerConfig parse(String[] args) {
        int udpPort = Ports.UDP, tcpPort = Ports.TCP, laps = TRACK_LAPS, qualiSeconds = AUTO_QUALI, bots = 0;
        String calendar = DEFAULT_CALENDAR;
        ConditionerProfile conditioner = ConditionerProfile.PERFECT;
        String snapshotMode = "delta", logDir = "logs";
        long seed = System.nanoTime();
        int snapshotBudget = DEFAULT_SNAPSHOT_BUDGET;
        boolean priority = true;

        for (String arg : args) {
            String key = arg, value = "";
            int eq = arg.indexOf('=');
            if (eq >= 0) {
                key = arg.substring(0, eq);
                value = arg.substring(eq + 1);
            }
            switch (key) {
                case "--udp-port" -> udpPort = Integer.parseInt(value);
                case "--tcp-port" -> tcpPort = Integer.parseInt(value);
                case "--calendar", "--track" -> calendar = value;
                case "--laps" -> laps = Integer.parseInt(value);
                case "--quali-seconds" -> qualiSeconds = Integer.parseInt(value);
                case "--bots" -> bots = Integer.parseInt(value);
                case "--conditioner" -> conditioner = ConditionerProfile.byName(value);
                case "--snapshot-mode" -> snapshotMode = value;
                case "--seed" -> seed = Long.parseLong(value);
                case "--log-dir" -> logDir = value;
                case "--snapshot-budget" -> snapshotBudget = Integer.parseInt(value);
                case "--priority" -> priority = parseOnOff(value);
                default -> Log.warn("ignoring unknown option %s", arg);
            }
        }
        if (laps < 0 || laps > 99) throw new IllegalArgumentException("laps must be 1..99 (0 = track default)");
        if (qualiSeconds < AUTO_QUALI || qualiSeconds > 600) throw new IllegalArgumentException("quali-seconds must be 0..600");
        if (snapshotBudget < MIN_SNAPSHOT_BUDGET || snapshotBudget > 1200) {
            throw new IllegalArgumentException("snapshot-budget must be " + MIN_SNAPSHOT_BUDGET + "..1200 bytes");
        }
        return new ServerConfig(udpPort, tcpPort, parseCalendar(calendar, seed), laps, qualiSeconds, bots,
                conditioner, snapshotMode, seed, logDir, snapshotBudget, priority);
    }

    private static boolean parseOnOff(String v) {
        return switch (v) {
            case "on", "true", "1" -> true;
            case "off", "false", "0" -> false;
            default -> throw new IllegalArgumentException("expected on or off, got " + v);
        };
    }

    /** Track names or ids separated by commas; "all" is every track in order, "random" one random track. */
    static List<Integer> parseCalendar(String value, long seed) {
        if (value.equalsIgnoreCase("all")) {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < Tracks.ALL.length; i++) all.add(i);
            return List.copyOf(all);
        }
        List<Integer> out = new ArrayList<>();
        for (String part : value.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            if (p.equalsIgnoreCase("random")) out.add(new SplittableRandom(seed).nextInt(Tracks.ALL.length));
            else if (p.chars().allMatch(Character::isDigit)) out.add(checkedId(Integer.parseInt(p)));
            else out.add(Tracks.idOf(p));
        }
        if (out.isEmpty()) throw new IllegalArgumentException("empty calendar");
        return List.copyOf(out);
    }

    private static int checkedId(int id) {
        if (id < 0 || id >= Tracks.ALL.length) throw new IllegalArgumentException("unknown track id " + id);
        return id;
    }

    public ServerConfig withPorts(int udp, int tcp) {
        return new ServerConfig(udp, tcp, calendar, laps, qualiSeconds, bots, conditioner, snapshotMode, seed, logDir,
                snapshotBudget, priority);
    }
}
