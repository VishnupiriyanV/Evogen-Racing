package party.client.games.roulette;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.environment.PointLight;
import com.badlogic.gdx.math.Intersector;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.math.collision.Ray;
import com.badlogic.gdx.utils.Array;
import java.util.ArrayList;
import java.util.List;
import party.client.services.Palette;
import party.client.three.Avatars3D;
import party.client.three.Models;
import party.client.three.Scene3D;

/**
 * The Buckshot room in 3D: a round table under one hanging lamp, the players as Cube Pets around
 * it, their items in front of them, and the shotgun in the middle. The camera sits at my seat
 * (seats are rotated so I am always nearest). Knows nothing about the protocol: the view tells it
 * what happened and it animates.
 */
final class RouletteScene {
    private static final float SEAT_R = 3.75f, ITEM_R = 2.3f, STRIP_R = 2.98f, RETICLE_R = 2.55f;
    private static final float ITEM_GAP = 0.42f;
    private static final float PET_Y = -0.75f, PET_SCALE = 1.2f, CHEST_Y = 0.5f, HEAD_Y = 1.25f, PICK_R = 1.05f;
    private static final float GUN_REST_Y = 0.14f, GUN_AIM_Y = 0.95f, GUN_RATE = 7f;
    /** Shot timeline (seconds from the start of the shot animation). */
    static final float SHOT_AIM = 0.45f, SHOT_FIRE = 0.85f, SHOT_END = 1.4f;
    /** Load show timeline. */
    static final float LOAD_SHOW = 0.9f, LOAD_HIDE = 1.2f, LOAD_SHUFFLE = 1.55f, LOAD_END = 2.0f;
    private static final float FLY_TIME = 0.7f, EJECT_TIME = 0.6f;
    private static final float CAM_X = 0, CAM_Y = 3.4f, CAM_Z = 6.7f, LOOK_Y = 0.2f, LOOK_Z = -0.9f;
    private static final float LAMP_INTENSITY = 16f, FLASH_INTENSITY = 40f;
    private static final int MAX_SPENT = 8;

    private final Scene3D scene;
    private final Models models;
    private final Avatars3D avatars;
    private final RouletteProps props;
    private final Array<ModelInstance> room = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    private final Matrix4 m = new Matrix4();
    private final Vector3 v = new Vector3(), v2 = new Vector3();
    private final Ray ray = new Ray();

    private int seatCount;
    private int mySeat;
    private float[] dirX = new float[0], dirZ = new float[0];
    private ModelInstance[] pets = new ModelInstance[0];
    private ColorAttribute[][] petGlow = new ColorAttribute[0][];
    private ModelInstance[] strips = new ModelInstance[0];
    private final List<List<RouletteProps.Rig>> items = new ArrayList<>();
    private final List<List<Integer>> itemKinds = new ArrayList<>();
    private float[] hitAt = new float[0], outAt = new float[0], jumpAt = new float[0];
    private final ModelInstance reticle;
    private int reticleSeat = -1;

    private final RouletteProps.Rig gun, flash;
    private final Vector3 gunPos = new Vector3(0, GUN_REST_Y, 0);
    private float gunYaw = 90, gunPitch, kick, flashAmt;
    private boolean sawed;
    private int idleActor = -1, idleAim = -1;
    private Shot shot;
    private PointLight lamp, flashLight;
    private float shakeAmt;

    private float time;
    private LoadShow load;
    private final List<Fly> flying = new ArrayList<>();
    private final List<Spent> spent = new ArrayList<>();

    private record Shot(int shooter, int target, boolean live, float start, Runnable onFire, boolean[] fired) {}
    private record Fly(RouletteProps.Rig rig, Vector3 from, Vector3 to, float yaw, float start) {}
    private record Spent(RouletteProps.Rig rig, Vector3 from, Vector3 to, float yaw, float start) {}

    private static final class LoadShow {
        final List<RouletteProps.Rig> shells = new ArrayList<>();
        final boolean[] live;
        final int[] slot;
        final float start;

        LoadShow(boolean[] live, int[] slot, float start) {
            this.live = live;
            this.slot = slot;
            this.start = start;
        }
    }

