package evogen.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.ReplaySim;
import evogen.server.games.InputAudit;

/**
 * Re-runs replays and compares the result with the classification the server logged into the file
 * (placement, finish tick, best lap, final car state hash per driver), then audits the inputs.
 * Usage: {@code ./gradlew :server:verifyReplay --args="replays/"} (files or folders).
 * Exit code 0 all good, 1 a classification does not match its inputs, 2 inputs flagged, 3 unreadable.
 */
public final class ReplayVerifier {
    public static final int OK = 0, MISMATCH = 1, FLAGGED = 2, UNREADABLE = 3;

    public record Report(List<String> mismatches, List<InputAudit.Flag> flags) {
        public boolean matches() { return mismatches.isEmpty(); }
    }

    private ReplayVerifier() {}

    public static Report verify(ReplayFile file) {
        ReplaySim sim = new ReplaySim(file);
        sim.runToEnd();
        List<String> mismatches = new ArrayList<>();
        ReplayFile.Result[] replayed = sim.results();
        if (file.results.length != replayed.length) {
            mismatches.add("logged " + file.results.length + " drivers, replay has " + replayed.length);
        }
        for (ReplayFile.Result r : replayed) {
            ReplayFile.Result logged = file.resultFor(r.id());
            if (logged == null) {
                mismatches.add("driver " + r.id() + " missing from the logged classification");
                continue;
            }
            compare(mismatches, r.id(), "placement", logged.placement(), r.placement());
            compare(mismatches, r.id(), "finish tick", logged.finishTick(), r.finishTick());
            compare(mismatches, r.id(), "best lap ticks", logged.bestLapTicks(), r.bestLapTicks());
            if (logged.hash() != r.hash()) {
                mismatches.add("driver " + r.id() + " final state hash: logged " + logged.hash() + ", replay " + r.hash());
            }
        }
        return new Report(mismatches, InputAudit.audit(file));
    }

    private static void compare(List<String> out, int id, String what, int logged, int replayed) {
        if (logged != replayed) out.add("driver " + id + " " + what + ": logged " + logged + ", replay " + replayed);
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.out.println("usage: ReplayVerifier <file.evr | folder>...");
            System.exit(UNREADABLE);
        }
        boolean mismatch = false, flagged = false, unreadable = false;
        for (Path p : expand(args)) {
            ReplayFile file;
            try {
                file = ReplayFile.read(ByteBuffer.wrap(Files.readAllBytes(p)));
            } catch (IOException | RuntimeException e) {
                System.out.println("UNREADABLE " + p + ": " + e.getMessage());
                unreadable = true;
                continue;
            }
            Report r = verify(file);
            String verdict = !r.matches() ? "MISMATCH" : r.flags().isEmpty() ? "OK" : "FLAGGED";
            System.out.printf("%-8s %s (%d drivers, %d ticks)%n", verdict, p.getFileName(), file.cars(), file.ticks);
            for (String m : r.mismatches()) System.out.println("    " + m);
            for (InputAudit.Flag f : r.flags()) {
                System.out.printf("    driver %d %s at tick %d: %s%n", f.playerId(), f.rule(), f.atTick(), f.detail());
            }
            mismatch |= !r.matches();
            flagged |= !r.flags().isEmpty();
        }
        System.exit(mismatch ? MISMATCH : unreadable ? UNREADABLE : flagged ? FLAGGED : OK);
    }

    private static List<Path> expand(String[] args) throws IOException {
        List<Path> out = new ArrayList<>();
        for (String a : args) {
            Path p = Path.of(a);
            if (Files.isDirectory(p)) {
                try (Stream<Path> s = Files.list(p)) {
                    s.filter(f -> f.toString().endsWith(ReplayFile.EXTENSION)).sorted().forEach(out::add);
                }
            } else {
                out.add(p);
            }
        }
        return out;
    }
}
