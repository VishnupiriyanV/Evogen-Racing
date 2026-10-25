package evogen.netclient.bot;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import evogen.common.game.GameConstants;
import evogen.common.game.race.RaceCodec;
import evogen.common.net.ConditionerProfile;
import evogen.common.util.Log;
import evogen.netclient.metrics.CsvLogger;
import evogen.netclient.metrics.NetSnapshot;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;

/**
 * Headless experiment runner (E-TOOL-2): an in-process server on free ports, N bots with one client-side
 * network preset, one race (no qualifying), and one CSV per bot with exactly the client's F7 columns.
 * Exit code 0 when every bot is back in the lobby, 1 on timeout or a bad option.
 */
public final class ExperimentMain {
    private static final long POLL_NS = GameConstants.TICK_NS;
    private static final long NS_PER_MS = 1_000_000L;
    private static final long NS_PER_S = 1_000_000_000L;
    private static final int DEFAULT_BOTS = 4, DEFAULT_LAPS = 1, DEFAULT_TIMEOUT_S = 170;
    private static final String HOST = "127.0.0.1";
    private static final int LOSS_DELAY_MS = 25, LOSS_JITTER_MS = 5, PERMILLE_PER_PCT = 10;
    /** Seeds differ per repetition (and per bot) so repetitions are independent but reproducible. */
    private static final long SEED_STRIDE = 7919L, BOT_SEED_STRIDE = 1000L;

    /** Every option of one run. */
    public record Options(int bots, ConditionerProfile preset, String snapshotMode, int laps, String track,
                          int redundancy, int rep, Path out, int timeoutS, List<String> serverExtra, String tag,
                          boolean adaptiveDelay, boolean contactPrediction, boolean timeDilation) {
        /** preset_mode_r3[_tag]_repK_botI — tools/plot.py groups by everything before _rep. */
        public String fileStem(int bot) {
            return preset.name() + "_" + snapshotMode + "_r" + redundancy + (tag.isEmpty() ? "" : "_" + tag)
                    + "_rep" + rep + "_bot" + bot;
        }
    }

    private ExperimentMain() {}

    public static void main(String[] args) {
        Options o;
        try {
            o = parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("ExperimentMain: " + e.getMessage());
            System.err.println("usage: --bots=N --preset=perfect|lan|wifi|bad --snapshot-mode=naive|quant|delta --laps=L"
                    + " [--loss=PCT instead of --preset]"
                    + " --track=monza --redundancy=3 --rep=K --out=DIR --timeout-s=170 [--tag=name] [--interp=fixed|adaptive] [--contact=on|off] [--dilation=on|off] [--server=--opt=value ...]");
            System.exit(1);
            return;
        }
        int code;
        try {
            code = run(o);
        } catch (IOException e) {
            Log.error("experiment failed: %s", e.getMessage());
            code = 1;
        }
        System.exit(code);
    }

