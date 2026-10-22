package evogen.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import java.util.ArrayList;
import java.util.List;
import evogen.client.EvogenGame;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;

/** Championship table before each round, with the next circuit drawn on a card. */
public final class StandingsScreen extends BaseScreen {
    private static final float BAR_SECONDS = 0.8f, BAR_MAX = 300, BAR_MAX_COMPACT = 120;
    private static final float ROW_H = 70, FIRST_ROW_Y = 380, LIST_H = 340, COLUMN_W = 275, ONE_COLUMN_MAX = 5;
    private static final float CARD_X = 600, CARD_Y = 110, CARD_W = 330, CARD_H = 310;
    private static final float CARD_DELAY = 0.5f, CARD_FLIP = 0.4f;
    private static final float MAP_PAD = 26, MAP_TOP_GAP = 110, DOT = 5, DOT_SPACING = 6;

    private record Row(PlayerInfo player, int oldScore, int newScore, int delta) {}

    private final List<Row> rows = new ArrayList<>();
    private final int maxScore;
    private final Track next;

    public StandingsScreen(EvogenGame game) {
        super(game);
        var m = game.model;
        for (PlayerInfo p : m.players.values()) {
            int score = m.scores.getOrDefault(p.id(), 0);
            int delta = m.lastDelta.getOrDefault(p.id(), 0);
            rows.add(new Row(p, score - delta, score, delta));
        }
        rows.sort((a, b) -> Integer.compare(b.newScore, a.newScore));
        int max = 1;
        for (Row r : rows) max = Math.max(max, r.newScore);
        maxScore = max;
        next = m.nextTrackId >= 0 ? Tracks.byId(m.nextTrackId) : null;
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        var m = game.model;
        game.fonts.draw(b, FontStyle.TITLE_48, "ROUND " + m.round + " OF " + m.rounds, 40, 515, Palette.TEXT, Align.left);
        for (int i = 0; i < m.rounds; i++) {
            b.setColor(i < m.round - 1 ? Palette.NEON_CYAN : Palette.STROKE);
            b.draw(game.tex.circle, 40 + i * 22, 448, 14, 14);
        }
        b.setColor(Color.WHITE);
        game.fonts.draw(b, FontStyle.BODY_16, "DRIVERS' CHAMPIONSHIP", 40, 430, Palette.TEXT_MUTED, Align.left);

        float k = Interpolation.pow3Out.apply(MathUtils.clamp((time - 0.5f) / BAR_SECONDS, 0, 1));
        for (int i = 0; i < rows.size(); i++) {
            float t = MathUtils.clamp((time - i * 0.1f) / 0.45f, 0, 1);
            float dx = -(1 - Interpolation.swingOut.apply(t)) * 640;
            b.getTransformMatrix().translate(dx, 0, 0);
            b.setTransformMatrix(b.getTransformMatrix());
            int columns = rows.size() > ONE_COLUMN_MAX ? 2 : 1;
            int perColumn = (rows.size() + columns - 1) / columns;
            float rowH = Math.min(ROW_H, LIST_H / perColumn);
            float x = (i / perColumn) * COLUMN_W;
            drawRow(b, rows.get(i), i + 1, x, FIRST_ROW_Y - (i % perColumn) * rowH, rowH / ROW_H, columns == 1 ? BAR_MAX : BAR_MAX_COMPACT, k);
            b.getTransformMatrix().translate(-dx, 0, 0);
            b.setTransformMatrix(b.getTransformMatrix());
        }
        drawNextTrack(b);
        int left = (int) Math.ceil(Math.max(0, m.phaseDurationTicks / (float) GameConstants.TICK_HZ - time));
        game.fonts.draw(b, FontStyle.BODY_16, "Qualifying in " + left, CARD_X + CARD_W / 2, 70, Palette.TEXT_MUTED, Align.center);
    }

