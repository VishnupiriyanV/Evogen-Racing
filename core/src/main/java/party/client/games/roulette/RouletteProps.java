package party.client.games.roulette;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;
import party.client.three.Models;
import party.common.game.roulette.RouletteRules;

/**
 * Procedural props for Buckshot Roulette: the shotgun, shells, the five items, table and lamp.
 * Each prop is a {@link Rig}: a few cached primitive models, each with its own local transform,
 * placed together by one world matrix. No model files are needed.
 */
final class RouletteProps {
    static final Color STEEL = Color.valueOf("2B2E36"), STEEL_HI = Color.valueOf("5A6070");
    static final Color WOOD = Color.valueOf("5C3A22"), WOOD_DARK = Color.valueOf("3A2416");
    static final Color LIVE = Color.valueOf("D0302A"), BLANK = Color.valueOf("2F62D0");
    static final Color HIDDEN = Color.valueOf("2A2A30");
    static final Color BRASS = Color.valueOf("C9A043"), SILVER = Color.valueOf("B8BEC8");
    static final Color FELT = Color.valueOf("1C3A2C"), TABLE_WOOD = Color.valueOf("2E1D14");
    static final Color FLOOR = Color.valueOf("141010"), WALL = Color.valueOf("1C1512");
    static final Color LAMP = Color.valueOf("FFD9A0");

    /** Muzzle position in gun space for the full and the sawed-off barrel. */
    static final float MUZZLE_X = 1.42f, MUZZLE_X_SAWED = 0.86f, MUZZLE_Y = 0.05f;
    static final float SHELL_H = 0.34f;

    /** A prop made of parts: instance i is drawn at world * local[i]. */
    static final class Rig {
        final Array<ModelInstance> parts = new Array<>();
        final Array<Matrix4> locals = new Array<>();

        Rig add(Model m, float x, float y, float z) {
            return add(m, new Matrix4().setToTranslation(x, y, z));
        }

        Rig add(Model m, Matrix4 local) {
            parts.add(new ModelInstance(m));
            locals.add(local);
            return this;
        }

        void place(Matrix4 world) {
            for (int i = 0; i < parts.size; i++) parts.get(i).transform.set(world).mul(locals.get(i));
        }

        void addTo(Array<ModelInstance> out) {
            out.addAll(parts);
        }

        /** Recolours every part's diffuse (the instance owns copies of its materials). */
        void tint(Color c) {
            for (ModelInstance p : parts) Models.tint(p, c);
        }
    }

    private final Models models;

    RouletteProps(Models models) {
        this.models = models;
    }

    private static Material plain(Color c) { return Models.plain(c); }

    /** A cylinder lying along x. */
    private static Matrix4 alongX(float x, float y, float z) {
        return new Matrix4().setToTranslation(x, y, z).rotate(Vector3.Z, 90);
    }

    // =====================================================================================
    // Shotgun (barrel along +x, origin at the receiver)
    // =====================================================================================

    /** Parts 0 and 1 are the barrels, 2 the rib: the saw shortens exactly those. */
    Rig shotgun() {
        Rig r = new Rig();
        Model barrel = models.cylinder("bs-barrel", 0.11f, 1.3f, 0.11f, 16, plain(STEEL));
        r.add(barrel, alongX(0.75f, 0.05f, 0.058f));
        r.add(barrel, alongX(0.75f, 0.05f, -0.058f));
        r.add(models.box("bs-rib", 1.3f, 0.03f, 0.05f, plain(STEEL_HI)), 0.75f, 0.115f, 0);
        r.add(models.box("bs-receiver", 0.5f, 0.2f, 0.17f, plain(STEEL)), -0.05f, 0, 0);
        r.add(models.box("bs-forend", 0.55f, 0.11f, 0.16f, plain(WOOD)), 0.55f, -0.06f, 0);
        r.add(models.box("bs-guard", 0.2f, 0.05f, 0.04f, plain(STEEL_HI)), -0.05f, -0.14f, 0);
        r.add(models.box("bs-stock", 0.8f, 0.17f, 0.13f, plain(WOOD)),
                new Matrix4().setToTranslation(-0.66f, -0.07f, 0).rotate(Vector3.Z, 8));
        r.add(models.box("bs-butt", 0.06f, 0.23f, 0.14f, plain(WOOD_DARK)),
                new Matrix4().setToTranslation(-1.07f, -0.13f, 0).rotate(Vector3.Z, 8));
        r.add(models.sphere("bs-bead", 0.04f, 8, Models.glow(BRASS)), MUZZLE_X - 0.04f, 0.14f, 0);
        return r;
    }

