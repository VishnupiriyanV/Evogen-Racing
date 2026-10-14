package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import party.client.MiniPartyGame;
import party.client.games.IntroCard;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.common.game.GameConstants;

/** Rules card before each game (docs/05 §8.5). */
public final class IntroScreen extends BaseScreen {
    private static final float SLIDE = 0.5f;
    private static final float[] LINE_Y = {330, 290, 250};
    private static final float RING_X = 870, RING_Y = 80, RING_R = 40;
    private static final int RING_DOTS = 36;

    private final IntroCard card;
    private final float seconds;

    public IntroScreen(MiniPartyGame game) {
        super(game);
        card = game.minigames.card(game.model.currentGame);
        seconds = game.model.phaseDurationTicks / (float) GameConstants.TICK_HZ;
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        if (card == null) return;
        float tx = MathUtils.lerp(-400, 60, Interpolation.swingOut.apply(Math.min(1f, time / SLIDE)));
        game.fonts.draw(b, FontStyle.TITLE_64, card.title(), tx, 460, card.accent(), Align.left);

        for (int i = 0; i < card.lines().length; i++) {
            float a = MathUtils.clamp((time - 0.5f - i * 0.25f) / 0.3f, 0, 1);
            if (a <= 0) continue;
            b.setColor(tmp().set(card.accent()).mul(1, 1, 1, a));
            b.draw(game.tex.circle, 70, LINE_Y[i] - 18, 12, 12);
            b.setColor(Color.WHITE);
            game.fonts.draw(b, FontStyle.BODY_20, card.lines()[i], 96, LINE_Y[i], tmp().set(Palette.TEXT).mul(1, 1, 1, a), Align.left);
        }

        float x = 70;
        for (String[] control : card.controls()) {
            float keyW = Math.max(44, game.fonts.width(FontStyle.BODY_16, control[0]) + 24);
            b.setColor(Palette.PANEL_LIGHT);
            game.tex.roundedPatch(10).draw(b, x, 140, keyW, 44);
            b.setColor(Color.WHITE);
            game.fonts.drawCentered(b, FontStyle.BODY_16, control[0], x + keyW / 2, 162, Palette.TEXT);
            x += keyW + 10;
            game.fonts.draw(b, FontStyle.BODY_16, control[1], x, 170, Palette.TEXT_MUTED, Align.left);
            x += game.fonts.width(FontStyle.BODY_16, control[1]) + 30;
        }

        float left = Math.max(0, seconds - time);
        float k = seconds > 0 ? left / seconds : 0;
        for (int i = 0; i < RING_DOTS; i++) {
            float ang = MathUtils.PI / 2 - i * MathUtils.PI2 / RING_DOTS;
            b.setColor(i < k * RING_DOTS ? card.accent() : Palette.STROKE);
            b.draw(game.tex.circle, RING_X + MathUtils.cos(ang) * RING_R - 4, RING_Y + MathUtils.sin(ang) * RING_R - 4, 8, 8);
        }
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, FontStyle.TITLE_32, String.valueOf((int) Math.ceil(left)), RING_X, RING_Y, Palette.TEXT);
        game.fonts.draw(b, FontStyle.BODY_16, "Starting in", RING_X, RING_Y + RING_R + 30, Palette.TEXT_MUTED, Align.center);
    }
}
