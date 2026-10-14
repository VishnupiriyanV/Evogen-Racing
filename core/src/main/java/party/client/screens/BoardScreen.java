package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import java.util.ArrayList;
import java.util.List;
import party.client.MiniPartyGame;
import party.client.games.IntroCard;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.common.game.PlayerInfo;

/** Scores so far and the next game (docs/05 §8.4). */
public final class BoardScreen extends BaseScreen {
    private static final float BAR_SECONDS = 0.8f, BAR_MAX = 300;
    private static final float ROW_H = 70, FIRST_ROW_Y = 380;
    private static final float CARD_X = 620, CARD_Y = 120, CARD_SIZE = 300;
    private static final float CARD_DELAY = 0.5f, CARD_FLIP = 0.4f;

    private record Row(PlayerInfo player, int oldScore, int newScore, int delta) {}

    private final List<Row> rows = new ArrayList<>();
    private final int maxScore;

    public BoardScreen(MiniPartyGame game) {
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
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        var m = game.model;
        game.fonts.draw(b, FontStyle.TITLE_48, "ROUND " + m.round + " OF " + m.rounds, 40, 515, Palette.TEXT, Align.left);
        for (int i = 0; i < m.rounds; i++) {
            b.setColor(i < m.round - 1 ? Palette.CTA : Palette.STROKE);
            b.draw(game.tex.circle, 40 + i * 22, 448, 14, 14);
        }
        b.setColor(Color.WHITE);

        float k = Interpolation.pow3Out.apply(MathUtils.clamp((time - 0.5f) / BAR_SECONDS, 0, 1));
        for (int i = 0; i < rows.size(); i++) {
            float t = MathUtils.clamp((time - i * 0.1f) / 0.45f, 0, 1);
            float dx = -(1 - Interpolation.swingOut.apply(t)) * 640;
            b.getTransformMatrix().translate(dx, 0, 0);
            b.setTransformMatrix(b.getTransformMatrix());
            drawRow(b, rows.get(i), FIRST_ROW_Y - i * ROW_H, k);
            if (i == 0 && rows.get(0).newScore > 0) drawCrown(b, 66, FIRST_ROW_Y + 26);
            b.getTransformMatrix().translate(-dx, 0, 0);
            b.setTransformMatrix(b.getTransformMatrix());
        }
        drawNextUp(b);
    }

    private void drawRow(Batch b, Row r, float y, float k) {
        PlayerInfo p = r.player;
        game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 66, y, 52, p.connected() ? 1f : 0.4f);
        // name above the avatar's centre line, bar just below it, so the pair sits level with the circle
        game.fonts.draw(b, FontStyle.BODY_20, p.name(), 104, y + 24, Palette.TEXT, Align.left);
        float score = r.oldScore + (r.newScore - r.oldScore) * k;
        float w = Math.max(8, BAR_MAX * score / maxScore);
        b.setColor(Palette.player(p.colorIdx()));
        game.tex.roundedPatch(7).draw(b, 104, y - 20, w, 16);
        b.setColor(Color.WHITE);
        String total = String.valueOf(Math.round(score));
        game.fonts.drawCentered(b, FontStyle.TITLE_32, total, 116 + w + game.fonts.width(FontStyle.TITLE_32, total) / 2, y - 12, Palette.TEXT);
        if (r.delta > 0) {
            float a = Math.min(1f, Math.max(0, (time - 0.3f) / 0.4f));
            float chipX = 104 + game.fonts.width(FontStyle.BODY_20, p.name()) + 12;
            b.setColor(tmp().set(Palette.GOLD).mul(1, 1, 1, a));
            game.tex.roundedPatch(11).draw(b, chipX, y + 2, 44, 24);
            b.setColor(Color.WHITE);
            game.fonts.drawCentered(b, FontStyle.BODY_16, "+" + r.delta, chipX + 22, y + 14, tmp().set(Palette.BG_DEEP).mul(1, 1, 1, a));
        }
    }

    private void drawCrown(Batch b, float x, float y) {
        float drop = Interpolation.bounceOut.apply(MathUtils.clamp((time - 1.3f) / 0.5f, 0, 1));
        if (drop <= 0) return;
        float cy = MathUtils.lerp(y + 80, y, drop) + MathUtils.sin(time * 3) * 2;
        b.setColor(Palette.GOLD);
        b.draw(game.tex.white, x - 14, cy, 28, 8);
        for (int i = -1; i <= 1; i++) b.draw(game.tex.badges[0], x + i * 10 - 6, cy + 4, 12, 13);
        b.setColor(Color.WHITE);
    }

    private void drawNextUp(Batch b) {
        if (game.model.nextGame == null) return;
        IntroCard card = game.minigames.card(game.model.nextGame);
        float t = (time - CARD_DELAY) / CARD_FLIP;
        if (t <= 0) return;
        float sx = Interpolation.swingOut.apply(Math.min(1f, t));
        // once flipped in, the card idles with a gentle sway
        if (t > 1) {
            float sway = MathUtils.sin(time * 2f) * 4;
            b.getTransformMatrix().translate(0, sway, 0);
            b.setTransformMatrix(b.getTransformMatrix());
            drawCard(b, card, sx);
            b.getTransformMatrix().translate(0, -sway, 0);
            b.setTransformMatrix(b.getTransformMatrix());
            return;
        }
        drawCard(b, card, sx);
    }

    private void drawCard(Batch b, IntroCard card, float sx) {
        float w = CARD_SIZE * Math.max(0.01f, sx);
        float x = CARD_X + (CARD_SIZE - w) / 2;
        game.fonts.draw(b, FontStyle.BODY_16, "NEXT UP", CARD_X + CARD_SIZE / 2, CARD_Y + CARD_SIZE + 26, Palette.TEXT_MUTED, Align.center);
        b.setColor(card.accent());
        game.tex.roundedPatch(18).draw(b, x - 3, CARD_Y - 3, w + 6, CARD_SIZE + 6);
        b.setColor(Palette.PANEL);
        game.tex.roundedPatch(18).draw(b, x, CARD_Y, w, CARD_SIZE);
        b.setColor(Color.WHITE);
        if (sx < 0.6f) return;
        float cx = CARD_X + CARD_SIZE / 2;
        if (game.assets.has(card.iconPath())) {
            b.setColor(card.accent());
            b.draw(game.assets.texture(card.iconPath()), cx - 56, CARD_Y + 150, 112, 112);
            b.setColor(Color.WHITE);
        }
        else game.fonts.drawCentered(b, FontStyle.TITLE_96, card.title().substring(0, 1), cx, CARD_Y + 205, card.accent());
        game.fonts.draw(b, FontStyle.TITLE_32, card.title(), cx, CARD_Y + 120, Palette.TEXT, Align.center);
        game.fonts.draw(b, FontStyle.BODY_16, card.teaser(), cx, CARD_Y + 66, Palette.TEXT_MUTED, Align.center);
    }
}