    /** Sawed-off: barrels and rib shortened, the bead moved back. */
    static void setSawed(Rig gun, boolean sawed) {
        float len = sawed ? 0.74f : 1.3f, cx = sawed ? 0.47f : 0.75f;
        gun.locals.get(0).setToTranslation(cx, 0.05f, 0.058f).rotate(Vector3.Z, 90).scale(1, len / 1.3f, 1);
        gun.locals.get(1).setToTranslation(cx, 0.05f, -0.058f).rotate(Vector3.Z, 90).scale(1, len / 1.3f, 1);
        gun.locals.get(2).setToTranslation(cx, 0.115f, 0).scale(len / 1.3f, 1, 1);
        gun.locals.get(gun.locals.size - 1).setToTranslation((sawed ? MUZZLE_X_SAWED : MUZZLE_X) - 0.04f, 0.14f, 0);
    }

    Rig muzzleFlash() {
        Rig r = new Rig();
        r.add(models.sphere("bs-flash", 0.5f, 12, Models.translucent(Color.valueOf("FFD27A"), 0.85f)), 0, 0, 0);
        r.add(models.cone("bs-flash-cone", 0.35f, 0.9f, 0.35f, 12, Models.translucent(Color.valueOf("FFF2C0"), 0.7f)),
                new Matrix4().setToTranslation(0.4f, 0, 0).rotate(Vector3.Z, -90));
        return r;
    }

    // =====================================================================================
    // Shells (standing, origin at the centre)
    // =====================================================================================

    /** Part 0 is the coloured hull (recoloured per instance). */
    Rig shell(Color hull) {
        Rig r = new Rig();
        r.add(models.cylinder("bs-shell", 0.13f, SHELL_H - 0.07f, 0.13f, 14, plain(Color.WHITE)), 0, 0.035f, 0);
        r.add(models.cylinder("bs-shell-base", 0.137f, 0.07f, 0.137f, 14, plain(BRASS)), 0, -SHELL_H / 2 + 0.035f, 0);
        Models.tint(r.parts.get(0), hull);
        return r;
    }

    static void tintHull(Rig shell, Color c) {
        ColorAttribute d = (ColorAttribute) shell.parts.get(0).materials.get(0).get(ColorAttribute.Diffuse);
        if (d != null) d.color.set(c);
    }

    // =====================================================================================
    // Items (lying on the table, origin on the table top)
    // =====================================================================================

