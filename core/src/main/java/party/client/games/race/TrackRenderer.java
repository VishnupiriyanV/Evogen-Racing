package party.client.games.race;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Disposable;
import party.client.services.Palette;
import party.common.game.race.Track;

/**
 * Draws the Neon Loop once into a FrameBuffer (docs/games/30 §8, layer 1): cyan glow, asphalt,
 * centre dashes, chequered finish line and checkpoint posts. Each frame then costs one quad.
 */
public final class TrackRenderer implements Disposable {
    private static final int MAX_FBO = 4096;
    private static final Color ASPHALT = Color.valueOf("191628");
    private static final float DASH = 10, GAP = 14;
    private static final int CHECKER = 8;

    private final Track track;
    private final float W, H;
    private FrameBuffer fbo;
    private TextureRegion region;

    public TrackRenderer(Track track) {
        this.track = track;
        this.W = track.worldW;
        this.H = track.worldH;
    }

    public TextureRegion region() { return region; }

    /** Builds the cached image. Render thread, with no batch or shape renderer begun. */
    public void build(ShapeRenderer shapes) {
        // twice the world size for crisp edges, as long as the GPU allows it
        float scale = Math.min(2f, MAX_FBO / Math.max(W, H));
        fbo = new FrameBuffer(Pixmap.Format.RGBA8888, (int) (W * scale), (int) (H * scale), false);
        fbo.getColorBufferTexture().setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        OrthographicCamera cam = new OrthographicCamera(W, H);
        cam.position.set(W / 2, H / 2, 0);
        cam.update();
        fbo.begin();
        Gdx.gl.glClearColor(0, 0, 0, 0);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        shapes.setProjectionMatrix(cam.combined);
        Gdx.gl.glEnable(GL20.GL_BLEND);
        int road = track.halfWidth * 2;

        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        polyline(shapes, road + 28, new Color(Palette.NEON_CYAN).mul(1, 1, 1, 0.06f));
        polyline(shapes, road + 14, new Color(Palette.NEON_CYAN).mul(1, 1, 1, 0.12f));
        polyline(shapes, road + 5, new Color(Palette.NEON_CYAN).mul(1, 1, 1, 0.9f));
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        polyline(shapes, road, ASPHALT);
        dashes(shapes);
        finishLine(shapes);
        checkpoints(shapes);
        fbo.end();
        region = new TextureRegion(fbo.getColorBufferTexture());
        region.flip(false, true);
    }

    private void polyline(ShapeRenderer shapes, float width, Color c) {
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        shapes.setColor(c);
        int n = track.xs.length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            shapes.rectLine(track.xs[i], track.ys[i], track.xs[j], track.ys[j], width);
            shapes.circle(track.xs[i], track.ys[i], width / 2, 32);
        }
        shapes.end();
    }

    private void dashes(ShapeRenderer shapes) {
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        shapes.setColor(1, 1, 1, 0.12f);
        int n = track.xs.length;
        float carry = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = track.xs[i], ay = track.ys[i], bx = track.xs[j], by = track.ys[j];
            float len = (float) Math.hypot(bx - ax, by - ay);
            float dx = (bx - ax) / len, dy = (by - ay) / len;
            for (float d = carry; d < len; d += DASH + GAP) {
                float e = Math.min(len, d + DASH);
                shapes.rectLine(ax + dx * d, ay + dy * d, ax + dx * e, ay + dy * e, 2);
            }
            carry = ((carry - len) % (DASH + GAP) + (DASH + GAP)) % (DASH + GAP);
        }
        shapes.end();
    }

    /** A chequered strip across the road at checkpoint 0, square to the road direction there. */
    private void finishLine(ShapeRenderer shapes) {
        int cx = track.cpX[0], cy = track.cpY[0];
        float angle = roadAngleAt(cx, cy);
        float hw = track.halfWidth;
        float ux = MathUtils.cos(angle), uy = MathUtils.sin(angle);   // along the road
        float vx = -uy, vy = ux;                                       // across the road
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        int squares = (int) (2 * hw / CHECKER);
        for (int row = 0; row < 2; row++) {
            for (int i = 0; i < squares; i++) {
                shapes.setColor((i + row) % 2 == 0 ? Color.WHITE : Color.BLACK);
                float along = (row - 1) * CHECKER, across = -hw + i * CHECKER;
                float x = cx + ux * along + vx * across, y = cy + uy * along + vy * across;
                shapes.rect(x, y, 0, 0, CHECKER, CHECKER, 1, 1, angle * MathUtils.radiansToDegrees);
            }
        }
        shapes.end();
    }

    /** Direction (radians) of the centreline segment nearest to a point. */
    private float roadAngleAt(int px, int py) {
        int n = track.xs.length, best = 0;
        long bestD = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            long d = Track.distSqToSegment(px, py, track.xs[i], track.ys[i], track.xs[j], track.ys[j]);
            if (d < bestD) { bestD = d; best = i; }
        }
        int j = (best + 1) % n;
        return MathUtils.atan2(track.ys[j] - track.ys[best], track.xs[j] - track.xs[best]);
    }

    private void checkpoints(ShapeRenderer shapes) {
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        for (int i = 1; i < track.checkpointCount(); i++) {
            shapes.setColor(Palette.VIOLET);
            float across = roadAngleAt(track.cpX[i], track.cpY[i]) + MathUtils.PI / 2;
            for (int k = -1; k <= 1; k += 2) {
                shapes.circle(track.cpX[i] + MathUtils.cos(across) * k * track.halfWidth,
                        track.cpY[i] + MathUtils.sin(across) * k * track.halfWidth, 5, 12);
            }
        }
        shapes.end();
    }

    public void draw(Batch batch) {
        if (region != null) batch.draw(region, 0, 0, W, H);
    }

    @Override
    public void dispose() {
        if (fbo != null) fbo.dispose();
    }
}