    RouletteScene(Scene3D scene, Models models, Avatars3D avatars) {
        this.scene = scene;
        this.models = models;
        this.avatars = avatars;
        props = new RouletteProps(models);
        props.room(room);
        gun = props.shotgun();
        flash = props.muzzleFlash();
        reticle = new ModelInstance(props.reticle());
    }

    /** Dark room, one warm lamp, and a second light that only flashes when the gun fires. */
    void lights() {
        scene.disableShadows();
        scene.clearPointLights();
        scene.setMood(new Color(0.09f, 0.08f, 0.09f, 1f), new Color(0.16f, 0.14f, 0.12f, 1f));
        scene.setSunDirection(0.15f, -1f, 0.25f);
        lamp = scene.addPointLight(RouletteProps.LAMP, 0, 2.8f, 0, LAMP_INTENSITY);
        flashLight = scene.addPointLight(Color.valueOf("FFB060"), 0, 1, 0, 0);
        // no sun shadows: the only "sun" is straight above the lamp shade, which would black out the table
    }

    void releaseLights() {
        scene.clearPointLights();
        scene.disableShadows();
    }

    /** seatColors / avatars indexed by seat; mySeat is drawn as the camera. */
    void setup(int seats, int mySeat, int[] avatarIdx, int[] colorIdx) {
        seatCount = seats;
        this.mySeat = mySeat;
        dirX = new float[seats];
        dirZ = new float[seats];
        pets = new ModelInstance[seats];
        petGlow = new ColorAttribute[seats][];
        strips = new ModelInstance[seats];
        hitAt = new float[seats];
        outAt = new float[seats];
        jumpAt = new float[seats];
        java.util.Arrays.fill(hitAt, -100);
        java.util.Arrays.fill(outAt, -100);
        java.util.Arrays.fill(jumpAt, -100);
        items.clear();
        itemKinds.clear();
        for (int s = 0; s < seats; s++) {
            int rel = Math.floorMod(s - mySeat, seats);
            float a = rel * MathUtils.PI2 / seats;
            dirX[s] = -MathUtils.sin(a);
            dirZ[s] = MathUtils.cos(a);
            items.add(new ArrayList<>());
            itemKinds.add(new ArrayList<>());
            Color c = Palette.player(colorIdx[s]);
            strips[s] = new ModelInstance(props.seatStrip(c, colorIdx[s]));
            strips[s].transform.setToTranslation(dirX[s] * STRIP_R, 0.02f, dirZ[s] * STRIP_R).rotate(Vector3.Y, yawOf(s));
            if (s == mySeat) continue;
            pets[s] = avatars.pet(avatarIdx[s], colorIdx[s]);
            petGlow[s] = new ColorAttribute[pets[s].materials.size];
            for (int i = 0; i < pets[s].materials.size; i++) {
                Material mat = pets[s].materials.get(i);
                petGlow[s][i] = ColorAttribute.createEmissive(0, 0, 0, 1);
                mat.set(petGlow[s][i]);
            }
        }
    }

    /** Degrees: turns +z (and the item rows) to face the table centre from seat s. */
    private float yawOf(int s) {
        return MathUtils.atan2(-dirX[s], -dirZ[s]) * MathUtils.radiansToDegrees;
    }

    // =====================================================================================
    // What the view tells us
    // =====================================================================================

    void setItems(int seat, List<Integer> kinds) {
        if (seat < 0 || seat >= seatCount || itemKinds.get(seat).equals(kinds)) return;
        itemKinds.get(seat).clear();
        itemKinds.get(seat).addAll(kinds);
        List<RouletteProps.Rig> rigs = items.get(seat);
        rigs.clear();
        for (int kind : kinds) rigs.add(props.item(kind));
    }

    void setOut(int seat, boolean out) {
        if (seat < 0 || seat >= seatCount) return;
        if (out && outAt[seat] < 0) {
            outAt[seat] = time;
            if (pets[seat] != null) Models.tint(pets[seat], new Color(0.35f, 0.35f, 0.38f, 1f));
        }
    }

    void hit(int seat) {
        if (seat >= 0 && seat < seatCount) hitAt[seat] = time;
    }

