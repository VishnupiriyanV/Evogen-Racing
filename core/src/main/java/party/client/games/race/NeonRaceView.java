package party.client.games.race;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import party.client.fx.BadgeRenderer;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.AssetPaths;
import party.client.three.Scene3D;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.race.Buttons;
import party.common.game.race.CarState;
import party.common.game.race.RaceCodec;
import party.common.game.race.RaceSnapshot;
import party.common.game.race.RemoteCar;
import party.common.game.race.Track;
import party.common.game.race.Tracks;
import party.common.net.Header;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.ServerClock;
import party.netclient.race.RacePredictor;
import party.netclient.race.SnapshotBuffer;

/**
 * Neon Race on the client (docs/games/30 §8). My car is predicted and drawn "now"; everyone else
 * is drawn from snapshots about 100 ms in the past. The split between the two clocks is the whole
 * transport design made visible.
 */
public final class NeonRaceView implements ClientMinigame {
    private static final Color BG = Color.valueOf("07060D"), GRID = Color.valueOf("1A1530");
    private static final int TRAIL = 18;
    private static final int DEFAULT_DELAY_TICKS = 3, MAX_DELAY_TICKS = 12;
    private static final float TICK_SECONDS = 1f / GameConstants.TICK_HZ;
    private static final float MS_PER_TICK = 1000f / GameConstants.TICK_HZ;
    private static final String[] PLACES = {"1ST", "2ND", "3RD", "4TH"};

    private final GameRenderContext ctx;
    private static final float VIEW_W = 960, VIEW_H = 540;
    private static final float LOOK_AHEAD = 14f, CAMERA_RATE = 5f;
    private static final float MAP_W = 200, MAP_X = 748, MAP_TOP = 490;
    private static final float CONTACT_PX = 24f, SPARK_COOLDOWN = 0.25f;
    private Track track;
    private TrackRenderer trackRenderer;
    private RaceScene3D scene3d;
    private final com.badlogic.gdx.math.Vector3 w3 = new com.badlogic.gdx.math.Vector3();
    private final com.badlogic.gdx.math.Vector2 s2 = new com.badlogic.gdx.math.Vector2();
    private final CarRenderer cars;
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ServerClock clock = new ServerClock();
    private final SnapshotBuffer.Pose pose = new SnapshotBuffer.Pose();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private final Color tmp = new Color();
    private final float[][] trailX = new float[GameConstants.MAX_PLAYERS][TRAIL], trailY = new float[GameConstants.MAX_PLAYERS][TRAIL];
    private final int[] trailHead = new int[GameConstants.MAX_PLAYERS], trailCount = new int[GameConstants.MAX_PLAYERS];
    private final float[] lastSpeed = new float[GameConstants.MAX_PLAYERS];
    private final boolean[] braking = new boolean[GameConstants.MAX_PLAYERS];
    private final SnapshotBuffer.Mode[] modes = new SnapshotBuffer.Mode[GameConstants.MAX_PLAYERS];
    private final float[] remoteX = new float[GameConstants.MAX_PLAYERS], remoteY = new float[GameConstants.MAX_PLAYERS];
    private final float[] remoteH = new float[GameConstants.MAX_PLAYERS];

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private RacePredictor predictor;
    private boolean built;
    private float time;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int ticksLeft;
    private int lastAppliedTick = Integer.MIN_VALUE;
    private int interpDelay = DEFAULT_DELAY_TICKS;
    private int undecodable;
    private int lastSnapshotBytes;
    private float countdownEnd = -1, raceStart = -1, raceEnd = -1;
    private int lastBeep = -1;
    private int lastNextCp = 1;
    private float finishedAt = -1;
    private int myPlace;
    private float dustTimer;
    private float renderAlpha;
    private float camX = VIEW_W / 2, camY = VIEW_H / 2;
    private boolean camPlaced;
    private float sparkCooldown;
    public NeonRaceView(GameRenderContext ctx) {
        this.ctx = ctx;
        this.cars = new CarRenderer(ctx.tex);
    }

