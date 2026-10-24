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
                           String replayDir, boolean sprint, String mode, boolean tyres, String weather) {

    /** Race length when tyres are on and --laps is not given (long enough for a pit stop to pay). */
    public static final int TYRE_LAPS = 5;
    /** 0 = each track's own lap count; -1 qualifying seconds = sized to the track's lap length. */
    public static final int TRACK_LAPS = 0;
    public static final int AUTO_QUALI = -1;
    /** The real circuits; the short Neon Loop is opt-in (--calendar=neon or the host's chips). */
    public static final String DEFAULT_CALENDAR = "monza,spa,silverstone";
    /** Replays are off unless a folder is given; ServerMain defaults it to "replays" (tests write nothing). */
    public static final String NO_REPLAYS = "", DEFAULT_REPLAY_DIR = "replays";

    /** Folder of custom {@code *.trk} circuits (E-GAME-6), relative to the working directory. */
    public static final String DEFAULT_TRACKS_DIR = "tracks";

    /** --weather values (E-GAME-5): always dry, always wet, or per track from the seed. */
    public static final String WEATHER_DRY = "dry", WEATHER_WET = "wet", WEATHER_RANDOM = "random";
    /** Chance of rain per track with --weather=random, in percent. */
    public static final int WET_CHANCE_PERCENT = 35;

    /** The weather (Track.DRY / Track.WET) for a track: qualifying and the race of a round share it. */
    public int weatherFor(int trackId) {
        return switch (weather) {
            case WEATHER_WET -> evogen.common.game.race.Track.WET;
            case WEATHER_RANDOM -> new SplittableRandom(seed * 31 + trackId).nextInt(100) < WET_CHANCE_PERCENT
                    ? evogen.common.game.race.Track.WET : evogen.common.game.race.Track.DRY;
            default -> evogen.common.game.race.Track.DRY;
        };
    }

    /** --mode values: a normal race weekend, or elimination races (E-GAME-8). */
    public static final String MODE_RACE = "race", MODE_ELIMINATION = "elimination";

    public boolean elimination() { return MODE_ELIMINATION.equals(mode); }

    public static ServerConfig defaults() {
        return parse(new String[0]);
    }

    public static ServerConfig parse(String[] args) {
        int udpPort = Ports.UDP, tcpPort = Ports.TCP, laps = TRACK_LAPS, qualiSeconds = AUTO_QUALI, bots = 0;
        String calendar = DEFAULT_CALENDAR;
        ConditionerProfile conditioner = ConditionerProfile.PERFECT;
        String snapshotMode = "delta", logDir = "logs", replayDir = NO_REPLAYS;
        boolean sprint = false;
        String mode = MODE_RACE;
        long seed = System.nanoTime();
        boolean tyres = false;
        String tracksDir = DEFAULT_TRACKS_DIR;
        String weather = WEATHER_DRY;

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
                case "--replay-dir" -> replayDir = value;
                case "--sprint" -> sprint = onOff(key, value);
                case "--mode" -> mode = value.toLowerCase();
                case "--tyres" -> tyres = onOff(arg, value);
                case "--tracks-dir" -> tracksDir = value;
                case "--weather" -> weather = value.toLowerCase();
                default -> Log.warn("ignoring unknown option %s", arg);
            }
        }
        // custom circuits (E-GAME-6) must be registered before the calendar names them
        for (String problem : Tracks.loadDirectory(java.nio.file.Path.of(tracksDir))) Log.warn("track file skipped: %s", problem);
        if (!List.of(WEATHER_DRY, WEATHER_WET, WEATHER_RANDOM).contains(weather)) throw new IllegalArgumentException("weather must be dry, wet or random");
        if (!mode.equals(MODE_RACE) && !mode.equals(MODE_ELIMINATION)) throw new IllegalArgumentException("mode must be race or elimination");
        if (laps < 0 || laps > 99) throw new IllegalArgumentException("laps must be 1..99 (0 = track default)");
        if (qualiSeconds < AUTO_QUALI || qualiSeconds > 600) throw new IllegalArgumentException("quali-seconds must be 0..600");
        return new ServerConfig(udpPort, tcpPort, parseCalendar(calendar, seed), laps, qualiSeconds, bots,
                conditioner, snapshotMode, seed, logDir, replayDir, sprint, mode, tyres, weather);
    }

    private static boolean onOff(String key, String value) {
        return switch (value.toLowerCase()) {
            case "on", "true", "1", "" -> true;
            case "off", "false", "0" -> false;
            default -> throw new IllegalArgumentException(key + " must be on or off");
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
        if (!Tracks.known(id)) throw new IllegalArgumentException("unknown track id " + id);
        return id;
    }

    public ServerConfig withPorts(int udp, int tcp) {
        return new ServerConfig(udp, tcp, calendar, laps, qualiSeconds, bots, conditioner, snapshotMode, seed, logDir,
                replayDir, sprint, mode, tyres, weather);
    }
}