    void celebrate(int seat) {
        if (seat >= 0 && seat < seatCount) jumpAt[seat] = time;
    }

    void setSawed(boolean s) {
        if (s == sawed) return;
        sawed = s;
        RouletteProps.setSawed(gun, s);
    }

    void setReticle(int seat) { reticleSeat = seat; }

    /** Between shots: the gun rests in the middle, pointing at aimSeat (my turn) or away from the actor. */
    void idle(int actorSeat, int aimSeat) {
        idleActor = actorSeat;
        idleAim = aimSeat;
    }

    boolean busy() {
        return shot != null || (load != null && time - load.start < LOAD_END);
    }

    /** The shot animation; onFire runs at the moment the trigger is pulled. */
    void shoot(int shooter, int target, boolean live, Runnable onFire) {
        shot = new Shot(shooter, target, live, time, onFire, new boolean[1]);
    }

    /** Shows the announced shells sorted, hides their colours, shuffles and loads them. */
    void showLoad(int live, int blank) {
        int n = live + blank;
        boolean[] l = new boolean[n];
        for (int i = 0; i < live; i++) l[i] = true;
        int[] slot = new int[n];
        for (int i = 0; i < n; i++) slot[i] = i;
        for (int i = n - 1; i > 0; i--) { // purely cosmetic: the real order is secret
            int j = MathUtils.random(i);
            int t = slot[i];
            slot[i] = slot[j];
            slot[j] = t;
        }
        load = new LoadShow(l, slot, time);
        for (int i = 0; i < n; i++) load.shells.add(props.shell(l[i] ? RouletteProps.LIVE : RouletteProps.BLANK));
        spent.clear();
    }

    /** A shell comes out of the gun and lands on the table near seat, showing what it was. */
    void eject(int seat, boolean live) {
        RouletteProps.Rig r = props.shell(live ? RouletteProps.LIVE : RouletteProps.BLANK);
        float side = MathUtils.random(-0.9f, 0.9f);
        Vector3 to = new Vector3(dirX[Math.max(0, seat)] * 1.3f + dirZ[Math.max(0, seat)] * side, 0.07f,
                dirZ[Math.max(0, seat)] * 1.3f - dirX[Math.max(0, seat)] * side);
        spent.add(new Spent(r, new Vector3(gunPos).add(0, 0.2f, 0), to, MathUtils.random(360f), time));
        while (spent.size() > MAX_SPENT) spent.remove(0);
    }

    /** An item leaves its owner's row and flies to a destination (the gun, a player). */
    void flyItem(int fromSeat, int slot, int kind, int toSeat) {
        Vector3 from = itemPos(fromSeat, slot, new Vector3());
        Vector3 to = toSeat < 0 ? new Vector3(0, 0.6f, 0) : chest(toSeat, new Vector3());
        if (toSeat == mySeat) to.set(0, 1.2f, 3.2f);
        flying.add(new Fly(props.item(kind), from, to, yawOf(Math.max(0, fromSeat)), time));
    }

    // =====================================================================================
    // Positions, picking
    // =====================================================================================

    Vector3 petPos(int seat, Vector3 out) {
        return out.set(dirX[seat] * SEAT_R, PET_Y, dirZ[seat] * SEAT_R);
    }

    Vector3 chest(int seat, Vector3 out) {
        if (seat == mySeat) return out.set(CAM_X, CAM_Y - 0.9f, CAM_Z - 1.2f);
        return out.set(dirX[seat] * SEAT_R, CHEST_Y, dirZ[seat] * SEAT_R);
    }

    Vector3 itemPos(int seat, int slot, Vector3 out) {
        float off = (slot - 2.5f) * ITEM_GAP;
        return out.set(dirX[seat] * ITEM_R + dirZ[seat] * off, 0.02f, dirZ[seat] * ITEM_R - dirX[seat] * off);
    }

    /** Screen position above a player's head (or of an item), 960x540 y-up. */
    boolean headOnScreen(int seat, Vector2 out) {
        v.set(dirX[seat] * SEAT_R, HEAD_Y, dirZ[seat] * SEAT_R);
        return scene.toScreen(v, out);
    }