    @Override public MinigameId id() { return MinigameId.NEON_RACE; }
    @Override public boolean drawsOwnBackground() { return true; }
    @Override public boolean showsOwnCountdown() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        countdownEnd = countdownTicks * TICK_SECONDS;
        ctx.audio.music(AssetPaths.MUSIC_RACE);
    }

    private int seatOf(int id) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == id) return i;
        return -1;
    }

    // =====================================================================================
    // Network
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        if (type == MsgType.EVENT && body.get() == RaceCodec.EV_TRACK) {
            onTrack(RaceCodec.readTrack(body));
            return;
        }
        if (type != MsgType.SNAPSHOT) return;
        lastSnapshotBytes = body.limit() + Header.SIZE;
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) {
            undecodable++;
            return;
        }
        // keep every snapshot, even old ones: the server may use any acked tick as a baseline
        snapshots.add(s.serverTick(), s.remotes());
        long now = System.nanoTime();
        clock.onSnapshot(s.serverTick(), now);
        if (s.serverTick() <= lastAppliedTick) return;
        lastAppliedTick = s.serverTick();
        if (s.phase() == RaceSnapshot.PHASE_COUNTDOWN) countdownEnd = time + s.ticksLeft() * TICK_SECONDS;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && s.phase() != RaceSnapshot.PHASE_COUNTDOWN && raceStart < 0) raceStart = time;
        phase = s.phase();
        ticksLeft = s.ticksLeft();
        if (predictor != null) {
            predictor.drsEligible = s.drsEligible();
            predictor.reconcile(s.own(), s.lastProcessed());
        }
    }

    /** The server picked the circuit; prediction can only start once we know it. */
    private void onTrack(int[] info) {
        if (track != null) return; // also re-sent after a reconnect
        Track t = Tracks.byId(info[0]);
        track = t.laps == info[1] ? t : t.withLaps(info[1]);
        trackRenderer = new TrackRenderer(track);
        scene3d = new RaceScene3D(track, ctx.scene, ctx.models);
        ctx.scene.setMood(new Color(0.42f, 0.4f, 0.55f, 1f), new Color(0.8f, 0.78f, 0.9f, 1f));
        ctx.scene.setSunDirection(-0.3f, -1f, -0.5f);
        ctx.scene.enableShadows(50);
        int seat = seatOf(myId);
        if (seat >= 0) predictor = new RacePredictor(track, seat);
        ctx.banner.show(track.name.toUpperCase(), Palette.NEON_CYAN, 1.0f);
    }

    // =====================================================================================
    // Input (30 Hz)
    // =====================================================================================

    @Override
    public void fixedTick() {
        if (predictor == null || ctx.session() == null) return;
        int b = 0;
        if (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)) b |= Buttons.THROTTLE;
        if (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)) b |= Buttons.BRAKE;
        if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) b |= Buttons.LEFT;
        if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) b |= Buttons.RIGHT;
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        predictor.predict(b, allowed);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) id().code);
        RaceCodec.writeInput(out, seqs, buttons, n);
        byte[] bytes = new byte[out.position()];
        System.arraycopy(out.array(), 0, bytes, 0, bytes.length);
        ctx.session().sendInput(bytes);
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode == Input.Keys.LEFT_BRACKET) interpDelay = Math.max(0, interpDelay - 1);
        else if (keycode == Input.Keys.RIGHT_BRACKET) interpDelay = Math.min(MAX_DELAY_TICKS, interpDelay + 1);
        else return false;
        ctx.toasts.show("Interpolation delay " + Math.round(interpDelay * MS_PER_TICK) + " ms", Palette.DIAGNOSTIC);
        return true;
    }

    // =====================================================================================
    // Update
    // =====================================================================================

    @Override
    public void update(float delta) {
        time += delta;
        if (track == null) return;
        if (!built) {
            trackRenderer.build(ctx.shapes);
            built = true;
        }
        countdownSounds();
        sampleRemotes();
        if (predictor != null) {
            updateOwn(delta);
            contactSparks(delta);
        }
        followCamera(delta);
    }

    private void countdownSounds() {
        if (phase != RaceSnapshot.PHASE_COUNTDOWN || countdownEnd < 0) {
            if (lastBeep > 0) {
                lastBeep = 0;
                ctx.audio.play(Sfx.GO);
            }
            return;
        }
        int n = (int) Math.ceil(countdownEnd - time);
        if (n != lastBeep && n >= 1 && n <= 3) {
            lastBeep = n;
            ctx.audio.play(Sfx.COUNTDOWN);
        }
    }

    private void sampleRemotes() {
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
        for (int id : seats) {
            if (id == myId) continue;
            if (!snapshots.sample(id, renderTick, pose)) {
                modes[id] = SnapshotBuffer.Mode.NONE;
                continue;
            }
            float speed = (float) Math.hypot(pose.x - remoteX[id], pose.y - remoteY[id]);
            braking[id] = speed < lastSpeed[id] - 0.05f;
            lastSpeed[id] = speed;
            remoteX[id] = pose.x;
            remoteY[id] = pose.y;
            remoteH[id] = pose.heading;
            modes[id] = pose.mode;
            pushTrail(id, pose.x, pose.y);
        }
    }

    private void updateOwn(float delta) {
        CarState p = predictor.predicted;
        float x = p.x / 65536f, y = p.y / 65536f;
        pushTrail(myId, x, y);
        if (p.nextCp != lastNextCp) {
            lastNextCp = p.nextCp;
            ctx.audio.play(Sfx.CHECKPOINT);
            { float[] q = fx(x, y); ctx.particles.sparkle(q[0], q[1], 10); }
        }
        dustTimer -= delta;
        if (!track.isOnTrack(p.x >> 16, p.y >> 16) && Math.abs(p.speed) > 1 << 15 && dustTimer <= 0) {
            dustTimer = 0.08f;
            { float[] q = fx(x, y); ctx.particles.dust(q[0], q[1]); }
        }
        if (p.finished && finishedAt < 0 && track != null) {
            finishedAt = time;
            raceEnd = time;
            myPlace = currentPlace();
            ctx.audio.play(Sfx.FINISH);
            { float[] q = fx(x, y); ctx.particles.confetti(q[0], q[1], 80); }
            ctx.shake.shake(4, 0.3f);
        }
    }

    /** The camera glides after my car, looking a little ahead, and never shows outside the world. */
    private void followCamera(float delta) {
        float tx, ty;
        if (predictor != null) {
            CarState p = predictor.predicted;
            float h = p.heading / 65536f * MathUtils.PI2, v = p.speed / 65536f;
            tx = p.x / 65536f + MathUtils.cos(h) * v * LOOK_AHEAD;
            ty = p.y / 65536f + MathUtils.sin(h) * v * LOOK_AHEAD;
        } else {
            int lead = seats.length > 0 ? seats[0] : -1;
            tx = lead >= 0 ? remoteX[lead] : track.worldW / 2f;
            ty = lead >= 0 ? remoteY[lead] : track.worldH / 2f;
        }
        tx = clampAxis(tx, track.worldW, VIEW_W);
        ty = clampAxis(ty, track.worldH, VIEW_H);
        if (!camPlaced) {
            camX = tx;
            camY = ty;
            camPlaced = true;
        } else {
            float k = 1f - (float) Math.exp(-CAMERA_RATE * delta);
            camX += (tx - camX) * k;
            camY += (ty - camY) * k;
        }
    }

    private static float clampAxis(float v, float world, float view) {
        return world <= view ? world / 2 : MathUtils.clamp(v, view / 2, world - view / 2);
    }

    private void worldCamera(GameRenderContext r) {
        r.camera.position.set(camX, camY, 0);
        r.camera.update();
        r.shake.apply(r.camera);
        r.batch.setProjectionMatrix(r.camera.combined);
    }

    private void screenCamera(GameRenderContext r) {
        r.camera.position.set(VIEW_W / 2, VIEW_H / 2, 0);
        r.camera.update();
        r.batch.setProjectionMatrix(r.camera.combined);
    }

    /** Sparks when my car rubs against another: the server will push us apart a moment later. */
    private void contactSparks(float delta) {
        sparkCooldown -= delta;
        if (sparkCooldown > 0) return;
        float x = predictor.predicted.x / 65536f, y = predictor.predicted.y / 65536f;
        for (int id : seats) {
            if (id == myId || modes[id] == null || modes[id] == SnapshotBuffer.Mode.NONE) continue;
            if (Math.hypot(remoteX[id] - x, remoteY[id] - y) < CONTACT_PX) {
                sparkCooldown = SPARK_COOLDOWN;
                float mx = (remoteX[id] + x) / 2, my = (remoteY[id] + y) / 2;
                { float[] q = fx(mx, my); ctx.particles.burst(q[0], q[1], 14, 80, 260, -120, 0.35f, Palette.GOLD, Color.WHITE, Palette.CTA); }
                ctx.audio.play(Sfx.THUD, 0.6f, 1.2f);
                ctx.shake.shake(3, 0.15f);
                return;
            }
        }
    }

    private final float[] fxOut = new float[2];

    /** Sim pixels -> where that spot is on screen in the 3D view (particles are screen-space). */
    private float[] fx(float simX, float simY) {
        Scene3D.toWorld(simX, simY, 0.4f, w3);
        ctx.scene.toScreen(w3, s2);
        fxOut[0] = s2.x;
        fxOut[1] = s2.y;
        return fxOut;
    }

    private void pushTrail(int id, float x, float y) {
        trailX[id][trailHead[id]] = x;
        trailY[id][trailHead[id]] = y;
        trailHead[id] = (trailHead[id] + 1) % TRAIL;
        if (trailCount[id] < TRAIL) trailCount[id]++;
    }

    /** 1-based position among all cars, by laps, checkpoints, then distance to the next checkpoint. */
    private int currentPlace() {
        if (predictor == null || track == null) return 0;
        long mine = progress(predictor.predicted.lap, predictor.predicted.nextCp, predictor.predicted.x >> 16, predictor.predicted.y >> 16, predictor.predicted.finished);
        int place = 1;
        for (int id : seats) {
            if (id == myId) continue;
            RemoteCar r = snapshots.latest(id);
            if (r == null) continue;
            long theirs = progress(r.lap, r.nextCp, r.qx >> 5, r.qy >> 5, r.finished());
            if (theirs > mine) place++;
        }
        return place;
    }

    private long progress(int lap, int nextCp, int x, int y, boolean finished) {
        if (finished) return Long.MAX_VALUE - lap;
        int n = track.checkpointCount();
        int passed = lap * n + Math.floorMod(nextCp - 1, n);
        long dx = x - track.cpX[nextCp], dy = y - track.cpY[nextCp];
        return passed * 100_000L - (long) Math.sqrt(dx * dx + dy * dy);
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    @Override
    public void render3D(GameRenderContext r, float alpha) {
        renderAlpha = alpha;
        if (scene3d == null) return;
        for (int id : seats) {
            if (id == myId || modes[id] == null || modes[id] == SnapshotBuffer.Mode.NONE) continue;
            PlayerInfo p = model.players.get(id);
            scene3d.placeCar(id, p != null ? p.colorIdx() : id, remoteX[id], remoteY[id], remoteH[id]);
        }
        if (predictor != null) {
            float[] own = ownPose(alpha);
            PlayerInfo me = model.players.get(myId);
            scene3d.placeCar(myId, me != null ? me.colorIdx() : 0, own[0], own[1], own[2]);
            if (!predictor.predicted.finished) scene3d.showCheckpoint(predictor.predicted.nextCp, 0.5f + 0.5f * MathUtils.sin(time * 5));
            if (ctx.debug.debug && predictor.hasAuthoritative) {
                CarState g = predictor.lastAuthoritative;
                scene3d.placeGhost(g.x / 65536f, g.y / 65536f, g.heading / 65536f * MathUtils.PI2);
            }
            scene3d.follow(own[0], own[1], own[2], Gdx.graphics.getDeltaTime());
        } else {
            scene3d.overview();
        }
        scene3d.render(0, 0);
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        renderAlpha = alpha; // the world is 3D now (render3D); nothing 2D under the HUD
    }

    private int buttonsNow() {
        return Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN) ? Buttons.BRAKE : 0;
    }

    private final float[] ownPoseOut = new float[3];

    /** My car between the previous and current predicted states (the render runs faster than 30 Hz). */
    private float[] ownPose(float alpha) {
        CarState a = predictor.previous, c = predictor.predicted;
        ownPoseOut[0] = MathUtils.lerp(a.x, c.x, alpha) / 65536f;
        ownPoseOut[1] = MathUtils.lerp(a.y, c.y, alpha) / 65536f;
        int dh = (short) (c.heading - a.heading); // shortest arc
        ownPoseOut[2] = (a.heading + dh * alpha) / 65536f * MathUtils.PI2;
        return ownPoseOut;
    }

    private void drawNextCheckpoint(Batch b) {
        if (predictor == null || predictor.predicted.finished) return;
        int cp = predictor.predicted.nextCp;
        float a = 0.25f + 0.25f * (0.5f + 0.5f * MathUtils.sin(time * 5));
        b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, a));
        b.draw(ctx.tex.ring, track.cpX[cp] - 44, track.cpY[cp] - 44, 88, 88);
        b.setColor(Color.WHITE);
    }

    private void drawTrails(Batch b) {
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        for (int id : seats) {
            int n = trailCount[id];
            if (n < 2) continue;
            PlayerInfo p = model.players.get(id);
            Color c = Palette.player(p != null ? p.colorIdx() : id);
            for (int i = 1; i < n; i++) {
                int i0 = Math.floorMod(trailHead[id] - n + i - 1, TRAIL), i1 = Math.floorMod(trailHead[id] - n + i, TRAIL);
                float k = i / (float) n;
                float x0 = trailX[id][i0], y0 = trailY[id][i0], x1 = trailX[id][i1], y1 = trailY[id][i1];
                float len = (float) Math.hypot(x1 - x0, y1 - y0);
                if (len < 0.01f || len > 40) continue;
                b.setColor(tmp.set(c).mul(1, 1, 1, 0.5f * k));
                float w = 2 + 5 * k;
                b.draw(ctx.tex.white, x0, y0 - w / 2, 0, w / 2, len, w, 1, 1, MathUtils.atan2(y1 - y0, x1 - x0) * MathUtils.radiansToDegrees);
            }
        }
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        b.setColor(Color.WHITE);
    }

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        if (track == null) {
            r.fonts.draw(b, FontStyle.RACE_24, "LOADING TRACK\u2026", VIEW_W / 2, VIEW_H / 2, Palette.NEON_CYAN, Align.center);
            return;
        }
        b.setColor(Color.WHITE);
        b.draw(r.tex.vignette, 0, 0, VIEW_W, VIEW_H);
        if (track.worldW > VIEW_W || track.worldH > VIEW_H) drawMinimap(b);
        b.setColor(tmp.set(0, 0, 0, 0.6f));
        b.draw(r.tex.white, 0, 500, 960, 40);
        b.setColor(Color.WHITE);
        if (predictor != null) {
            CarState c = predictor.predicted;
            int lap = Math.min(track.laps, c.lap + 1);
            r.fonts.draw(b, FontStyle.RACE_24, c.finished ? "FINISHED" : "LAP " + lap + "/" + track.laps, 20, 530, Palette.NEON_CYAN, Align.left);
            r.fonts.draw(b, FontStyle.RACE_24, "POS " + currentPlace() + "/" + seats.length, 940, 530, Palette.NEON_CYAN, Align.right);
        }
        r.fonts.draw(b, FontStyle.RACE_24, raceTime(), 480, 530, Palette.TEXT, Align.center);
        if (phase == RaceSnapshot.PHASE_FINISHING && ticksLeft > 0 && (predictor == null || !predictor.predicted.finished)) {
            r.fonts.draw(b, FontStyle.BODY_16, "Finish within " + (ticksLeft / GameConstants.TICK_HZ + 1) + " s!", 480, 490, Palette.GOLD, Align.center);
        }
        drawCountdown(b);
        drawFinishBanner(b);
        drawChips(b);
    }

    /** The whole circuit in the corner with a dot per car (only needed when the map scrolls). */
    private void drawMinimap(Batch b) {
        float mh = MAP_W * track.worldH / track.worldW;
        float x0 = MAP_X, y0 = MAP_TOP - mh;
        float sx = MAP_W / track.worldW, sy = mh / track.worldH;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.75f));
        ctx.tex.roundedPatch(8).draw(b, x0 - 6, y0 - 6, MAP_W + 12, mh + 12);
        b.setColor(tmp.set(1, 1, 1, 0.8f));
        if (trackRenderer.region() != null) b.draw(trackRenderer.region(), x0, y0, MAP_W, mh);
        // the part of the world the camera shows
        b.setColor(tmp.set(1, 1, 1, 0.12f));
        b.draw(ctx.tex.white, x0 + (camX - VIEW_W / 2) * sx, y0 + (camY - VIEW_H / 2) * sy, VIEW_W * sx, VIEW_H * sy);
        for (int id : seats) {
            float cx, cy;
            if (id == myId && predictor != null) {
                cx = predictor.predicted.x / 65536f;
                cy = predictor.predicted.y / 65536f;
            } else if (modes[id] != null && modes[id] != SnapshotBuffer.Mode.NONE) {
                cx = remoteX[id];
                cy = remoteY[id];
            } else continue;
            PlayerInfo p = model.players.get(id);
            float size = id == myId ? 9 : 7;
            b.setColor(Palette.player(p != null ? p.colorIdx() : id));
            b.draw(ctx.tex.circle, x0 + cx * sx - size / 2, y0 + cy * sy - size / 2, size, size);
        }
        b.setColor(Color.WHITE);
    }

    private String raceTime() {
        if (raceStart < 0) return "0:00.00";
        float t = (raceEnd >= 0 ? raceEnd : time) - raceStart;
        int m = (int) (t / 60), s = (int) (t % 60), cs = (int) ((t * 100) % 100);
        return m + ":" + (s < 10 ? "0" : "") + s + "." + (cs < 10 ? "0" : "") + cs;
    }

    private void drawCountdown(Batch b) {
        if (countdownEnd < 0) return;
        float left = countdownEnd - time;
        String text;
        Color c;
        float frac;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && left > 0) {
            int n = (int) Math.ceil(left);
            if (n > 3) return;
            text = String.valueOf(n);
            c = n == 3 ? Palette.CTA : n == 2 ? Palette.GOLD : Palette.SUCCESS;
            frac = n - left;
        } else if (raceStart >= 0 && time - raceStart < 0.8f) {
            text = "GO!";
            c = Palette.SUCCESS;
            frac = (time - raceStart) / 0.8f;
        } else {
            return;
        }
        float scale = 1.6f - 0.6f * Interpolation.swingOut.apply(Math.min(1f, frac * 2));
        var font = ctx.fonts.get(FontStyle.RACE_96);
        float old = font.getData().scaleX;
        font.getData().setScale(old * scale);
        ctx.fonts.drawCentered(b, FontStyle.RACE_96, text, 480, 280, c);
        font.getData().setScale(old);
    }

    private void drawFinishBanner(Batch b) {
        if (finishedAt < 0) return;
        float t = Math.min(1f, (time - finishedAt) / 0.5f);
        float x = MathUtils.lerp(-500, 480, Interpolation.swingOut.apply(t));
        String text = "FINISHED · " + PLACES[Math.max(0, Math.min(3, myPlace - 1))];
        b.setColor(tmp.set(0, 0, 0, 0.6f));
        b.draw(ctx.tex.white, x - 260, 250, 520, 64);
        b.setColor(Color.WHITE);
        ctx.fonts.drawCentered(b, FontStyle.RACE_24, text, x, 282, Palette.GOLD);
    }

    private void drawChips(Batch b) {
        float x = 12;
        for (int id : seats) {
            PlayerInfo p = model.players.get(id);
            if (p == null) continue;
            boolean fin;
            int lap;
            if (id == myId && predictor != null) {
                fin = predictor.predicted.finished;
                lap = predictor.predicted.lap + 1;
            } else {
                RemoteCar rc = snapshots.latest(id);
                fin = rc != null && rc.finished();
                lap = rc != null ? rc.lap + 1 : 1;
            }
            b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.8f));
            ctx.tex.roundedPatch(10).draw(b, x, 10, 110, 30);
            BadgeRenderer.draw(b, ctx.tex, p.colorIdx(), x + 16, 25, 14, Palette.player(p.colorIdx()));
            String label = fin ? "FIN" : "L" + Math.min(track.laps, lap);
            ctx.fonts.draw(b, FontStyle.BODY_16, label, x + 30, 32, fin ? Palette.GOLD : Palette.TEXT, Align.left);
            ctx.fonts.draw(b, FontStyle.BODY_16, p.name().length() > 5 ? p.name().substring(0, 5) : p.name(), x + 104, 32, Palette.TEXT_MUTED, Align.right);
            x += 118;
        }
        b.setColor(Color.WHITE);
    }

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        if (track == null) return;
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
        if (predictor != null && predictor.hasAuthoritative) {
            CarState g = predictor.lastAuthoritative;
            float[] q = fx(g.x / 65536f, g.y / 65536f);
            r.fonts.draw(b, FontStyle.MONO_14, "\u0394 " + oneDecimal(predictor.lastCorrectionPx) + " px", q[0] + 20, q[1] + 30, Palette.DIAGNOSTIC, Align.left);
        }
        for (int id : seats) {
            if (id == myId || modes[id] == null || modes[id] == SnapshotBuffer.Mode.NONE) continue;
            float[] q = fx(remoteX[id], remoteY[id]);
            int depth = snapshots.bufferDepth(id, renderTick);
            for (int i = 0; i < 4; i++) {
                b.setColor(i < depth ? Palette.DIAGNOSTIC : tmp.set(Palette.DIAGNOSTIC).mul(1, 1, 1, 0.25f));
                b.draw(r.tex.white, q[0] - 14 + i * 7, q[1] + 24, 5, 5);
            }
            if (modes[id] != SnapshotBuffer.Mode.INTERPOLATING) {
                r.fonts.draw(b, FontStyle.MONO_14, modes[id].name().toLowerCase(), q[0], q[1] + 44, Palette.DIAGNOSTIC, Align.center);
            }
        }
        b.setColor(Color.WHITE);
        screenCamera(r);
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        b.draw(r.tex.white, 690, 60, 260, 110);
        b.setColor(Color.WHITE);
        float y = 160;
        r.fonts.draw(b, FontStyle.MONO_14, "interp delay " + Math.round(interpDelay * MS_PER_TICK) + " ms", 700, y, Palette.DIAGNOSTIC, Align.left);
        if (predictor != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "pending inputs " + predictor.pendingCount(), 700, y - 18, Palette.TEXT, Align.left);
            r.fonts.draw(b, FontStyle.MONO_14, "corr " + oneDecimal(predictor.lastCorrectionPx) + " / max " + oneDecimal(predictor.maxCorrectionPx) + " px", 700, y - 36, Palette.TEXT, Align.left);
        }
        r.fonts.draw(b, FontStyle.MONO_14, "undecodable " + undecodable, 700, y - 54, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "snapshot " + lastSnapshotBytes + " B", 700, y - 72, Palette.TEXT, Align.left);
    }

    private static String oneDecimal(float v) {
        return String.valueOf(Math.round(v * 10) / 10f);
    }

    // =====================================================================================
    // Diagnostics hooks
    // =====================================================================================

    private int extrapolatingCount() {
        int n = 0;
        for (int id : seats) if (id != myId && modes[id] != null && modes[id] != SnapshotBuffer.Mode.INTERPOLATING && modes[id] != SnapshotBuffer.Mode.NONE) n++;
        return n;
    }

    private int minBufferDepth() {
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
        int min = Integer.MAX_VALUE;
        for (int id : seats) if (id != myId) min = Math.min(min, snapshots.bufferDepth(id, renderTick));
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    @Override
    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) {
        if (predictor != null) {
            line2.append("pred ").append(oneDecimal(predictor.lastCorrectionPx)).append(" px  max ").append(oneDecimal(predictor.maxCorrectionPx)).append(" px");
        }
        line3.append("buf ").append(minBufferDepth()).append("  delay ").append(Math.round(interpDelay * MS_PER_TICK))
                .append(" ms  extrap ").append(extrapolatingCount()).append("  undec ").append(undecodable);
        return true;
    }

    @Override
    public Object[] csvExtras() {
        return new Object[] {
                predictor != null ? predictor.lastCorrectionPx : null,
                predictor != null ? predictor.maxCorrectionPx : null,
                predictor != null ? predictor.pendingCount() : null,
                minBufferDepth(), extrapolatingCount(), lastSnapshotBytes, undecodable,
                Math.round(interpDelay * MS_PER_TICK)};
    }

    @Override public Actor buildUi(Skin skin) { return null; }

    @Override
    public void dispose() {
        if (trackRenderer != null) trackRenderer.dispose();
        ctx.audio.music(AssetPaths.MUSIC_LOBBY);
    }
}