    private void drawRow(Batch b, Row r, int position, float x, float y, float scale, float barMax, float k) {
        PlayerInfo p = r.player;
        boolean compact = scale < 0.99f;
        game.fonts.drawCentered(b, compact ? FontStyle.BODY_16 : FontStyle.RACE_24, String.valueOf(position), x + 40, y,
                position == 1 ? Palette.GOLD : Palette.TEXT_MUTED);
        game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), x + 76, y, 52 * scale, p.connected() ? 1f : 0.4f);
        float textX = x + 76 + 30 * scale + 8;
        game.fonts.draw(b, compact ? FontStyle.BODY_16 : FontStyle.BODY_20, p.name(), textX, y + (compact ? 14 : 24), Palette.TEXT, Align.left);
        float score = r.oldScore + (r.newScore - r.oldScore) * k;
        float w = Math.max(6, barMax * score / maxScore);
        float barH = compact ? 8 : 16;
        b.setColor(Palette.player(p.colorIdx()));
        game.tex.roundedPatch(compact ? 4 : 7).draw(b, textX, y - (compact ? 10 : 20), w, barH);
        b.setColor(Color.WHITE);
        String total = Math.round(score) + (compact ? "" : " PTS");
        game.fonts.draw(b, FontStyle.BODY_16, total, textX + w + 8, y - (compact ? 1 : 6), Palette.TEXT, Align.left);
        if (r.delta > 0) {
            float a = Math.min(1f, Math.max(0, (time - 0.3f) / 0.4f));
            float chipX = textX + game.fonts.width(compact ? FontStyle.BODY_16 : FontStyle.BODY_20, p.name()) + 10;
            float chipW = compact ? 36 : 48, chipH = compact ? 18 : 24;
            b.setColor(tmp().set(Palette.GOLD).mul(1, 1, 1, a));
            game.tex.roundedPatch(compact ? 8 : 11).draw(b, chipX, y + (compact ? 4 : 2), chipW, chipH);
            b.setColor(Color.WHITE);
            game.fonts.drawCentered(b, FontStyle.BODY_16, "+" + r.delta, chipX + chipW / 2, y + (compact ? 13 : 14), tmp().set(Palette.BG_DEEP).mul(1, 1, 1, a));
        }
    }

    private void drawNextTrack(Batch b) {
        if (next == null) return;
        float t = (time - CARD_DELAY) / CARD_FLIP;
        if (t <= 0) return;
        float sx = Interpolation.swingOut.apply(Math.min(1f, t));
        float w = CARD_W * Math.max(0.01f, sx);
        float x = CARD_X + (CARD_W - w) / 2;
        game.fonts.draw(b, FontStyle.BODY_16, "NEXT ROUND", CARD_X + CARD_W / 2, CARD_Y + CARD_H + 26, Palette.TEXT_MUTED, Align.center);
        b.setColor(Palette.NEON_CYAN);
        game.tex.roundedPatch(18).draw(b, x - 3, CARD_Y - 3, w + 6, CARD_H + 6);
        b.setColor(Palette.PANEL);
        game.tex.roundedPatch(18).draw(b, x, CARD_Y, w, CARD_H);
        b.setColor(Color.WHITE);
        if (sx < 0.6f) return;
        float cx = CARD_X + CARD_W / 2;
        game.fonts.draw(b, FontStyle.RACE_24, next.name.toUpperCase(), cx, CARD_Y + 82, Palette.TEXT, Align.center);
        game.fonts.draw(b, FontStyle.BODY_16, "QUALIFYING  ·  RACE", cx, CARD_Y + 46, Palette.TEXT_MUTED, Align.center);
        drawOutline(b);
    }

    /** The centreline as a chain of dots, scaled into the card; a lit dot runs round it like a car. */
    private void drawOutline(Batch b) {
        float areaW = CARD_W - 2 * MAP_PAD, areaH = CARD_H - MAP_TOP_GAP - MAP_PAD;
        float scale = Math.min(areaW / next.worldW, areaH / next.worldH);
        float ox = CARD_X + (CARD_W - next.worldW * scale) / 2, oy = CARD_Y + MAP_TOP_GAP;
        int n = next.xs.length;
        float total = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            total += (float) Math.hypot(next.xs[j] - next.xs[i], next.ys[j] - next.ys[i]) * scale;
        }
        float runner = (time * 0.25f % 1f) * total, walked = 0;
        b.setColor(Palette.STROKE);
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = ox + next.xs[i] * scale, ay = oy + next.ys[i] * scale;
            float bx = ox + next.xs[j] * scale, by = oy + next.ys[j] * scale;
            float len = (float) Math.hypot(bx - ax, by - ay);
            int steps = Math.max(1, (int) (len / DOT_SPACING));
            for (int k = 0; k < steps; k++) {
                float f = k / (float) steps;
                boolean lit = Math.abs(walked + f * len - runner) < DOT_SPACING * 3;
                b.setColor(lit ? Palette.NEON_CYAN : Palette.STROKE);
                float size = lit ? DOT + 2 : DOT;
                b.draw(game.tex.circle, MathUtils.lerp(ax, bx, f) - size / 2, MathUtils.lerp(ay, by, f) - size / 2, size, size);
            }
            walked += len;
        }
        b.setColor(Palette.GOLD);
        b.draw(game.tex.white, ox + next.cpX[0] * scale - 1, oy + next.cpY[0] * scale - 6, 3, 12);
        b.setColor(Color.WHITE);
    }
}
