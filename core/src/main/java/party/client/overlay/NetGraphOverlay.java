package party.client.overlay;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.utils.Align;
import party.client.fx.TextureFactory;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;
import party.netclient.metrics.NetSnapshot;

/**
 * F3: RTT, loss and bandwidth sparklines plus counters (docs/05 §11). Pink border: this is a
 * diagnostic, not part of the game. Text is refreshed 4 times a second.
 */
public final class NetGraphOverlay {
    private static final float X = 10, Y = 10, W = 300, H = 196, ROW = 40;
    private static final float GRAPH_X = X + 150, GRAPH_W = 140;
    private static final float TEXT_REFRESH = 0.25f;
    private static final float RTT_MAX = 400f, LOSS_MAX = 30f;

    /** Extra lines a game can add (prediction, buffer...). */
    public interface Extra { boolean append(StringBuilder line1, StringBuilder line2); }

    private final StringBuilder rtt = new StringBuilder(), loss = new StringBuilder(), bw = new StringBuilder();
    private final StringBuilder c1 = new StringBuilder(), c2 = new StringBuilder(), c3 = new StringBuilder(), c4 = new StringBuilder();
    private final Color tmp = new Color();
    private float sinceText = TEXT_REFRESH;
    private Extra extra;

    public void setExtra(Extra extra) { this.extra = extra; }

    private String mode = "delta";

    public void setSnapshotMode(String mode) { this.mode = mode; }

    public void update(float delta, NetSnapshot s, String snapshotMode) {
        sinceText += delta;
        if (sinceText < TEXT_REFRESH) return;
        sinceText = 0;
        rtt.setLength(0);
        rtt.append("RTT ").append(Math.round(s.rttMs())).append(" ms ±").append(Math.round(s.rttVarMs()));
        loss.setLength(0);
        loss.append("LOSS in ").append(oneDecimal(s.lossInPct())).append(" % out ").append(oneDecimal(s.lossOutPct())).append(" %");
        bw.setLength(0);
        bw.append("BW in ").append(oneDecimal(s.bytesInPerSec() / 1000f)).append(" kB/s out ")
                .append(oneDecimal(s.bytesOutPerSec() / 1000f)).append(" kB/s · ")
                .append(Math.round(s.pktsInPerSec())).append('/').append(Math.round(s.pktsOutPerSec())).append(" pkt/s");
        c1.setLength(0);
        c1.append("resend ").append(s.resends()).append("  dup ").append(s.dupes()).append("  ooo ").append(s.outOfOrder());
        c2.setLength(0);
        c3.setLength(0);
        if (extra == null || !extra.append(c2, c3)) {
            c2.setLength(0);
            c3.setLength(0);
            c2.append("jitter ").append(oneDecimal(s.jitterMs())).append(" ms");
        }
        c4.setLength(0);
        c4.append("preset ").append(s.presetLabel()).append("  ").append(s.tcp() ? "TCP" : "UDP").append("  ").append(mode);
    }

    private static String oneDecimal(float v) {
        return String.valueOf(Math.round(v * 10) / 10f);
    }

    public void draw(Batch batch, ShapeRenderer shapes, Fonts fonts, TextureFactory tex, NetSnapshot s) {
        batch.begin();
        batch.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        batch.draw(tex.white, X, Y, W, H);
        batch.setColor(Palette.DIAGNOSTIC);
        batch.draw(tex.white, X, Y, W, 1);
        batch.draw(tex.white, X, Y + H - 1, W, 1);
        batch.draw(tex.white, X, Y, 1, H);
        batch.draw(tex.white, X + W - 1, Y, 1, H);
        batch.setColor(Color.WHITE);
        batch.end();

        Gdx.gl.glEnable(GL20.GL_BLEND);
        shapes.setProjectionMatrix(batch.getProjectionMatrix());
        shapes.begin(ShapeRenderer.ShapeType.Line);
        float top = Y + H;
        line(shapes, s.rttHistory(), top - ROW + 6, RTT_MAX, Palette.DIAGNOSTIC);
        line(shapes, s.lossInHistory(), top - 2 * ROW + 6, LOSS_MAX, Palette.DIAGNOSTIC);
        line(shapes, s.lossOutHistory(), top - 2 * ROW + 6, LOSS_MAX, Palette.TEXT_MUTED);
        float bwMax = Math.max(1000f, Math.max(max(s.bytesInHistory()), max(s.bytesOutHistory())) * 1.2f);
        line(shapes, s.bytesInHistory(), top - 3 * ROW + 6, bwMax, Palette.DIAGNOSTIC);
        line(shapes, s.bytesOutHistory(), top - 3 * ROW + 6, bwMax, Palette.TEXT_MUTED);
        shapes.end();

        batch.begin();
        fonts.draw(batch, FontStyle.MONO_14, rtt, X + 8, top - 10, Palette.TEXT, Align.left);
        fonts.draw(batch, FontStyle.MONO_14, loss, X + 8, top - ROW - 10, Palette.TEXT, Align.left);
        fonts.draw(batch, FontStyle.MONO_14, bw, X + 8, top - 2 * ROW - 10, Palette.TEXT, Align.left);
        float cy = top - 3 * ROW - 6;
        fonts.draw(batch, FontStyle.MONO_14, c1, X + 8, cy, Palette.TEXT_MUTED, Align.left);
        fonts.draw(batch, FontStyle.MONO_14, c2, X + 8, cy - 18, Palette.TEXT_MUTED, Align.left);
        fonts.draw(batch, FontStyle.MONO_14, c3, X + 8, cy - 36, Palette.TEXT_MUTED, Align.left);
        fonts.draw(batch, FontStyle.MONO_14, c4, X + 8, cy - 54, s.tcp() ? Palette.DANGER : Palette.TEXT_MUTED, Align.left);
        batch.end();
    }

    private static void line(ShapeRenderer shapes, float[] values, float y, float max, Color color) {
        if (values.length < 2) return;
        shapes.setColor(color);
        float h = ROW - 16;
        float step = GRAPH_W / 119f;
        float x = GRAPH_X + GRAPH_W - (values.length - 1) * step;
        for (int i = 1; i < values.length; i++) {
            float y0 = y + Math.min(1f, values[i - 1] / max) * h;
            float y1 = y + Math.min(1f, values[i] / max) * h;
            shapes.line(x + (i - 1) * step, y0, x + i * step, y1);
        }
    }

    private static float max(float[] v) {
        float m = 0;
        for (float f : v) m = Math.max(m, f);
        return m;
    }
}
