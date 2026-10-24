package evogen.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import java.util.ArrayList;
import java.util.List;
import evogen.client.EvogenGame;
import evogen.client.services.AssetPaths;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.client.services.Sfx;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;

public final class FinalScreen extends BaseScreen {
    private static final float BLOCK_W = 160, BASE_Y = 70;
    private static final float[] BLOCK_X = {400, 240, 560};
    private static final float[] BLOCK_H = {200, 140, 100};
    private static final float PODIUM_HELMET = 28;
    private static final float DROP = 0.6f, STAGGER = 0.25f, CONFETTI_SECONDS = 3f;

    private final List<SessionCodec.FinalEntry> entries = new ArrayList<>();
    private final float seconds;
    private float confettiTimer;
    private String title = "";
    private final PetStage pets;
    private static final int MAX = GameConstants.MAX_PLAYERS;
    private static final float REST_X = 744, REST_TOP = 330, REST_ROW = 20;
    private final float[] standX = new float[MAX], standY = new float[MAX], standHop = new float[MAX];
    private final int[] standSeat = new int[MAX];
    private float crownAt = -1;

    public FinalScreen(EvogenGame game) {
        super(game);
        java.util.Arrays.fill(standSeat, -1);
        entries.addAll(game.model.finalStandings);
        entries.sort((a, b) -> Integer.compare(a.finalPlace(), b.finalPlace()));
        seconds = game.model.phaseDurationTicks / (float) GameConstants.TICK_HZ;
        List<String> winners = new ArrayList<>();
        for (SessionCodec.FinalEntry e : entries) {
            if (e.finalPlace() == 1) winners.add(name(e.id()));
            if (e.id() == game.model.myId) game.audio.play(e.finalPlace() == 1 ? Sfx.WIN : Sfx.LOSE);
        }
        title = winners.size() == 1 ? winners.get(0).toUpperCase() + " IS CHAMPION!" : "SHARED TITLE!";
        game.particles.clear();
        pets = new PetStage(game);
    }

    private String name(int id) {
        PlayerInfo p = game.model.players.get(id);
        return p != null ? p.name() : "?";
    }

    @Override
    protected void update(float delta) {
        game.particles.update(delta);
        confettiTimer -= delta;
        if (time < CONFETTI_SECONDS && confettiTimer <= 0) {
            confettiTimer = 0.25f;
            game.particles.confetti(MathUtils.random(200f, 760f), 560, 14);
        }
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        game.fonts.draw(b, FontStyle.TITLE_64, title, 480, 500, Palette.GOLD, Align.center);
        for (int place = 1; place <= 3; place++) {
            float x = BLOCK_X[place - 1], h = BLOCK_H[place - 1];
            b.setColor(Palette.PANEL_LIGHT);
            game.tex.roundedPatch(12).draw(b, x, BASE_Y, BLOCK_W, h);
            b.setColor(Color.WHITE);
            game.fonts.drawCentered(b, FontStyle.TITLE_48, String.valueOf(place), x + BLOCK_W / 2, BASE_Y + h / 2, Palette.medal(place));
        }
        int[] onBlock = new int[4];
        int rest = 0;
        for (int i = 0; i < entries.size(); i++) {
            SessionCodec.FinalEntry e = entries.get(i);
            PlayerInfo p = game.model.players.get(e.id());
            if (p == null) continue;
            int place = e.finalPlace();
            if (place > 3) {
                float ry = REST_TOP - rest++ * REST_ROW;
                b.setColor(Palette.player(p.colorIdx()));
                b.draw(game.tex.circle, REST_X, ry - 12, 10, 10);
                b.setColor(Color.WHITE);
                game.fonts.draw(b, FontStyle.BODY_16, place + ". " + p.name() + "  " + e.total(), REST_X + 16, ry, Palette.TEXT_MUTED, Align.left);
                continue;
            }
            int slot = onBlock[place]++;
            float cx = BLOCK_X[place - 1] + BLOCK_W / 2 + slot * 50 - (slot > 0 ? 25 : 0);
            float top = BASE_Y + BLOCK_H[place - 1] + 52;
            float t = MathUtils.clamp((time - 0.3f - (3 - place) * STAGGER) / DROP, 0, 1);
            float y = MathUtils.lerp(600, top, Interpolation.bounceOut.apply(t));
            if (t >= 1) y += Math.abs(MathUtils.sin(time * 4 + i)) * 10;
            standX[i] = cx;
            standY[i] = BASE_Y + BLOCK_H[place - 1];
            standHop[i] = (y - top) / 70f;
            standSeat[i] = p.id();
            String label = p.name() + " · " + e.total();
            game.fonts.draw(b, FontStyle.BODY_16, label, cx, BASE_Y - 12, Palette.TEXT, Align.center);
            game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), cx - game.fonts.width(FontStyle.BODY_16, label) / 2 - PODIUM_HELMET, BASE_Y - 20, PODIUM_HELMET, 1f);
            if (place == 1 && t >= 1) crownAt = cx;
        }
        int left = (int) Math.ceil(Math.max(0, seconds - time));
        game.fonts.draw(b, FontStyle.BODY_16, "Back to the lobby in " + left, 480, 30, Palette.TEXT_MUTED, Align.center);
    }

    @Override
    protected void render3D(float delta) {
        pets.begin();
        for (int i = 0; i < entries.size(); i++) {
            if (standSeat[i] < 0) continue;
            PlayerInfo p = game.model.players.get(standSeat[i]);
            if (p == null) continue;
            pets.pet(p.id(), p.avatarIdx(), p.colorIdx(), standX[i], standY[i] - 6, 1.05f, standHop[i], PetStage.sway(time, i) * 0.5f);
        }
        pets.render();
    }

    @Override
    protected void drawOverlay(Batch b, float delta) {
        if (crownAt >= 0) {
            int winner = -1;
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).finalPlace() == 1 && standSeat[i] >= 0) winner = i;
            if (winner >= 0) drawCrown(b, crownAt, standY[winner] + 120 + Math.max(0, standHop[winner]) * 70);
        }
        game.particles.draw(b);
    }

    private void drawCrown(Batch b, float cx, float y) {
        if (game.assets.has(AssetPaths.CROWN)) {
            b.draw(game.assets.texture(AssetPaths.CROWN), cx - 28, y - 10, 56, 56);
            return;
        }
        b.setColor(Palette.GOLD);
        b.draw(game.tex.white, cx - 24, y, 48, 14);
        for (int i = -1; i <= 1; i++) b.draw(game.tex.badges[0], cx + i * 18 - 10, y + 8, 20, 22);
        b.setColor(Color.WHITE);
    }
}