    boolean itemOnScreen(int seat, int slot, Vector2 out) {
        return scene.toScreen(itemPos(seat, slot, v), out);
    }

    boolean chestOnScreen(int seat, Vector2 out) {
        return scene.toScreen(chest(seat, v), out);
    }

    boolean muzzleOnScreen(Vector2 out) {
        v.set(sawed ? RouletteProps.MUZZLE_X_SAWED : RouletteProps.MUZZLE_X, RouletteProps.MUZZLE_Y, 0).mul(gunMatrix(m));
        return scene.toScreen(v, out);
    }

    /** The seat whose pet is under a 960x540 point, or -1. */
    int pick(float vx, float vy) {
        // getPickRay flips y with the real window height, so feed it (height - 1 - vy)
        Ray r = scene.camera.getPickRay(vx, Gdx.graphics.getHeight() - 1 - vy, 0, 0, 960, 540);
        ray.set(r);
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (int s = 0; s < seatCount; s++) {
            if (s == mySeat) continue;
            v.set(dirX[s] * SEAT_R, CHEST_Y, dirZ[s] * SEAT_R);
            if (Intersector.intersectRaySphere(ray, v, PICK_R, v2)) {
                float d = v2.dst2(ray.origin);
                if (d < bestDist) {
                    bestDist = d;
                    best = s;
                }
            }
        }
        return best;
    }

    // =====================================================================================
    // Animation
    // =====================================================================================

    void update(float delta) {
        time += delta;
        updateGun(delta);
        kick = Math.max(0, kick - delta * 4f);
        flashAmt = Math.max(0, flashAmt - delta * 9f);
        shakeAmt = Math.max(0, shakeAmt - delta * 2.5f);
        if (flashLight != null) {
            flashLight.intensity = FLASH_INTENSITY * flashAmt;
            v.set(sawed ? RouletteProps.MUZZLE_X_SAWED : RouletteProps.MUZZLE_X, 0, 0).mul(gunMatrix(m));
            flashLight.position.set(v);
        }
        if (lamp != null) {
            // a faint flicker, and a sway as if the cord was touched by the blast
            float flicker = MathUtils.random() < 0.01f ? 0.6f : 1f;
            lamp.intensity = LAMP_INTENSITY * flicker * (1f + 0.4f * flashAmt);
            lamp.position.set(MathUtils.sin(time * 0.7f) * 0.12f, 2.8f, MathUtils.cos(time * 0.5f) * 0.08f);
        }
    }

    private void updateGun(float delta) {
        float targetYaw, targetPitch = 0;
        float k = Math.min(1f, delta * GUN_RATE);
        if (shot != null) {
            float t = time - shot.start;
            boolean self = shot.shooter == shot.target;
            float hold = self ? 1.45f : 1.55f;
            float gx = dirX[shot.shooter] * hold, gz = dirZ[shot.shooter] * hold;
            v2.set(gx, GUN_AIM_Y, gz);
            chest(shot.target, v);
            if (self && shot.target != mySeat) v.set(dirX[shot.shooter] * SEAT_R, HEAD_Y - 0.4f, dirZ[shot.shooter] * SEAT_R);
            float dx = v.x - gx, dz = v.z - gz;
            targetYaw = MathUtils.atan2(-dz, dx) * MathUtils.radiansToDegrees;
            targetPitch = MathUtils.atan2(v.y - GUN_AIM_Y, (float) Math.sqrt(dx * dx + dz * dz)) * MathUtils.radiansToDegrees;
            if (t < SHOT_FIRE + 0.3f) {
                gunPos.lerp(v2, k);
                if (t > SHOT_AIM && t < SHOT_FIRE) {
                    // the hands shake while the trigger is squeezed
                    gunPos.add(MathUtils.random(-0.008f, 0.008f), MathUtils.random(-0.008f, 0.008f), 0);
                }
            } else {
                gunPos.lerp(v2.set(0, GUN_REST_Y, 0), k * 0.6f);
                targetPitch = 0;
            }
            if (t >= SHOT_FIRE && !shot.fired[0]) {
                shot.fired[0] = true;
                kick = 1;
                flashAmt = shot.live ? 1f : 0.15f;
                shakeAmt = shot.live ? 1f : 0.15f;
                if (shot.onFire != null) shot.onFire.run();
            }
            if (t >= SHOT_END) shot = null;
        } else {
            gunPos.lerp(v2.set(0, GUN_REST_Y, 0), k);
            if (idleAim >= 0) {
                chest(idleAim, v);
                targetYaw = MathUtils.atan2(-v.z, v.x) * MathUtils.radiansToDegrees;
            } else if (idleActor >= 0) {
                // the stock towards whoever holds the turn, the muzzle away from them
                targetYaw = MathUtils.atan2(dirZ[idleActor], -dirX[idleActor]) * MathUtils.radiansToDegrees;
            } else {
                targetYaw = gunYaw + delta * 8f; // a slow idle drift while nobody acts
            }
        }
        float diff = ((targetYaw - gunYaw) % 360 + 540) % 360 - 180;
        gunYaw += diff * k;
        gunPitch += (targetPitch - gunPitch) * k;
    }

