package party.client.games.hunt;

import com.badlogic.gdx.graphics.Color;
import party.client.games.GameRenderContext;
import party.client.games.IntroCard;
import party.client.games.StubView;
import party.client.services.Palette;
import party.common.game.MinigameId;
import party.common.game.hunt.HuntMap;

/** Shadow Hunt view (docs/games/50 §5). Skeleton: the maze walls, dimmed, behind the stub art. */
public final class HuntView extends StubView {
    private static final Color WALL = Color.valueOf("4FD1C5");
    private final Color tmp = new Color();

    public HuntView(GameRenderContext ctx, IntroCard card) {
        super(MinigameId.SHADOW_HUNT, ctx, card);
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        r.batch.setColor(tmp.set(Palette.BG_DEEP).mul(1, 1, 1, 0.8f));
        r.batch.draw(r.tex.white, 0, 20, HuntMap.WIDTH, HuntMap.HEIGHT);
        r.batch.setColor(tmp.set(WALL).mul(1, 1, 1, 0.35f));
        for (int[] w : HuntMap.WALLS) r.batch.draw(r.tex.white, w[0], w[1] + 20, w[2], w[3]);
        r.batch.setColor(Color.WHITE);
        super.drawWorld(r, alpha);
    }
}