    Rig item(int item) {
        Rig r = new Rig();
        switch (item) {
            case RouletteRules.ITEM_MAGNIFIER -> {
                r.add(models.box("bs-mag-handle", 0.24f, 0.05f, 0.06f, plain(WOOD)), -0.22f, 0.03f, 0);
                r.add(models.cylinder("bs-mag-rim", 0.32f, 0.04f, 0.32f, 20, plain(BRASS)), 0.06f, 0.02f, 0);
                r.add(models.cylinder("bs-mag-lens", 0.26f, 0.05f, 0.26f, 20,
                        Models.translucent(Color.valueOf("9FE6FF"), 0.55f)), 0.06f, 0.03f, 0);
            }
            case RouletteRules.ITEM_MEDKIT -> {
                // a little first-aid kit: white case, red cross on the lid, grey handle
                r.add(models.box("bs-med-case", 0.28f, 0.12f, 0.2f, plain(Color.valueOf("EDEDED"))), 0, 0.06f, 0);
                r.add(models.box("bs-med-cross-a", 0.16f, 0.005f, 0.05f, plain(Color.valueOf("D62828"))), 0, 0.123f, 0);
                r.add(models.box("bs-med-cross-b", 0.05f, 0.005f, 0.16f, plain(Color.valueOf("D62828"))), 0, 0.123f, 0);
                r.add(models.box("bs-med-handle", 0.12f, 0.03f, 0.03f, plain(Color.valueOf("777A80"))), 0, 0.14f, -0.06f);
            }
            case RouletteRules.ITEM_EJECTOR -> {
                // a shell ejector: brass lever on a steel block, with a spent shell beside it
                r.add(models.box("bs-ej-block", 0.18f, 0.08f, 0.14f, plain(STEEL_HI)), 0, 0.04f, 0);
                r.add(models.box("bs-ej-lever", 0.04f, 0.2f, 0.04f, plain(BRASS)),
                        new Matrix4().setToTranslation(0.04f, 0.15f, 0).rotate(Vector3.Z, -25));
                r.add(models.cylinder("bs-ej-shell", 0.07f, 0.16f, 0.07f, 12, plain(Color.valueOf("B3261E"))),
                        new Matrix4().setToTranslation(-0.16f, 0.035f, 0.04f).rotate(Vector3.Z, 90));
                r.add(models.cylinder("bs-ej-cap", 0.072f, 0.04f, 0.072f, 12, plain(BRASS)),
                        new Matrix4().setToTranslation(-0.23f, 0.035f, 0.04f).rotate(Vector3.Z, 90));
            }
            case RouletteRules.ITEM_SAW -> {
                r.add(models.box("bs-saw-blade", 0.44f, 0.015f, 0.13f, plain(SILVER)), 0.08f, 0.01f, 0);
                r.add(models.box("bs-saw-teeth", 0.44f, 0.017f, 0.02f, plain(STEEL_HI)), 0.08f, 0.01f, 0.07f);
                r.add(models.box("bs-saw-handle", 0.14f, 0.05f, 0.17f, plain(Color.valueOf("8C2F1B"))), -0.19f, 0.03f, 0);
            }
            case RouletteRules.ITEM_CUFFS -> {
                Model ring = models.cylinder("bs-cuff", 0.17f, 0.03f, 0.17f, 18, plain(SILVER));
                Model hole = models.cylinder("bs-cuff-hole", 0.1f, 0.034f, 0.1f, 14, plain(Color.valueOf("0B0B0E")));
                r.add(ring, -0.11f, 0.015f, 0).add(ring, 0.11f, 0.015f, 0);
                r.add(hole, -0.11f, 0.016f, 0).add(hole, 0.11f, 0.016f, 0);
                r.add(models.box("bs-cuff-chain", 0.08f, 0.02f, 0.02f, plain(STEEL_HI)), 0, 0.015f, 0);
            }
            default -> r.add(models.box("bs-unknown", 0.15f, 0.15f, 0.15f, plain(Color.GRAY)), 0, 0.075f, 0);
        }
        return r;
    }

    // =====================================================================================
    // Room
    // =====================================================================================

    void room(Array<ModelInstance> out) {
        add(out, models.box("bs-floor", 40, 0.2f, 40, plain(FLOOR)), 0, -2.3f, 0);
        // the room's walls: nothing of the party background may show behind the table
        add(out, models.cylinder("bs-wall", 26, 16, 26, 32, Models.doubleSided(plain(WALL))), 0, 5.5f, 0);
        add(out, models.cylinder("bs-table", 6.3f, 0.26f, 6.3f, 48, plain(TABLE_WOOD)), 0, -0.13f, 0);
        add(out, models.cylinder("bs-felt", 5.8f, 0.02f, 5.8f, 48, plain(FELT)), 0, 0.0f, 0);
        add(out, models.cylinder("bs-pedestal", 0.9f, 2.1f, 0.9f, 16, plain(TABLE_WOOD)), 0, -1.25f, 0);
        add(out, models.cylinder("bs-cord", 0.03f, 4f, 0.03f, 6, plain(STEEL)), 0, 5.6f, 0);
        ModelInstance shade = new ModelInstance(models.cone("bs-shade", 1.5f, 0.6f, 1.5f, 24,
                Models.doubleSided(plain(Color.valueOf("2A2A2A")))));
        shade.transform.setToTranslation(0, 3.55f, 0).rotate(Vector3.X, 180);
        out.add(shade);
        add(out, models.sphere("bs-bulb", 0.36f, 12, Models.glow(LAMP)), 0, 3.3f, 0);
    }

    Model seatStrip(Color c, int colorIdx) {
        return models.box("bs-strip-" + colorIdx, 1.6f, 0.03f, 0.07f, Models.glow(c));
    }

    Model reticle() {
        return models.cylinder("bs-reticle", 1.3f, 0.02f, 1.3f, 32, Models.translucent(LIVE, 0.35f));
    }

    private static void add(Array<ModelInstance> out, Model m, float x, float y, float z) {
        ModelInstance i = new ModelInstance(m);
        i.transform.setToTranslation(x, y, z);
        out.add(i);
    }
}