    private Matrix4 gunMatrix(Matrix4 out) {
        return out.setToTranslation(gunPos).rotate(Vector3.Y, gunYaw).rotate(Vector3.Z, gunPitch + kick * 16f)
                .translate(-kick * 0.22f, 0, 0);
    }

    void render() {
        placeCamera();
        frame.clear();
        frame.addAll(room);
        for (int s = 0; s < seatCount; s++) {
            frame.add(strips[s]);
            placePet(s);
            List<RouletteProps.Rig> rigs = items.get(s);
            for (int i = 0; i < rigs.size(); i++) {
                itemPos(s, i, v);
                m.setToTranslation(v).rotate(Vector3.Y, yawOf(s) + 90);
                rigs.get(i).place(m);
                rigs.get(i).addTo(frame);
            }
        }
        if (reticleSeat >= 0 && reticleSeat < seatCount) {
            float pulse = 1f + 0.06f * MathUtils.sin(time * 6);
            reticle.transform.setToTranslation(dirX[reticleSeat] * RETICLE_R, 0.025f, dirZ[reticleSeat] * RETICLE_R)
                    .scale(pulse, 1, pulse);
            frame.add(reticle);
        }
        gun.place(gunMatrix(m));
        gun.addTo(frame);
        if (flashAmt > 0.05f) {
            float s = 0.4f + flashAmt;
            gunMatrix(m).translate(sawed ? RouletteProps.MUZZLE_X_SAWED : RouletteProps.MUZZLE_X, RouletteProps.MUZZLE_Y, 0)
                    .scale(s, s, s);
            flash.place(m);
            flash.addTo(frame);
        }
        renderLoad();
        renderFlying();
        scene.render(frame, v.set(0, 0, 0));
    }

    private void placeCamera() {
        float shake = shakeAmt * shakeAmt * 0.12f;
        scene.camera.position.set(CAM_X + MathUtils.random(-shake, shake), CAM_Y + MathUtils.random(-shake, shake), CAM_Z);
        scene.camera.direction.set(0, LOOK_Y, LOOK_Z).sub(scene.camera.position).nor();
        scene.camera.up.set(Vector3.Y);
        scene.camera.fieldOfView = 50;
    }

    private void placePet(int s) {
        if (pets[s] == null) return;
        petPos(s, v);
        float yaw = yawOf(s);
        float hitAge = time - hitAt[s];
        if (hitAge >= 0 && hitAge < 0.6f) {
            // knocked back from the table, then settles
            float push = Interpolation.pow2Out.apply(1 - hitAge / 0.6f) * 0.5f;
            v.add(dirX[s] * push, 0, dirZ[s] * push);
        }
        float jumpAge = time - jumpAt[s];
        if (jumpAge >= 0 && jumpAge < 3f) v.y += Math.abs(MathUtils.sin(jumpAge * 6f)) * 0.5f * (1 - jumpAge / 3f);
        pets[s].transform.setToTranslation(v.x, v.y, v.z).rotate(Vector3.Y, yaw);
        float outAge = time - outAt[s];
        if (outAt[s] >= 0) {
            // falls back off the chair
            float tip = Interpolation.bounceOut.apply(Math.min(1f, outAge / 0.7f)) * 70f;
            pets[s].transform.rotate(Vector3.X, -tip);
        }
        pets[s].transform.scale(PET_SCALE, PET_SCALE, PET_SCALE);
        float red = hitAge >= 0 && hitAge < 0.5f ? 1 - hitAge / 0.5f : 0;
        for (ColorAttribute g : petGlow[s]) g.color.set(0.9f * red, 0.05f * red, 0.05f * red, 1);
        frame.add(pets[s]);
    }