    public static Options parse(String[] args) {
        int bots = DEFAULT_BOTS, laps = DEFAULT_LAPS, redundancy = RaceCodec.DEFAULT_INPUT_REDUNDANCY, rep = 1, timeoutS = DEFAULT_TIMEOUT_S;
        ConditionerProfile preset = ConditionerProfile.PERFECT;
        String mode = "delta", track = "monza", tag = "";
        boolean adaptive = false, contact = true, dilation = true;
        Path out = Path.of("reports", "experiments", LocalDate.now().toString());
        List<String> serverExtra = new ArrayList<>();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            String key = eq < 0 ? arg : arg.substring(0, eq), value = eq < 0 ? "" : arg.substring(eq + 1);
            switch (key) {
                case "--bots" -> bots = Integer.parseInt(value);
                case "--preset" -> preset = ConditionerProfile.byName(value);
                case "--loss" -> preset = lossProfile(Integer.parseInt(value));
                case "--snapshot-mode" -> mode = value;
                case "--laps" -> laps = Integer.parseInt(value);
                case "--track" -> track = value;
                case "--redundancy" -> redundancy = Integer.parseInt(value);
                case "--rep" -> rep = Integer.parseInt(value);
                case "--out" -> out = Path.of(value);
                case "--timeout-s" -> timeoutS = Integer.parseInt(value);
                case "--server" -> serverExtra.add(value);
                case "--tag" -> tag = value;
                case "--dilation" -> dilation = switch (value) {
                    case "on" -> true;
                    case "off" -> false;
                    default -> throw new IllegalArgumentException("dilation must be on or off");
                };
                case "--contact" -> contact = switch (value) {
                    case "on" -> true;
                    case "off" -> false;
                    default -> throw new IllegalArgumentException("contact must be on or off");
                };
                case "--interp" -> adaptive = switch (value) {
                    case "adaptive" -> true;
                    case "fixed" -> false;
                    default -> throw new IllegalArgumentException("interp must be fixed or adaptive");
                };
                default -> throw new IllegalArgumentException("unknown option " + arg);
            }
        }
        if (bots < 1 || bots > GameConstants.MAX_PLAYERS) throw new IllegalArgumentException("bots must be 1.." + GameConstants.MAX_PLAYERS);
        if (!mode.equals("naive") && !mode.equals("quant") && !mode.equals("delta")) {
            throw new IllegalArgumentException("snapshot-mode must be naive, quant or delta");
        }
        if (redundancy < 1 || redundancy > RaceCodec.MAX_INPUTS) {
            throw new IllegalArgumentException("redundancy must be 1.." + RaceCodec.MAX_INPUTS);
        }
        if (laps < 1 || timeoutS < 1) throw new IllegalArgumentException("laps and timeout-s must be positive");
        return new Options(bots, preset, mode, laps, track, redundancy, rep, out, timeoutS, List.copyOf(serverExtra), tag, adaptive, contact, dilation);
    }

    /** LAN-like delay (25 ms one way, 5 ms jitter) with the given loss in both directions, named loss<pct>. */
    static ConditionerProfile lossProfile(int pct) {
        if (pct < 0 || pct > 90) throw new IllegalArgumentException("loss must be 0..90 %");
        return new ConditionerProfile("loss" + pct, "25 ms / " + pct + " %", LOSS_DELAY_MS, LOSS_JITTER_MS,
                pct * PERMILLE_PER_PCT, 0, false);
    }

    public static int run(Options o) throws IOException {
        List<String> serverArgs = new ArrayList<>(List.of("--udp-port=0", "--tcp-port=0", "--quali-seconds=0",
                "--conditioner=perfect", "--calendar=" + o.track(), "--laps=" + o.laps(), "--snapshot-mode=" + o.snapshotMode(),
                "--seed=" + (SEED_STRIDE * o.rep() + o.preset().name().hashCode())));
        serverArgs.addAll(o.serverExtra());
        ServerMain.ServerHandle server = ServerMain.startInBackground(ServerConfig.parse(serverArgs.toArray(new String[0])));
        List<BotClient> bots = new ArrayList<>();
        List<CsvLogger> csvs = new ArrayList<>();
        long start = System.nanoTime();
        boolean done = false;
        try {
            for (int i = 0; i < o.bots(); i++) {
                CsvLogger csv = new CsvLogger();
                csv.start(o.out().resolve(o.fileStem(i) + ".csv"));
                csvs.add(csv);
                BotClient bot = new BotClient(HOST, server.tcpPort(), "Bot " + (i + 1), o.rep() * BOT_SEED_STRIDE + i);
                bot.setPreset(o.preset());
                bot.setInputRedundancy(o.redundancy());
                bot.setAdaptiveDelay(o.adaptiveDelay());
                bot.setContactPrediction(o.contactPrediction());
                bot.setTimeDilation(o.timeDilation());
                bot.start();
                bots.add(bot);
            }
            Log.info("experiment %s x%d bots, %s, %d lap(s) of %s, rep %d -> %s",
                    o.preset().name(), o.bots(), o.snapshotMode(), o.laps(), o.track(), o.rep(), o.out());
            long deadline = start + o.timeoutS() * NS_PER_S;
            long next = start;
            int tick = 0;
            while (System.nanoTime() < deadline) {
                long tMs = (System.nanoTime() - start) / NS_PER_MS;
                for (int i = 0; i < bots.size(); i++) writeRow(csvs.get(i), bots.get(i), o, tMs, tick);
                tick++;
                if (allDone(bots)) {
                    done = true;
                    break;
                }
                next += POLL_NS;
                long sleep = next - System.nanoTime();
                if (sleep > 0) LockSupport.parkNanos(sleep);
            }
        } finally {
            for (CsvLogger c : csvs) c.stop();
            for (BotClient b : bots) b.stop();
            server.stop();
        }
        double seconds = (System.nanoTime() - start) / (double) NS_PER_S;
        if (!done) {
            Log.error("experiment timed out after %.1f s", seconds);
            return 1;
        }
        Log.info("experiment finished in %.1f s, %d CSV files in %s", seconds, csvs.size(), o.out());
        return 0;
    }

    private static boolean allDone(List<BotClient> bots) {
        for (BotClient b : bots) if (b.sessionsCompleted() < 1) return false;
        return true;
    }

    /**
     * Same cells, same order, as EvogenGame.writeCsvRow (the snapshot mode column holds the server's mode),
     * plus the two bot-only jump columns at the end.
     */
    private static void writeRow(CsvLogger csv, BotClient bot, Options o, long tMs, int tick) {
        NetSnapshot s = bot.metrics();
        Object[] x = bot.csvExtras();
        csv.row(tMs, tick, bot.onTrackPart(), o.preset().name(), s.tcp() ? "tcp" : "udp", o.snapshotMode(),
                cell(x, 7),
                round1(s.rttMs()), round1(s.rttVarMs()), round1(s.jitterMs()), round1(s.lossOutPct()), round1(s.lossInPct()),
                Math.round(s.bytesInPerSec()), Math.round(s.bytesOutPerSec()),
                Math.round(s.pktsInPerSec()), Math.round(s.pktsOutPerSec()),
                s.resends(), s.dupes(), s.outOfOrder(),
                cell(x, 6), cell(x, 0), cell(x, 1), cell(x, 2), cell(x, 3), cell(x, 4), cell(x, 5),
                "on", cell(x, 8), cell(x, 9));
    }

    private static Object cell(Object[] extras, int i) {
        return extras != null ? extras[i] : null;
    }

    private static float round1(float v) {
        return Math.round(v * 10) / 10f;
    }
}
