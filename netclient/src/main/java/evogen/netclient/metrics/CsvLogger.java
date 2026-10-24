package evogen.netclient.metrics;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import evogen.common.util.Log;

public final class CsvLogger {
    public static final String HEADER = "t_ms,tick,game,preset,transport,snapshot_mode,interp_delay_ms,"
            + "rtt_ms,rttvar_ms,jitter_ms,loss_out_pct,loss_in_pct,"
            + "bytes_in_s,bytes_out_s,pkts_in_s,pkts_out_s,resends,dupes,ooo,undecodable,"
            + "pred_err_px,max_corr_px,pending_inputs,snap_buffer,extrapolating,snapshot_bytes,prediction,"
            + "jump_near_px,jump_far_px";
    /** The last two (remote-car jump on a new sample, near / far) are written by the headless experiment bots only. */
    public static final int COLUMNS = 29;
    private static final int FLUSH_EVERY = 30;

    private BufferedWriter out;
    private Path path;
    private int rowsSinceFlush;
    private final StringBuilder line = new StringBuilder(256);

    public synchronized void start(Path file) throws IOException {
        stop();
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        out.write(HEADER);
        out.newLine();
        path = file;
        rowsSinceFlush = 0;
    }

    public synchronized boolean isCapturing() { return out != null; }
    public synchronized Path path() { return path; }

    public synchronized void row(Object... cells) {
        if (out == null) return;
        line.setLength(0);
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) line.append(',');
            if (cells[i] != null) line.append(cells[i]);
        }
        try {
            out.write(line.toString());
            out.newLine();
            if (++rowsSinceFlush >= FLUSH_EVERY) {
                out.flush();
                rowsSinceFlush = 0;
            }
        } catch (IOException e) {
            Log.error("csv write failed, stopping capture: %s", e.getMessage());
            stop();
        }
    }

    public synchronized void stop() {
        if (out == null) return;
        try {
            out.close();
        } catch (IOException e) {
            Log.warn("csv close failed: %s", e.getMessage());
        }
        out = null;
    }
}
