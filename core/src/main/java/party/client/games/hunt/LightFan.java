package party.client.games.hunt;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.VertexAttribute;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Renderable;
import com.badlogic.gdx.graphics.g3d.RenderableProvider;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.Pool;
import party.client.three.Scene3D;
import party.common.game.hunt.HuntMap;

/**
 * The hunter's flashlight on the floor: a fan of rays across the vision cone, each cut short where
 * it hits a wall, rebuilt every frame into one small mesh this class owns. Drawn additively, so it
 * reads as light on the dark ground and shows exactly the area the server's line-of-sight test uses.
 */
final class LightFan implements RenderableProvider, Disposable {
    static final int RAYS = 48;
    private static final int FLOATS = 6; // position + normal

    private final Mesh mesh;
    private final float[] verts = new float[(RAYS + 2) * FLOATS];
    private final Material material;
    private final BlendingAttribute blend;
    private boolean visible;

    LightFan(Color color, float opacity) {
        mesh = new Mesh(false, RAYS + 2, RAYS * 3, VertexAttribute.Position(), VertexAttribute.Normal());
        short[] idx = new short[RAYS * 3];
        for (int i = 0; i < RAYS; i++) {
            idx[i * 3] = 0;
            idx[i * 3 + 1] = (short) (i + 1);
            idx[i * 3 + 2] = (short) (i + 2);
        }
        mesh.setIndices(idx);
        blend = new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE, opacity);
        material = new Material(ColorAttribute.createDiffuse(color), ColorAttribute.createEmissive(color), blend,
                IntAttribute.createCullFace(GL20.GL_NONE), new DepthTestAttribute(GL20.GL_LEQUAL, false));
    }

    void setColor(Color c) {
        ((ColorAttribute) material.get(ColorAttribute.Diffuse)).color.set(c);
        ((ColorAttribute) material.get(ColorAttribute.Emissive)).color.set(c);
    }

    void setOpacity(float o) { blend.opacity = o; }

    void hide() { visible = false; }

    /** Rebuilds the fan from a sim position (px) and heading (radians), out to rangePx or the first wall. */
    void update(float simX, float simY, float headingRad, float halfConeRad, float rangePx, float height) {
        visible = true;
        put(0, simX, simY, height);
        for (int i = 0; i <= RAYS; i++) {
            float a = headingRad - halfConeRad + 2 * halfConeRad * i / RAYS;
            float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
            float d = Math.min(rangePx, castToWall(simX, simY, dx, dy));
            put(i + 1, simX + dx * d, simY + dy * d, height);
        }
        mesh.setVertices(verts);
    }

    private void put(int v, float sx, float sy, float h) {
        int o = v * FLOATS;
        verts[o] = sx * Scene3D.UNIT;
        verts[o + 1] = h;
        verts[o + 2] = -sy * Scene3D.UNIT;
        verts[o + 3] = 0;
        verts[o + 4] = 1;
        verts[o + 5] = 0;
    }

    /** Distance (px) along a unit ray to the nearest wall or map edge (slab test per rectangle). */
    static float castToWall(float ox, float oy, float dx, float dy) {
        float best = Float.MAX_VALUE;
        for (int[] w : HuntMap.WALLS) {
            float t = slab(ox, oy, dx, dy, w[0], w[1], w[0] + w[2], w[1] + w[3]);
            if (t >= 0 && t < best) best = t;
        }
        float edge = slabExit(ox, oy, dx, dy, 0, 0, HuntMap.WIDTH, HuntMap.HEIGHT);
        return Math.min(best, edge);
    }

    private static float slab(float ox, float oy, float dx, float dy, float x0, float y0, float x1, float y1) {
        float tmin = -Float.MAX_VALUE, tmax = Float.MAX_VALUE;
        if (Math.abs(dx) < 1e-6f) {
            if (ox < x0 || ox > x1) return -1;
        } else {
            float a = (x0 - ox) / dx, b = (x1 - ox) / dx;
            tmin = Math.max(tmin, Math.min(a, b));
            tmax = Math.min(tmax, Math.max(a, b));
        }
        if (Math.abs(dy) < 1e-6f) {
            if (oy < y0 || oy > y1) return -1;
        } else {
            float a = (y0 - oy) / dy, b = (y1 - oy) / dy;
            tmin = Math.max(tmin, Math.min(a, b));
            tmax = Math.min(tmax, Math.max(a, b));
        }
        if (tmax < Math.max(0, tmin)) return -1;
        return Math.max(0, tmin);
    }

    private static float slabExit(float ox, float oy, float dx, float dy, float x0, float y0, float x1, float y1) {
        float tx = dx > 1e-6f ? (x1 - ox) / dx : dx < -1e-6f ? (x0 - ox) / dx : Float.MAX_VALUE;
        float ty = dy > 1e-6f ? (y1 - oy) / dy : dy < -1e-6f ? (y0 - oy) / dy : Float.MAX_VALUE;
        return Math.max(0, Math.min(tx, ty));
    }

    @Override
    public void getRenderables(Array<Renderable> renderables, Pool<Renderable> pool) {
        if (!visible) return;
        Renderable r = pool.obtain();
        r.meshPart.set("fan", mesh, 0, RAYS * 3, GL20.GL_TRIANGLES);
        r.material = material;
        r.worldTransform.idt();
        r.bones = null;
        r.userData = null;
        r.shader = null;
        renderables.add(r);
    }

    @Override
    public void dispose() {
        mesh.dispose();
    }
}
