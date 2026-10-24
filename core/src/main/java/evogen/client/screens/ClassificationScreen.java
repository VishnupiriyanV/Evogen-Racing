package evogen.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import evogen.client.EvogenGame;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.client.services.Sfx;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.Scoring;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Tracks;

/** After qualifying: the starting grid with lap times. After the race: the result and the points. */
public final class ClassificationScreen extends BaseScreen {
    private static final float ROW_Y = 370, ROW_H = 80, LIST_H = 350;
    private static final float ROWS_IN = 0.9f, ROW_SLIDE = 0.45f;
    private static final float FLY_DELAY = 1.8f, FLY = 0.6f, ROW_STAGGER = 0.15f;
    private static final float LAP_X = 640, TOTAL_X = 860;
    private static final float FL_CHIP_W = 58, FL_CHIP_H = 22, FL_CHIP_W_COMPACT = 46, FL_CHIP_H_COMPACT = 16;
    private static final String FL_CHIP = "+1 FL";

    private final List<SessionCodec.ResultEntry> entries = new ArrayList<>();
    private final boolean race;
    private final String title, subtitle;
    private final boolean[] landed;
    private final int fastest;
    /** Who scored the fastest-lap point (same rule as the server), or -1. */
    private final int fastestLapPoint;
    private final float rowH, scale;
    private final boolean compact;

    public ClassificationScreen(EvogenGame game) {
        super(game);
        SessionCodec.PartEnd end = game.model.lastResults;
        if (end != null) entries.addAll(end.entries());
        entries.sort((a, b) -> Integer.compare(a.placement(), b.placement()));
        race = end == null || end.part() != WeekendPart.QUALIFYING.code;
        boolean sprint = end != null && end.part() == WeekendPart.SPRINT.code;
        String track = end != null ? Tracks.byId(end.trackId()).name.toUpperCase() : "";
        title = (sprint ? "SPRINT · " : race ? "RACE · " : "QUALIFYING · ") + track;
        subtitle = race ? "CLASSIFICATION" : "STARTING GRID";
        int best = SessionCodec.NO_LAP, who = -1;
        for (SessionCodec.ResultEntry e : entries) {
            if (e.bestLapTicks() < best) {
                best = e.bestLapTicks();
                who = e.id();
            }
            if (race && e.id() == game.model.myId) game.audio.play(e.placement() == 1 ? Sfx.WIN : Sfx.LOSE);
        }
        fastest = who;
        Map<Integer, Integer> places = new HashMap<>(), laps = new HashMap<>();
        for (SessionCodec.ResultEntry e : entries) {
            places.put(e.id(), e.placement());
            laps.put(e.id(), e.bestLapTicks());
        }
        fastestLapPoint = race && !sprint ? Scoring.fastestLapBonusHolder(places, laps) : -1;
        rowH = Math.min(ROW_H, LIST_H / Math.max(1, entries.size()));
        scale = rowH / ROW_H;
        compact = scale < 0.7f;
        landed = new boolean[entries.size()];
        game.banner.show(race ? "FINISH!" : "CHEQUERED FLAG", Palette.NEON_CYAN, 0.45f);
        game.particles.clear();
    }

    @Override
    protected void update(float delta) {
        game.particles.update(delta);
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        game.fonts.draw(b, FontStyle.TITLE_48, title, 480, 500, Palette.NEON_CYAN, Align.center);
        game.fonts.draw(b, FontStyle.BODY_16, subtitle, 480, 446, Palette.TEXT_MUTED, Align.center);
        game.fonts.draw(b, FontStyle.BODY_16, "BEST LAP", LAP_X, 420, Palette.TEXT_MUTED, Align.center);
        if (race) game.fonts.draw(b, FontStyle.BODY_16, "POINTS", TOTAL_X, 420, Palette.TEXT_MUTED, Align.right);
        for (int i = 0; i < entries.size(); i++) {
            float t = MathUtils.clamp((time - ROWS_IN - i * ROW_STAGGER) / ROW_SLIDE, 0, 1);
            if (t <= 0) continue;
            float dx = (1 - Interpolation.swingOut.apply(t)) * 700;
            float hop = race && entries.get(i).placement() == 1 && time > FLY_DELAY + 0.8f
                    ? Math.abs(MathUtils.sin((time - FLY_DELAY) * 6)) * 10 : 0;
            drawRow(b, entries.get(i), ROW_Y - i * rowH + hop * scale, i, dx);
        }
        game.particles.draw(b);
        int left = (int) Math.ceil(Math.max(0, game.model.phaseDurationTicks / (float) GameConstants.TICK_HZ - time));
        game.fonts.draw(b, FontStyle.BODY_16, (race ? "Next in " : "Lights out in ") + left, 480, 30, Palette.TEXT_MUTED, Align.center);
    }

