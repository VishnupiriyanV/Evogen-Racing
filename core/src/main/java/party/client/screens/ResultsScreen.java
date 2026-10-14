package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import java.util.ArrayList;
import java.util.List;
import party.client.MiniPartyGame;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.common.game.PlayerInfo;
import party.common.game.SessionCodec;

/** Placements and points of the game that just ended (docs/05 §8.7). */
public final class ResultsScreen extends BaseScreen {
    private static final float ROW_Y = 370, ROW_H = 80;
    private static final float ROWS_IN = 0.9f, ROW_SLIDE = 0.45f;
    private static final float FLY_DELAY = 1.8f, FLY = 0.6f, ROW_STAGGER = 0.15f;
    private static final float TOTAL_X = 860;

    private final List<SessionCodec.EndEntry> entries = new ArrayList<>();
    private final Color accent;
    private final String title;
    private final boolean[] landed;

    public ResultsScreen(MiniPartyGame game) {
        super(game);
        entries.addAll(game.model.lastResults);
        entries.sort((a, b) -> Integer.compare(a.placement(), b.placement()));
        accent = Palette.accent(game.model.currentGame);
        title = "RESULTS · " + (game.model.currentGame != null ? game.model.currentGame.displayName.toUpperCase() : "");
        for (SessionCodec.EndEntry e : entries) {
            if (e.id() == game.model.myId) game.audio.play(e.placement() == 1 ? Sfx.WIN : Sfx.LOSE);
        }
        landed = new boolean[entries.size()];
        game.banner.show("FINISH!", accent, 0.45f);
        game.particles.clear();
    }

    @Override
    protected void update(float delta) {
        game.particles.update(delta);
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        game.fonts.draw(b, FontStyle.TITLE_48, title, 480, 490, accent, Align.center);
        for (int i = 0; i < entries.size(); i++) {
            float t = MathUtils.clamp((time - ROWS_IN - i * ROW_STAGGER) / ROW_SLIDE, 0, 1);
            if (t <= 0) continue;
            float dx = (1 - Interpolation.swingOut.apply(t)) * 700;
            float hop = entries.get(i).placement() == 1 && time > FLY_DELAY + 0.8f
                    ? Math.abs(MathUtils.sin((time - FLY_DELAY) * 6)) * 10 : 0;
            drawRow(b, entries.get(i), ROW_Y - i * ROW_H + hop, i, dx);
        }
        game.particles.draw(b);
    }

    private void drawRow(Batch b, SessionCodec.EndEntry e, float y, int i, float dx) {
        b.getTransformMatrix().translate(dx, 0, 0);
        b.setTransformMatrix(b.getTransformMatrix());
        drawRowAt(b, e, y, i);
        b.getTransformMatrix().translate(-dx, 0, 0);
        b.setTransformMatrix(b.getTransformMatrix());
    }

    private void drawRowAt(Batch b, SessionCodec.EndEntry e, float y, int i) {
        PlayerInfo p = game.model.players.get(e.id());
        String name = p != null ? p.name() : "?";
        if (e.placement() == 1) {
            b.setColor(tmp().set(Palette.GOLD).mul(1, 1, 1, 0.18f + 0.06f * MathUtils.sin(time * 3)));
            b.draw(game.tex.glow, 120, y - 70, 720, 140);
        }
        b.setColor(Palette.medal(e.placement()));
        b.draw(game.tex.circle, 160 - 22, y - 22, 44, 44);
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, FontStyle.TITLE_32, String.valueOf(e.placement()), 160, y, e.placement() <= 3 ? Palette.BG_DEEP : Palette.TEXT);
        if (p != null) game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 230, y, 52, p.connected() ? 1f : 0.4f);
        game.fonts.draw(b, FontStyle.BODY_20, name, 274, y + 10, Palette.TEXT, Align.left);

        float t = MathUtils.clamp((time - FLY_DELAY - i * ROW_STAGGER) / FLY, 0, 1);
        int shownTotal = t >= 1 ? e.total() : e.total() - e.points();
        if (t >= 1 && e.points() > 0 && !landed[i]) {
            landed[i] = true;
            game.particles.sparkle(TOTAL_X - 20, y, 14);
            game.audio.play(Sfx.COIN, 0.6f, 1f + i * 0.08f);
        }
        if (e.points() > 0 && t < 1) {
            float x = MathUtils.lerp(560, TOTAL_X - 40, Interpolation.pow2In.apply(t));
            game.fonts.draw(b, FontStyle.TITLE_32, "+" + e.points(), x, y + 14, Palette.GOLD, Align.left);
        }
        game.fonts.draw(b, FontStyle.TITLE_32, String.valueOf(shownTotal), TOTAL_X, y + 14, Palette.TEXT, Align.right);
    }
}
