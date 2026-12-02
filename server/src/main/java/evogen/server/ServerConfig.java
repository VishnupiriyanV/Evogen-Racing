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
                           String replayDir, boolean sprint, String mode, int timeTrialMinutes, String ghostDir,
                           int dashboardPort, int snapshotBudget, boolean priority,
                           String weather, boolean damage, String timeOfDay, String length) {

    /**
     * --length: a share of a real Grand Prix distance (305 km), with the tyre rule (wear and a race pit lane): short 10 %
     * (no stop needed), medium 25 % (one stop), long 50 % (one or two). Empty: each track's own laps, no tyres.
     */
    public static final String LENGTH_SHORT = "short", LENGTH_MEDIUM = "medium", LENGTH_LONG = "long";
    private static final java.util.Map<String, Integer> LENGTH_PCT = java.util.Map.of(LENGTH_SHORT, 10, LENGTH_MEDIUM, 25, LENGTH_LONG, 50);

    public boolean tyres() { return LENGTH_PCT.containsKey(length); }

    /** This config with the damage rule on or off (the host's lobby switch). */
    public ServerConfig withDamage(boolean on) {
        return new ServerConfig(udpPort, tcpPort, calendar, laps, qualiSeconds, bots, conditioner, snapshotMode, seed, logDir,
                replayDir, sprint, mode, timeTrialMinutes, ghostDir, dashboardPort, snapshotBudget, priority,
                weather, on, timeOfDay, length);
    }

    /** This config with another race length ("" = the tracks' own laps). */
    public ServerConfig withLength(String newLength) {
        return new ServerConfig(udpPort, tcpPort, calendar, laps, qualiSeconds, bots, conditioner, snapshotMode, seed, logDir,
                replayDir, sprint, mode, timeTrialMinutes, ghostDir, dashboardPort, snapshotBudget, priority,
                weather, damage, timeOfDay, newLength);
    }

    /** Race laps for a track with a set length: the fewest whole laps covering the share of a Grand Prix, at least 2. */
    public int lapsFor(evogen.common.game.race.Track base) {
        Integer pct = LENGTH_PCT.get(length);
        if (pct == null) return laps > 0 ? laps : base.laps;
        long target = evogen.common.game.race.Tyres.GP_PX * pct / 100, lap = Math.max(1, base.lapPx());
        return (int) Math.max(2, Math.min(99, (target + lap - 1) / lap));
    }

    /** 0 = each track's own lap count; -1 qualifying seconds = sized to the track's lap length. */
    public static final int TRACK_LAPS = 0;
    public static final int AUTO_QUALI = -1;
    /** The real circuits. Neon Loop is out of the game; --calendar=neon still loads it for tests only. */
    public static final String DEFAULT_CALENDAR = "monza,spa,silverstone";
    /** Bytes per SNAPSHOT datagram (header included) that interest management aims for. */
    public static final int DEFAULT_SNAPSHOT_BUDGET = 400;
    public static final int MIN_SNAPSHOT_BUDGET = 64;
    /** Replays are off unless a folder is given; ServerMain defaults it to "replays" (tests write nothing). */
    public static final String NO_REPLAYS = "", DEFAULT_REPLAY_DIR = "replays";
    /** --mode=timetrial: one driver, qualifying only, ghost of the best lap. */
    public static final String MODE_TIME_TRIAL = "timetrial";
    public static final int DEFAULT_TT_MINUTES = 5, MAX_TT_MINUTES = 30;
    public static final String DEFAULT_GHOST_DIR = "ghosts";
    /** Web dashboard: off in parse (tests bind nothing); ServerMain defaults it to 47080. */
    public static final int NO_DASHBOARD = 0, DEFAULT_DASHBOARD_PORT = 47080;

    public boolean timeTrial() { return MODE_TIME_TRIAL.equals(mode); }

    /** Folder of custom {@code *.trk} circuits, relative to the working directory. */
    public static final String DEFAULT_TRACKS_DIR = "tracks";

    /** --weather values: always dry, always wet, or per track from the seed. */
    public static final String WEATHER_DRY = "dry", WEATHER_WET = "wet", WEATHER_RANDOM = "random";
    /** --weather=changing: the round starts dry and rain arrives during the race (common Forecast). */
    public static final String WEATHER_CHANGING = "changing";

    public boolean changingWeather() { return WEATHER_CHANGING.equals(weather); }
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

    /** --time values: the look on track. Purely visual; the simulation never sees it. */
    public static final String TIME_NIGHT = "night", TIME_DAY = "day", TIME_DUSK = "dusk", TIME_RANDOM = "random";
    private static final List<String> TIMES = List.of(TIME_NIGHT, TIME_DAY, TIME_DUSK, TIME_RANDOM);
    /** A different stream from the weather's, so rain and the time of day do not always fall together. */
    private static final long TIME_SEED_SALT = 0x5EEDDA7EL;

    /** The time of day (SessionCodec.NIGHT / DAY / DUSK) for a track: qualifying and the race of a round share it. */
    public int timeFor(int trackId) {
        return switch (timeOfDay) {
            case TIME_DAY -> evogen.common.game.SessionCodec.DAY;
            case TIME_DUSK -> evogen.common.game.SessionCodec.DUSK;
            case TIME_RANDOM -> new SplittableRandom((seed ^ TIME_SEED_SALT) * 37 + trackId).nextInt(3);
            default -> evogen.common.game.SessionCodec.NIGHT;
        };
    }

    /** --mode values: a normal race weekend, or elimination races. */
    public static final String MODE_RACE = "race", MODE_ELIMINATION = "elimination";

    public boolean elimination() { return MODE_ELIMINATION.equals(mode); }

    public static ServerConfig defaults() {
        return parse(new String[0]);
    }

    public static ServerConfig parse(String[] args) {
        int udpPort = Ports.UDP, tcpPort = Ports.TCP, laps = TRACK_LAPS, qualiSeconds = AUTO_QUALI, bots = 0;
        String length = "";
        String calendar = DEFAULT_CALENDAR;
        ConditionerProfile conditioner = ConditionerProfile.PERFECT;
        String snapshotMode = "delta", logDir = "logs", replayDir = NO_REPLAYS;
        boolean sprint = false;
        String mode = MODE_RACE, ghostDir = DEFAULT_GHOST_DIR;
        int ttMinutes = DEFAULT_TT_MINUTES, dashboardPort = NO_DASHBOARD;
        long seed = System.nanoTime();
        int snapshotBudget = DEFAULT_SNAPSHOT_BUDGET;
        boolean priority = true;
        String tracksDir = DEFAULT_TRACKS_DIR;
        String weather = WEATHER_DRY;
        boolean damage = false;
        String timeOfDay = TIME_NIGHT;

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
                case "--mode" -> mode = normaliseMode(value);
                case "--tt-minutes" -> ttMinutes = Integer.parseInt(value);
                case "--ghost-dir" -> ghostDir = value;
                case "--dashboard-port" -> dashboardPort = Integer.parseInt(value);
                case "--spectator-port" -> { } // read by ServerMain: browser spectator bridge
                case "--snapshot-budget" -> snapshotBudget = Integer.parseInt(value);
                case "--priority" -> priority = onOff(key, value);
                case "--tracks-dir" -> tracksDir = value;
                case "--weather" -> weather = value.toLowerCase();
                case "--time" -> timeOfDay = value.toLowerCase();
                case "--damage" -> damage = onOff(key, value);   // off unless asked for
                case "--length" -> length = value.toLowerCase();
                default -> Log.warn("ignoring unknown option %s", arg);
            }
        }
        // custom circuits must be registered before the calendar names them
        for (String problem : Tracks.loadDirectory(java.nio.file.Path.of(tracksDir))) Log.warn("track file skipped: %s", problem);
        if (!List.of(WEATHER_DRY, WEATHER_WET, WEATHER_RANDOM, WEATHER_CHANGING).contains(weather)) throw new IllegalArgumentException("weather must be dry, wet, random or changing");
        if (!TIMES.contains(timeOfDay)) throw new IllegalArgumentException("time must be night, day, dusk or random");
        if (!mode.equals(MODE_RACE) && !mode.equals(MODE_ELIMINATION) && !mode.equals(MODE_TIME_TRIAL)) {
            throw new IllegalArgumentException("mode must be race, elimination or timetrial");
        }
        if (ttMinutes < 1 || ttMinutes > MAX_TT_MINUTES) throw new IllegalArgumentException("tt-minutes must be 1..30");
        if (laps < 0 || laps > 99) throw new IllegalArgumentException("laps must be 1..99 (0 = track default)");
        if (!length.isEmpty() && !LENGTH_PCT.containsKey(length)) throw new IllegalArgumentException("length must be short, medium or long");
        if (qualiSeconds < AUTO_QUALI || qualiSeconds > 600) throw new IllegalArgumentException("quali-seconds must be 0..600");
        if (snapshotBudget < MIN_SNAPSHOT_BUDGET || snapshotBudget > 1200) {
            throw new IllegalArgumentException("snapshot-budget must be " + MIN_SNAPSHOT_BUDGET + "..1200 bytes");
        }
        return new ServerConfig(udpPort, tcpPort, parseCalendar(calendar, seed), laps, qualiSeconds, bots,
                conditioner, snapshotMode, seed, logDir, replayDir, sprint, mode, ttMinutes, ghostDir, dashboardPort,
                snapshotBudget, priority, weather, damage, timeOfDay, length);
    }

    /** "time-trial" and "TimeTrial" mean timetrial; "championship" is the normal race weekend. */
    private static String normaliseMode(String value) {
        String m = value.toLowerCase().replace("-", "").replace("_", "");
        return m.equals("championship") ? MODE_RACE : m;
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
            for (int i = Tracks.FIRST_CIRCUIT; i < Tracks.ALL.length; i++) all.add(i);
            return List.copyOf(all);
        }
        List<Integer> out = new ArrayList<>();
        for (String part : value.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            if (p.equalsIgnoreCase("random")) out.add(Tracks.FIRST_CIRCUIT + new SplittableRandom(seed).nextInt(Tracks.ALL.length - Tracks.FIRST_CIRCUIT));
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
                replayDir, sprint, mode, timeTrialMinutes, ghostDir, dashboardPort, snapshotBudget, priority,
                weather, damage, timeOfDay, length);
    }
}
