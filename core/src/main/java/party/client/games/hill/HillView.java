package party.client.games.hill;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.MathUtils;
import party.client.games.GameRenderContext;
import party.client.games.IntroCard;
import party.client.games.StubView;
import party.client.services.Palette;
import party.common.game.MinigameId;
import party.common.game.hill.ArenaSim;

/** King of the Hill view (docs/games/40 §5). Skeleton: the arena and a pulsing zone behind the stub art. */
public final class HillView extends StubView {
    private final Color tmp = new Color();
    private float t;

    public HillView(GameRenderContext ctx, IntroCard card) {
        super(MinigameId.KING_OF_THE_HILL, ctx, card);
    }

    @Override
    public void update(float delta) {
        t += delta;
        super.update(delta);
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        float ax = ArenaSim.ARENA_X, ay = ArenaSim.ARENA_Y, ar = ArenaSim.ARENA_RADIUS;
        r.batch.setColor(Palette.VIOLET);
        r.batch.draw(r.tex.circle, ax - ar - 6, ay - ar - 6, 2 * ar + 12, 2 * ar + 12);
        r.batch.setColor(tmp.set(Palette.BG_DEEP).mul(1, 1, 1, 0.95f));
        r.batch.draw(r.tex.circle, ax - ar, ay - ar, 2 * ar, 2 * ar);
        float zr = ArenaSim.ZONE_START_RADIUS * (0.9f + 0.1f * MathUtils.sin(t * 3));
        r.batch.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, 0.25f));
        r.batch.draw(r.tex.glow, ax - zr * 1.5f, ay - zr * 1.5f, zr * 3, zr * 3);
        r.batch.setColor(Color.WHITE);
        super.drawWorld(r, alpha);
    }
}
