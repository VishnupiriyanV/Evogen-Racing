package party.client.games;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.netclient.ClientModel;

/** For games that aren't built yet: title, "coming soon", a progress ring and bobbing avatars. */
public class StubView implements ClientMinigame {
    private static final float STUB_SECONDS = 5f;
    private static final int RING_DOTS = 40;

    private final MinigameId id;
    private final GameRenderContext ctx;
    private final IntroCard card;
    private final Color tmp = new Color();
    private ClientModel model;
    private int[] seats = new int[0];
    private float time;
    private float countdown;

    public StubView(MinigameId id, GameRenderContext ctx, IntroCard card) {
        this.id = id;
        this.ctx = ctx;
        this.card = card;
    }

    @Override public MinigameId id() { return id; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        this.seats = seatPlayerIds;
        countdown = countdownTicks / (float) GameConstants.TICK_HZ;
    }

    @Override public void onMessage(int type, ByteBuffer body) {}
    @Override public void fixedTick() {}

    @Override
    public void update(float delta) {
        time += delta;
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        var b = r.batch;
        Color accent = card != null ? card.accent() : Palette.CTA;
        b.setColor(tmp.set(accent).mul(1, 1, 1, 0.12f));
        b.draw(r.tex.glow, 480 - 300, 300 - 300, 600, 600);
        b.setColor(Color.WHITE);
        if (r.assets.has(card.iconPath())) {
            b.setColor(accent);
            b.draw(r.assets.texture(card.iconPath()), 480 - 48, 330, 96, 96);
            b.setColor(Color.WHITE);
        } else {
            r.fonts.drawCentered(b, FontStyle.TITLE_96, id.displayName.substring(0, 1), 480, 380, accent);
        }
        r.fonts.draw(b, FontStyle.TITLE_48, id.displayName, 480, 300, accent, Align.center);
        r.fonts.draw(b, FontStyle.BODY_20, "Coming soon — this round awards random points", 480, 240, Palette.TEXT_MUTED, Align.center);

        float progress = Math.min(1f, Math.max(0, time - countdown) / STUB_SECONDS);
        for (int i = 0; i < RING_DOTS; i++) {
            float a = MathUtils.PI / 2 - i * MathUtils.PI2 / RING_DOTS;
            boolean lit = i < progress * RING_DOTS;
            b.setColor(lit ? accent : Palette.STROKE);
            b.draw(r.tex.circle, 480 + MathUtils.cos(a) * 34 - 4, 170 + MathUtils.sin(a) * 34 - 4, 8, 8);
        }
        b.setColor(Color.WHITE);

        float spacing = 130, x0 = 480 - (seats.length - 1) * spacing / 2;
        for (int i = 0; i < seats.length; i++) {
            PlayerInfo p = model.players.get(seats[i]);
            if (p == null) continue;
            float bob = MathUtils.sin(time * 3f + i * 1.3f) * 6;
            r.avatars.draw(b, p.avatarIdx(), p.colorIdx(), x0 + i * spacing, 80 + bob, 64, p.connected() ? 1f : 0.4f);
        }
    }

    @Override public void drawHud(GameRenderContext r) {}
    @Override public void drawDebug(GameRenderContext r) {}
    @Override public Actor buildUi(Skin skin) { return null; }
    @Override public void dispose() {}
}
