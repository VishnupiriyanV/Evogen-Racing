package evogen.common.util;

import java.io.IOException;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public final class Log {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static Writer file;

    private Log() {}

    public static void info(String fmt, Object... args) {
        write(System.out, "INF", fmt, args);
    }

    public static void warn(String fmt, Object... args) {
        write(System.out, "WRN", fmt, args);
    }

    private static final java.util.concurrent.atomic.AtomicLong ERRORS = new java.util.concurrent.atomic.AtomicLong();

    /** Errors logged since start (E-TOOL-3 soak check). */
    public static long errorCount() { return ERRORS.get(); }

    public static void error(String fmt, Object... args) {
        ERRORS.incrementAndGet();
        write(System.err, "ERR", fmt, args);
    }

    public static synchronized void toFile(Path path) {
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            closeFile();
            file = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            error("cannot open log file %s: %s", path, e.getMessage());
        }
    }

    private static synchronized void write(PrintStream out, String level, String fmt, Object... args) {
        String msg = args.length == 0 ? fmt : String.format(fmt, args);
        String line = "[" + LocalTime.now().format(TIME) + "][" + Thread.currentThread().getName()
                + "][" + level + "] " + msg;
        out.println(line);
        if (file != null) {
            appendToFile(line);
        }
    }

    private static void appendToFile(String line) {
        try {
            file.write(line);
            file.write(System.lineSeparator());
            file.flush();
        } catch (IOException e) {
            file = null;
            System.err.println("log file write failed, disabling: " + e.getMessage());
        }
    }

    private static void closeFile() {
        if (file == null) {
            return;
        }
        try {
            file.close();
        } catch (IOException ignored) {
        }
        file = null;
    }
}
