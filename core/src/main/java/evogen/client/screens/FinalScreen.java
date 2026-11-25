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
import evogen.client.services.Sfx;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;

public final class FinalScreen extends BaseScreen {
    private static final float BLOCK_W = 160, BASE_Y = 70;
    private static final float[] BLOCK_X = {400, 240, 560};
    private static final float[] BLOCK_H = {200, 140, 100};
    private static final float PODIUM_HELMET = 28, PODIUM_CAR_SCALE = 0.85f, PODIUM_CAR_YAW = 205f;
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
        title = winners.size() == 1 ? winners.get(0).toUpperCase() + "  ·  CHAMPION" : "SHARED CHAMPIONSHIP";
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
            game.tex.roundedPatch(2).draw(b, x, BASE_Y, BLOCK_W, h);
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
            float y = MathUtils.lerp(600, top, Interpolation.pow3Out.apply(t));
            standX[i] = cx;
            standY[i] = BASE_Y + BLOCK_H[place - 1];
            standHop[i] = (y - top) / 70f;
            standSeat[i] = p.id();
            String label = p.name() + " · " + e.total();
            game.fonts.draw(b, FontStyle.BODY_16, label, cx, BASE_Y - 12, Palette.TEXT, Align.center);
            game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), cx - game.fonts.width(FontStyle.BODY_16, label) / 2 - PODIUM_HELMET, BASE_Y - 20, PODIUM_HELMET, 1f);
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
            // the cars, not mascots, take the podium. A car appears once its block's reveal has finished: PetStage
            // places cars on the floor plane, so a "drop" would slide the car backwards rather than lower it
            if (standHop[i] > 0) continue;
            pets.car(i, p.colorIdx(), standX[i], standY[i] - 6, PODIUM_CAR_SCALE, PODIUM_CAR_YAW + (i % 2 == 0 ? 0 : -50));
        }
        pets.render();
    }

    @Override
    protected void drawOverlay(Batch b, float delta) {
        game.particles.draw(b);
    }
}
