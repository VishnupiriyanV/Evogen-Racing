package party.server;

import java.util.ArrayList;
import java.util.List;
import party.common.net.ConditionerProfile;
import party.common.net.Ports;
import party.common.util.Log;

/** Every server command-line option (docs/02 §6), as --key=value. */
public record ServerConfig(int udpPort, int tcpPort, List<Integer> playlist, int rounds, int laps, int bots,
                           ConditionerProfile conditioner, String snapshotMode, long seed,
                           boolean tamperRoulette, String logDir, String track, boolean huntNoFilter) {

    public static final List<Integer> DEFAULT_PLAYLIST = List.of(1, 2, 3, 4, 5);
    public static final int DEFAULT_LAPS = 3;

    public static ServerConfig defaults() {
        return parse(new String[0]);
    }

    public static ServerConfig parse(String[] args) {
        int udpPort = Ports.UDP, tcpPort = Ports.TCP, rounds = 0, laps = DEFAULT_LAPS, bots = 0;
        List<Integer> playlist = DEFAULT_PLAYLIST;
        ConditionerProfile conditioner = ConditionerProfile.PERFECT;
        String snapshotMode = "delta", logDir = "logs", track = "random";
        long seed = System.nanoTime();
        boolean tamper = false, huntNoFilter = false;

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
                case "--playlist" -> playlist = parseList(value);
                case "--rounds" -> rounds = Integer.parseInt(value);
                case "--laps" -> laps = Integer.parseInt(value);
                case "--bots" -> bots = Integer.parseInt(value);
                case "--conditioner" -> conditioner = ConditionerProfile.byName(value);
                case "--snapshot-mode" -> snapshotMode = value;
                case "--seed" -> seed = Long.parseLong(value);
                case "--tamper-roulette" -> tamper = value.isEmpty() || Boolean.parseBoolean(value);
                case "--log-dir" -> logDir = value;
                case "--track" -> track = value;
                case "--hunt-no-filter" -> huntNoFilter = value.isEmpty() || Boolean.parseBoolean(value);
                default -> Log.warn("ignoring unknown option %s", arg);
            }
        }
        if (rounds <= 0) rounds = playlist.size();
        return new ServerConfig(udpPort, tcpPort, playlist, rounds, laps, bots, conditioner,
                snapshotMode, seed, tamper, logDir, track, huntNoFilter);
    }

    private static List<Integer> parseList(String value) {
        List<Integer> out = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) out.add(Integer.parseInt(part.trim()));
        }
        if (out.isEmpty()) throw new IllegalArgumentException("empty playlist");
        return List.copyOf(out);
    }

    public ServerConfig withPorts(int udp, int tcp) {
        return new ServerConfig(udp, tcp, playlist, rounds, laps, bots, conditioner, snapshotMode, seed,
                tamperRoulette, logDir, track, huntNoFilter);
    }
}