    private void drawRow(Batch b, SessionCodec.ResultEntry e, float y, int i, float dx) {
        b.getTransformMatrix().translate(dx, 0, 0);
        b.setTransformMatrix(b.getTransformMatrix());
        drawRowAt(b, e, y, i);
        b.getTransformMatrix().translate(-dx, 0, 0);
        b.setTransformMatrix(b.getTransformMatrix());
    }

    private void drawRowAt(Batch b, SessionCodec.ResultEntry e, float y, int i) {
        PlayerInfo p = game.model.players.get(e.id());
        String name = p != null ? p.name() : "?";
        if (e.placement() == 1) {
            b.setColor(tmp().set(Palette.GOLD).mul(1, 1, 1, 0.18f + 0.06f * MathUtils.sin(time * 3)));
            b.draw(game.tex.glow, 120, y - 70 * scale, 720, 140 * scale);
        }
        float medal = 44 * Math.max(scale, 0.45f);
        b.setColor(race ? Palette.medal(e.placement()) : Palette.STROKE);
        b.draw(game.tex.circle, 160 - medal / 2, y - medal / 2, medal, medal);
        b.setColor(Color.WHITE);
        String pos = race ? String.valueOf(e.placement()) : "P" + e.placement();
        game.fonts.drawCentered(b, compact ? FontStyle.BODY_16 : FontStyle.TITLE_32, pos, 160, y,
                race && e.placement() <= 3 ? Palette.BG_DEEP : Palette.TEXT);
        if (p != null) game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 230, y, 52 * Math.max(scale, 0.4f), p.connected() ? 1f : 0.4f);
        game.fonts.draw(b, compact ? FontStyle.BODY_16 : FontStyle.BODY_20, name, 274, y + (compact ? 7 : 10), Palette.TEXT, Align.left);
        if (e.id() == fastestLapPoint) drawFastestLapChip(b, 274 + game.fonts.width(compact ? FontStyle.BODY_16 : FontStyle.BODY_20, name) + 10, y);

        boolean timed = e.bestLapTicks() != SessionCodec.NO_LAP;
        String lap = timed ? lapTime(e.bestLapTicks()) : "NO TIME";
        game.fonts.draw(b, FontStyle.MONO_14, lap, LAP_X, y + (compact ? 5 : 6), e.id() == fastest ? Palette.VIOLET : Palette.TEXT, Align.center);
        if (!race) return;

        float t = MathUtils.clamp((time - FLY_DELAY - i * ROW_STAGGER) / FLY, 0, 1);
        int shownTotal = t >= 1 ? e.total() : e.total() - e.points();
        if (t >= 1 && e.points() > 0 && !landed[i]) {
            landed[i] = true;
            game.particles.sparkle(TOTAL_X - 20, y, 14);
            game.audio.play(Sfx.COIN, 0.6f, 1f + i * 0.08f);
        }
        FontStyle big = compact ? FontStyle.BODY_16 : FontStyle.TITLE_32;
        float textY = y + (compact ? 7 : 14);
        if (e.points() > 0 && t < 1) {
            float x = MathUtils.lerp(LAP_X + 60, TOTAL_X - 40, Interpolation.pow2In.apply(t));
            game.fonts.draw(b, big, "+" + e.points(), x, textY, Palette.GOLD, Align.left);
        }
        game.fonts.draw(b, big, String.valueOf(shownTotal), TOTAL_X, textY, Palette.TEXT, Align.right);
    }

    private void drawFastestLapChip(Batch b, float x, float y) {
        float w = compact ? FL_CHIP_W_COMPACT : FL_CHIP_W, h = compact ? FL_CHIP_H_COMPACT : FL_CHIP_H;
        b.setColor(Palette.VIOLET);
        game.tex.roundedPatch(compact ? 7 : 10).draw(b, x, y - h / 2, w, h);
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, compact ? FontStyle.MONO_14 : FontStyle.BODY_16, FL_CHIP, x + w / 2, y, Palette.TEXT);
    }

    private static String lapTime(int ticks) {
        int ms = Math.round(ticks * 1000f / GameConstants.TICK_HZ);
        int min = ms / 60_000, sec = ms / 1000 % 60, milli = ms % 1000;
        return min + ":" + (sec < 10 ? "0" : "") + sec + "." + (milli < 100 ? "0" : "") + (milli < 10 ? "0" : "") + milli;
    }
}