    private void renderLoad() {
        if (load == null) return;
        float t = time - load.start;
        if (t >= LOAD_END) {
            load = null;
            return;
        }
        int n = load.shells.size();
        for (int i = 0; i < n; i++) {
            RouletteProps.Rig r = load.shells.get(i);
            float x0 = (i - (n - 1) / 2f) * 0.3f, x1 = (load.slot[i] - (n - 1) / 2f) * 0.3f;
            float x = x0, y = RouletteProps.SHELL_H / 2 + 0.01f, z = 1.05f, scale = 1;
            float appear = MathUtils.clamp((t - i * 0.06f) / 0.25f, 0, 1);
            if (t < LOAD_SHOW) {
                y += (1 - Interpolation.swingOut.apply(appear)) * 0.8f;
                scale = appear;
            } else if (t < LOAD_SHUFFLE) {
                float h = MathUtils.clamp((t - LOAD_SHOW) / (LOAD_HIDE - LOAD_SHOW), 0, 1);
                RouletteProps.tintHull(r, tmpColor.set(load.live[i] ? RouletteProps.LIVE : RouletteProps.BLANK).lerp(RouletteProps.HIDDEN, h));
                float sh = MathUtils.clamp((t - LOAD_HIDE) / (LOAD_SHUFFLE - LOAD_HIDE), 0, 1);
                x = MathUtils.lerp(x0, x1, Interpolation.smooth.apply(sh));
                y += MathUtils.sin(sh * MathUtils.PI) * 0.25f * ((i & 1) == 0 ? 1 : 0.4f);
            } else {
                float f = MathUtils.clamp((t - LOAD_SHUFFLE - load.slot[i] * 0.04f) / 0.3f, 0, 1);
                x = MathUtils.lerp(x1, gunPos.x, f);
                z = MathUtils.lerp(1.05f, gunPos.z, f);
                y = MathUtils.lerp(y, gunPos.y + 0.1f, f) + MathUtils.sin(f * MathUtils.PI) * 0.4f;
                scale = 1 - f;
            }
            if (scale <= 0.01f) continue;
            m.setToTranslation(x, y, z).scale(scale, scale, scale);
            r.place(m);
            r.addTo(frame);
        }
    }

    private final Color tmpColor = new Color();

    private void renderFlying() {
        for (int i = flying.size() - 1; i >= 0; i--) {
            Fly f = flying.get(i);
            float t = (time - f.start()) / FLY_TIME;
            if (t >= 1) {
                flying.remove(i);
                continue;
            }
            v.set(f.from()).lerp(f.to(), Interpolation.pow2Out.apply(t));
            v.y += MathUtils.sin(t * MathUtils.PI) * 0.8f;
            float s = t < 0.7f ? 1.3f : 1.3f * (1 - (t - 0.7f) / 0.3f);
            m.setToTranslation(v).rotate(Vector3.Y, f.yaw() + t * 200).scale(s, s, s);
            f.rig().place(m);
            f.rig().addTo(frame);
        }
        for (Spent sp : spent) {
            float t = Math.min(1f, (time - sp.start()) / EJECT_TIME);
            v.set(sp.from()).lerp(sp.to(), t);
            v.y += MathUtils.sin(t * MathUtils.PI) * 0.9f;
            m.setToTranslation(v).rotate(Vector3.Y, sp.yaw()).rotate(Vector3.X, 90 + (1 - t) * 540);
            sp.rig().place(m);
            sp.rig().addTo(frame);
        }
    }
}
