package party.client.games.hill;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import party.client.fx.BadgeRenderer;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.AssetPaths;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.client.three.Scene3D;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.hill.ArenaSim;
import party.common.game.hill.DiscState;
import party.common.game.hill.HillCodec;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.Header;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.ServerClock;
import party.netclient.hill.DiscPredictor;
import party.netclient.hill.RemoteDiscs;
import party.netclient.race.SnapshotBuffer;

/**
 * King of the Hill on the client (docs/games/40 §5). My disc is predicted with ArenaSim.stepPlayer
 * and drawn "now"; the others come from snapshots about 100 ms in the past through Neon Race's
 * SnapshotBuffer. Collisions are the server's alone, so a bump shows as a correction (F4 draws the
 * server ghost), and every SHOVE event carries how far back the server rewound to judge it.
 */
public final class HillView implements ClientMinigame {
    private static final int MAX = GameConstants.MAX_PLAYERS;
    private static final int DEFAULT_DELAY_TICKS = 3, MAX_DELAY_TICKS = 12;
    private static final float TICK_SECONDS = 1f / GameConstants.TICK_HZ;
    private static final float MS_PER_TICK = 1000f / GameConstants.TICK_HZ;
    private static final float VIEW_W = 960, VIEW_H = 540;
    private static final float FALL_SECONDS = 0.7f, DROP_SECONDS = 0.38f, DROP_HEIGHT = 6f;
    private static final float REWIND_GHOST_SECONDS = 1f;
    private static final float CONTACT_PX = 2 * ArenaSim.DISC_RADIUS + 1, SPARK_COOLDOWN = 0.3f;
    private static final float ZONE_RATE = 4f;
    private static final float LABEL_HEIGHT = 2.1f;
    private static final int POINTS_PER_CHIME = GameConstants.TICK_HZ;

    private final GameRenderContext ctx;
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ServerClock clock = new ServerClock();
    private final SnapshotBuffer.Pose pose = new SnapshotBuffer.Pose();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private final Color tmp = new Color();
    private final Vector3 w3 = new Vector3();
    private final Vector2 s2 = new Vector2();
    private final StringBuilder sb = new StringBuilder();

    // per player, indexed by id
    private final float[] px = new float[MAX], py = new float[MAX], heading = new float[MAX], speed = new float[MAX];
    private final boolean[] known = new boolean[MAX], dashing = new boolean[MAX], respawning = new boolean[MAX];
    private final float[] fallStart = new float[MAX], dropStart = new float[MAX];
    private final float[] fallX = new float[MAX], fallY = new float[MAX];
    private final int[] scores = new int[MAX], prevScores = new int[MAX];
    private final SnapshotBuffer.Mode[] modes = new SnapshotBuffer.Mode[MAX];

    // rewind ghosts (F4), one slot per victim
    private final float[] ghostAge = new float[MAX], ghostX = new float[MAX], ghostY = new float[MAX];
    private final int[] ghostRewind = new int[MAX];

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private DiscPredictor predictor;
    private HillScene3D scene3d;
    private float time;
    private int phase = HillCodec.PHASE_COUNTDOWN;
    private int ticksLeft;
    private int lastAppliedTick = Integer.MIN_VALUE;
    private int interpDelay = DEFAULT_DELAY_TICKS;
    private int lastSnapshotBytes;
    private float zoneTarget = ArenaSim.ZONE_START_RADIUS, zoneShown = ArenaSim.ZONE_START_RADIUS;
    private float countdownEnd = -1, roundStart = -1, roundEnd = -1, endAt = -1;
    private int lastBeep = -1;
    private int king = -1;
    private boolean contested;
    private int lastChimeScore;
    private float sparkCooldown;
    private int shovesSeen, lastRewind = -1, maxRewind;

    public HillView(GameRenderContext ctx) {
        this.ctx = ctx;
        java.util.Arrays.fill(fallStart, -10f);
        java.util.Arrays.fill(dropStart, -10f);
        java.util.Arrays.fill(ghostAge, REWIND_GHOST_SECONDS);
    }

    @Override public MinigameId id() { return MinigameId.KING_OF_THE_HILL; }
    @Override public boolean drawsOwnBackground() { return true; }
    @Override public boolean showsOwnCountdown() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        countdownEnd = countdownTicks * TICK_SECONDS;
        int seat = seatOf(myId);
        if (seat >= 0) predictor = new DiscPredictor(seat);
        for (int s = 0; s < seats.length; s++) {
            int id = seats[s];
            if (id < 0 || id >= MAX) continue;
            DiscState d = new DiscState();
            ArenaSim.reset(d, s);
            px[id] = d.x / 65536f;
            py[id] = d.y / 65536f;
            known[id] = true;
        }
        scene3d = new HillScene3D(ctx.scene, ctx.models, ctx.avatars3d);
        ctx.scene.setMood(new Color(0.38f, 0.35f, 0.5f, 1f), new Color(0.85f, 0.8f, 0.95f, 1f));
        ctx.scene.setSunDirection(-0.35f, -1f, -0.45f);
        ctx.scene.enableShadows(44);
        ctx.scene.clearPointLights();
        Scene3D.toWorld(ArenaSim.ARENA_X, ArenaSim.ARENA_Y, 3f, w3);
        ctx.scene.addPointLight(Palette.GOLD, w3.x, w3.y, w3.z, 14f);
        ctx.audio.music(AssetPaths.MUSIC_RACE);
    }

    private int seatOf(int id) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == id) return i;
        return -1;
    }

    private PlayerInfo info(int id) {
        return model != null ? model.players.get(id) : null;
    }

    private int colorOf(int id) {
        PlayerInfo p = info(id);
        return p != null ? p.colorIdx() : Math.max(0, seatOf(id));
    }

    // =====================================================================================
    // Network
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        if (type == MsgType.EVENT) {
            if ((body.get() & 0xFF) == HillCodec.EV_SHOVE) onShove(HillCodec.readShove(body));
            return;
        }
        if (type != MsgType.SNAPSHOT) return;
        lastSnapshotBytes = body.limit() + Header.SIZE;
        HillCodec.Snapshot s = HillCodec.read(body);
        snapshots.add(s.serverTick(), RemoteDiscs.toCars(s.remotes()));
        clock.onSnapshot(s.serverTick(), System.nanoTime());
        if (s.serverTick() <= lastAppliedTick) return;
        lastAppliedTick = s.serverTick();
        if (s.phase() == HillCodec.PHASE_COUNTDOWN) countdownEnd = time + s.ticksLeft() * TICK_SECONDS;
        if (s.phase() == HillCodec.PHASE_RUNNING) {
            if (roundStart < 0) roundStart = time;
            roundEnd = time + s.ticksLeft() * TICK_SECONDS;
        }
        if (s.phase() == HillCodec.PHASE_DONE && phase != HillCodec.PHASE_DONE) onRoundOver();
        phase = s.phase();
        ticksLeft = s.ticksLeft();
        zoneTarget = s.zoneRadius() / 65536f;
        System.arraycopy(scores, 0, prevScores, 0, MAX);
        for (int id = 0; id < MAX; id++) if (s.remotes()[id] != null) scores[id] = s.remotes()[id].score();
        if (myId >= 0 && myId < MAX) scores[myId] = s.own().score;
        updateKing();
        if (predictor != null) predictor.reconcile(s.own(), s.lastProcessed());
    }

    /** The scores are the server's: whoever gained a point since the last snapshot holds the hill. */
    private void updateKing() {
        if (phase != HillCodec.PHASE_RUNNING) {
            king = -1;
            return;
        }
        int gainer = -1;
        for (int id : seats) if (id >= 0 && id < MAX && scores[id] > prevScores[id]) gainer = id;
        king = gainer;
        contested = gainer < 0 && playersInZone() > 1;
        if (king == myId && scores[myId] - lastChimeScore >= POINTS_PER_CHIME) {
            lastChimeScore = scores[myId];
            ctx.audio.play(Sfx.COIN, 0.35f, 1.1f);
        }
    }

    private int playersInZone() {
        int n = 0;
        for (int id : seats) {
            if (id < 0 || id >= MAX || !known[id] || respawning[id]) continue;
            if (Math.hypot(px[id] - ArenaSim.ARENA_X, py[id] - ArenaSim.ARENA_Y) <= zoneShown) n++;
        }
        return n;
    }

    private void onShove(HillCodec.Shove s) {
        if (s.victimId() >= MAX || s.shoverId() >= MAX) return;
        shovesSeen++;
        lastRewind = s.rewindTicks();
        maxRewind = Math.max(maxRewind, s.rewindTicks());
        int v = s.victimId();
        ghostAge[v] = 0;
        ghostX[v] = s.histX() / 65536f;
        ghostY[v] = s.histY() / 65536f;
        ghostRewind[v] = s.rewindTicks();
        float vx = known[v] ? px[v] : ghostX[v], vy = known[v] ? py[v] : ghostY[v];
        scene3d.flash(vx, vy);
        float[] q = fx(vx, vy);
        ctx.particles.burst(q[0], q[1], 18, 120, 320, -60, 0.4f, Color.WHITE, Palette.GOLD, Palette.player(colorOf(s.shoverId())));
        boolean mine = v == myId || s.shoverId() == myId;
        ctx.audio.play(Sfx.BOOM, mine ? 0.9f : 0.5f, 1.15f);
        if (mine) ctx.shake.shake(v == myId ? 7 : 4, 0.25f);
    }

    private void onRoundOver() {
        endAt = time;
        ctx.audio.play(Sfx.FINISH);
        int best = bestScore();
        StringBuilder names = new StringBuilder();
        for (int id : seats) {
            if (id < 0 || id >= MAX || scores[id] != best) continue;
            PlayerInfo p = info(id);
            if (names.length() > 0) names.append(" & ");
            names.append(p != null ? p.name().toUpperCase() : "P" + id);
        }
        ctx.banner.show("TIME! " + names + " WINS", Palette.GOLD, 1.6f);
        float[] q = fx(ArenaSim.ARENA_X, ArenaSim.ARENA_Y);
        ctx.particles.confetti(q[0], q[1], 90);
    }

    private int bestScore() {
        int best = Integer.MIN_VALUE;
        for (int id : seats) if (id >= 0 && id < MAX) best = Math.max(best, scores[id]);
        return best;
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
        if (Gdx.input.isKeyPressed(Input.Keys.SPACE)) b |= Buttons.ACTION;
        boolean wasReady = predictor.predicted.dashCooldown == 0;
        predictor.predict(b, phase == HillCodec.PHASE_RUNNING);
        if (wasReady && predictor.predicted.dashing() && predictor.predicted.dashCooldown == ArenaSim.DASH_COOLDOWN_TICKS) {
            ctx.audio.play(Sfx.SPIN, 0.5f, 1.6f);
        }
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

    private double renderTick() {
        return clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
    }

    @Override
    public void update(float delta) {
        time += delta;
        if (scene3d == null) return;
        scene3d.update(delta);
        for (int i = 0; i < MAX; i++) ghostAge[i] += delta;
        zoneShown += (zoneTarget - zoneShown) * (1f - (float) Math.exp(-ZONE_RATE * delta));
        countdownSounds();
        sampleRemotes();
        if (predictor != null) sampleOwn();
        contactSparks(delta);
    }

    private void countdownSounds() {
        if (phase != HillCodec.PHASE_COUNTDOWN || countdownEnd < 0) {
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
        double rt = renderTick();
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX) continue;
            if (!snapshots.sample(id, rt, pose)) {
                modes[id] = SnapshotBuffer.Mode.NONE;
                continue;
            }
            int flags = RemoteDiscs.flagsAt(snapshots, id, rt);
            setRespawning(id, (flags & HillCodec.FLAG_RESPAWNING) != 0);
            float dx = pose.x - px[id], dy = pose.y - py[id];
            if (!respawning[id]) {
                speed[id] = (float) Math.hypot(dx, dy) / Math.max(1e-3f, Gdx.graphics.getDeltaTime() * GameConstants.TICK_HZ);
                if (Math.hypot(dx, dy) > 0.05) heading[id] = MathUtils.atan2(dy, dx);
                px[id] = pose.x;
                py[id] = pose.y;
            }
            dashing[id] = (flags & HillCodec.FLAG_DASHING) != 0;
            known[id] = true;
            modes[id] = pose.mode;
        }
    }

    private void sampleOwn() {
        DiscState p = predictor.predicted;
        setRespawning(myId, p.respawning());
        if (!p.respawning()) {
            px[myId] = p.x / 65536f;
            py[myId] = p.y / 65536f;
        }
        float v = (float) Math.hypot(p.vx, p.vy) / 65536f;
        speed[myId] = v;
        if (v > 0.05f) heading[myId] = MathUtils.atan2(p.vy, p.vx);
        dashing[myId] = p.dashing();
        known[myId] = true;
    }

    /** Edges of the respawning flag start the fall and the drop-in animations. */
    private void setRespawning(int id, boolean now) {
        if (now == respawning[id]) return;
        respawning[id] = now;
        if (now) {
            fallStart[id] = time;
            fallX[id] = px[id];
            fallY[id] = py[id];
            if (id == myId) {
                ctx.audio.play(Sfx.LOSE, 0.6f, 1.3f);
                ctx.shake.shake(5, 0.3f);
            } else {
                ctx.audio.play(Sfx.BACK, 0.5f, 0.8f);
            }
        } else {
            dropStart[id] = time;
        }
    }

    /** Sparks when my disc touches another: the server pushes us apart a moment later. */
    private void contactSparks(float delta) {
        sparkCooldown -= delta;
        if (sparkCooldown > 0 || predictor == null || respawning[myId]) return;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || !known[id] || respawning[id]) continue;
            if (Math.hypot(px[id] - px[myId], py[id] - py[myId]) < CONTACT_PX) {
                sparkCooldown = SPARK_COOLDOWN;
                float mx = (px[id] + px[myId]) / 2, my = (py[id] + py[myId]) / 2;
                float[] q = fx(mx, my);
                ctx.particles.burst(q[0], q[1], 10, 80, 220, -100, 0.3f, Color.WHITE, Palette.VIOLET);
                ctx.audio.play(Sfx.THUD, 0.5f, 1.2f);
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

    // =====================================================================================
    // Drawing
    // =====================================================================================

    @Override
    public void render3D(GameRenderContext r, float alpha) {
        if (scene3d == null) return;
        float pulse = 0.5f + 0.5f * MathUtils.sin(time * 4f);
        scene3d.zone(zoneShown, pulse);
        float spread = 0;
        for (int id : seats) {
            if (id < 0 || id >= MAX || !known[id]) continue;
            float x = px[id], y = py[id];
            if (id == myId && predictor != null && !respawning[id]) {
                DiscState a = predictor.previous, c = predictor.predicted;
                x = MathUtils.lerp(a.x, c.x, alpha) / 65536f;
                y = MathUtils.lerp(a.y, c.y, alpha) / 65536f;
            }
            float height = 0, scale = 1;
            if (respawning[id]) {
                float t = time - fallStart[id];
                if (t > FALL_SECONDS) continue;
                height = -t * t * 16f;
                scale = 1f - 0.5f * t / FALL_SECONDS;
                x = fallX[id];
                y = fallY[id];
            } else {
                float t = time - dropStart[id];
                if (t < DROP_SECONDS) {
                    float k = 1f - t / DROP_SECONDS;
                    height = DROP_HEIGHT * k * k;
                }
            }
            PlayerInfo p = info(id);
            float glow = id == king ? 0.6f + 0.4f * pulse : 0f;
            scene3d.player(id, p != null ? p.avatarIdx() : id, colorOf(id), x, y, height, scale, heading[id], speed[id], dashing[id], glow);
            spread = Math.max(spread, (float) Math.hypot(x - ArenaSim.ARENA_X, y - ArenaSim.ARENA_Y));
        }
        if (ctx.debug.debug) {
            if (predictor != null && predictor.hasAuthoritative && !predictor.lastAuthoritative.respawning()) {
                scene3d.ghost(predictor.lastAuthoritative.x / 65536f, predictor.lastAuthoritative.y / 65536f);
            }
            for (int v = 0; v < MAX; v++) {
                if (ghostAge[v] < REWIND_GHOST_SECONDS) scene3d.rewindGhost(v, ghostX[v], ghostY[v], 1f - ghostAge[v] / REWIND_GHOST_SECONDS);
            }
        }
        boolean focus = predictor != null && !respawning[myId];
        scene3d.camera(px[Math.max(0, myId) % MAX], py[Math.max(0, myId) % MAX], focus, spread, Gdx.graphics.getDeltaTime());
        scene3d.render(0, 0);
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        // the world is 3D (render3D); nothing 2D under the HUD
    }

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        if (scene3d == null) return;
        b.setColor(Color.WHITE);
        b.draw(r.tex.vignette, 0, 0, VIEW_W, VIEW_H);
        drawNameTags(b);
        drawTopBar(b);
        drawChips(b);
        drawDashMeter(b);
        drawCountdown(b);
        if (predictor != null && respawning[myId] && phase == HillCodec.PHASE_RUNNING) {
            ctx.fonts.drawCentered(b, FontStyle.RACE_24, "FELL OFF!  -" + ArenaSim.FALL_PENALTY, 480, 300, Palette.DANGER);
        }
    }

    /** Name and score floating over every pet: the scores "around the arena". */
    private void drawNameTags(Batch b) {
        for (int id : seats) {
            if (id < 0 || id >= MAX || !known[id] || respawning[id]) continue;
            Scene3D.toWorld(px[id], py[id], LABEL_HEIGHT, w3);
            if (!ctx.scene.toScreen(w3, s2)) continue;
            PlayerInfo p = info(id);
            Color c = Palette.player(colorOf(id));
            sb.setLength(0);
            sb.append(scores[id]);
            float w = Math.max(44, ctx.fonts.width(FontStyle.BODY_16, sb) + 18);
            b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.78f));
            ctx.tex.roundedPatch(8).draw(b, s2.x - w / 2, s2.y - 2, w, 22);
            b.setColor(Color.WHITE);
            ctx.fonts.draw(b, FontStyle.BODY_16, sb, s2.x, s2.y + 15, id == king ? Palette.GOLD : Palette.TEXT, Align.center);
            if (p != null) ctx.fonts.draw(b, FontStyle.MONO_14, id == myId ? "YOU" : shortName(p.name()), s2.x, s2.y + 34, c, Align.center);
        }
    }

    private static String shortName(String n) {
        return n.length() > 8 ? n.substring(0, 8) : n;
    }

    private void drawTopBar(Batch b) {
        b.setColor(tmp.set(0, 0, 0, 0.55f));
        b.draw(ctx.tex.white, 0, 500, 960, 40);
        b.setColor(Color.WHITE);
        float left = phase == HillCodec.PHASE_RUNNING && roundEnd >= 0 ? Math.max(0, roundEnd - time)
                : phase == HillCodec.PHASE_DONE ? 0 : ArenaSim.ROUND_TICKS * TICK_SECONDS;
        int secs = (int) Math.ceil(left);
        String clock = secs / 60 + ":" + (secs % 60 < 10 ? "0" : "") + secs % 60;
        ctx.fonts.draw(b, FontStyle.RACE_24, clock, 480, 530, secs <= 10 && phase == HillCodec.PHASE_RUNNING ? Palette.DANGER : Palette.TEXT, Align.center);
        String status;
        Color sc;
        if (phase != HillCodec.PHASE_RUNNING) {
            status = phase == HillCodec.PHASE_DONE ? "TIME!" : "HOLD THE ZONE ALONE";
            sc = Palette.GOLD;
        } else if (king >= 0) {
            PlayerInfo p = info(king);
            status = (king == myId ? "YOU HOLD" : (p != null ? p.name().toUpperCase() : "?") + " HOLDS") + " THE HILL";
            sc = Palette.player(colorOf(king));
        } else if (contested) {
            status = "CONTESTED!";
            sc = Palette.CTA;
        } else {
            status = "THE HILL IS FREE";
            sc = Palette.TEXT_MUTED;
        }
        ctx.fonts.draw(b, FontStyle.BODY_16, status, 20, 527, sc, Align.left);
        ctx.fonts.draw(b, FontStyle.BODY_16, "ZONE " + Math.round(zoneShown) + " px", 940, 527, Palette.GOLD, Align.right);
    }

    private void drawChips(Batch b) {
        float x = 480 - seats.length * 118 / 2f + 4;
        int best = bestScore();
        for (int id : seats) {
            PlayerInfo p = info(id);
            if (p == null || id < 0 || id >= MAX) continue;
            boolean leader = scores[id] == best && best > 0;
            b.setColor(tmp.set(leader ? Palette.PANEL_LIGHT : Palette.PANEL).mul(1, 1, 1, 0.85f));
            ctx.tex.roundedPatch(10).draw(b, x, 10, 110, 30);
            if (id == king) {
                b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, 0.35f + 0.25f * MathUtils.sin(time * 8)));
                ctx.tex.roundedPatch(10).draw(b, x, 10, 110, 3);
            }
            BadgeRenderer.draw(b, ctx.tex, p.colorIdx(), x + 16, 25, 14, Palette.player(p.colorIdx()));
            ctx.fonts.draw(b, FontStyle.BODY_16, String.valueOf(scores[id]), x + 30, 32, leader ? Palette.GOLD : Palette.TEXT, Align.left);
            ctx.fonts.draw(b, FontStyle.BODY_16, p.name().length() > 5 ? p.name().substring(0, 5) : p.name(), x + 104, 32, Palette.TEXT_MUTED, Align.right);
            x += 118;
        }
        b.setColor(Color.WHITE);
    }

    private void drawDashMeter(Batch b) {
        if (predictor == null) return;
        int cd = predictor.predicted.dashCooldown;
        float k = 1f - cd / (float) ArenaSim.DASH_COOLDOWN_TICKS;
        float w = 150, x = 480 - w / 2, y = 50;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.8f));
        b.draw(ctx.tex.white, x, y, w, 8);
        b.setColor(cd == 0 ? Palette.GOLD : tmp.set(Palette.TEXT_MUTED));
        b.draw(ctx.tex.white, x, y, w * k, 8);
        b.setColor(Color.WHITE);
        ctx.fonts.draw(b, FontStyle.MONO_14, cd == 0 ? "SPACE  DASH READY" : "DASH", 480, y + 24, cd == 0 ? Palette.GOLD : Palette.TEXT_MUTED, Align.center);
    }

    private void drawCountdown(Batch b) {
        if (countdownEnd < 0) return;
        float left = countdownEnd - time;
        String text;
        Color c;
        float frac;
        if (phase == HillCodec.PHASE_COUNTDOWN && left > 0) {
            int n = (int) Math.ceil(left);
            if (n > 3) return;
            text = String.valueOf(n);
            c = n == 3 ? Palette.CTA : n == 2 ? Palette.GOLD : Palette.SUCCESS;
            frac = n - left;
        } else if (roundStart >= 0 && time - roundStart < 0.8f) {
            text = "GO!";
            c = Palette.SUCCESS;
            frac = (time - roundStart) / 0.8f;
        } else {
            return;
        }
        float scale = 1.6f - 0.6f * Interpolation.swingOut.apply(Math.min(1f, frac * 2));
        var font = ctx.fonts.get(FontStyle.RACE_96);
        float old = font.getData().scaleX;
        font.getData().setScale(old * scale);
        ctx.fonts.drawCentered(b, FontStyle.RACE_96, text, 480, 300, c);
        font.getData().setScale(old);
    }

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        if (scene3d == null) return;
        if (predictor != null && predictor.hasAuthoritative) {
            DiscState g = predictor.lastAuthoritative;
            float[] q = fx(g.x / 65536f, g.y / 65536f);
            r.fonts.draw(b, FontStyle.MONO_14, "server  Δ " + oneDecimal(predictor.lastCorrectionPx) + " px", q[0] + 22, q[1] + 6, Palette.DIAGNOSTIC, Align.left);
        }
        for (int v = 0; v < MAX; v++) {
            if (ghostAge[v] >= REWIND_GHOST_SECONDS) continue;
            float[] q = fx(ghostX[v], ghostY[v]);
            r.fonts.draw(b, FontStyle.MONO_14, "rewind " + ghostRewind[v] + " t", q[0], q[1] - 22, Palette.DIAGNOSTIC, Align.center);
        }
        double rt = renderTick();
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || modes[id] == null || modes[id] == SnapshotBuffer.Mode.NONE) continue;
            float[] q = fx(px[id], py[id]);
            int depth = snapshots.bufferDepth(id, rt);
            for (int i = 0; i < 4; i++) {
                b.setColor(i < depth ? Palette.DIAGNOSTIC : tmp.set(Palette.DIAGNOSTIC).mul(1, 1, 1, 0.25f));
                b.draw(r.tex.white, q[0] - 14 + i * 7, q[1] - 30, 5, 5);
            }
            if (modes[id] != SnapshotBuffer.Mode.INTERPOLATING) {
                r.fonts.draw(b, FontStyle.MONO_14, modes[id].name().toLowerCase(), q[0], q[1] - 38, Palette.DIAGNOSTIC, Align.center);
            }
        }
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        b.draw(r.tex.white, 690, 60, 260, 128);
        b.setColor(Color.WHITE);
        float y = 178;
        r.fonts.draw(b, FontStyle.MONO_14, "interp delay " + Math.round(interpDelay * MS_PER_TICK) + " ms", 700, y, Palette.DIAGNOSTIC, Align.left);
        if (predictor != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "pending inputs " + predictor.pendingCount(), 700, y - 18, Palette.TEXT, Align.left);
            r.fonts.draw(b, FontStyle.MONO_14, "corr " + oneDecimal(predictor.lastCorrectionPx) + " / max " + oneDecimal(predictor.maxCorrectionPx) + " px", 700, y - 36, Palette.TEXT, Align.left);
        }
        r.fonts.draw(b, FontStyle.MONO_14, "snapshot " + lastSnapshotBytes + " B", 700, y - 54, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "shoves " + shovesSeen + "  rewind " + (lastRewind < 0 ? "-" : lastRewind + " t") + " max " + maxRewind, 700, y - 72, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "collisions not predicted", 700, y - 90, Palette.TEXT_MUTED, Align.left);
    }

    private static String oneDecimal(float v) {
        return String.valueOf(Math.round(v * 10) / 10f);
    }

    // =====================================================================================
    // Diagnostics hooks
    // =====================================================================================

    private int extrapolatingCount() {
        int n = 0;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || modes[id] == null) continue;
            if (modes[id] != SnapshotBuffer.Mode.INTERPOLATING && modes[id] != SnapshotBuffer.Mode.NONE) n++;
        }
        return n;
    }

    private int minBufferDepth() {
        double rt = renderTick();
        int min = Integer.MAX_VALUE;
        for (int id : seats) if (id != myId) min = Math.min(min, snapshots.bufferDepth(id, rt));
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    @Override
    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) {
        if (predictor != null) {
            line2.append("pred ").append(oneDecimal(predictor.lastCorrectionPx)).append(" px  max ")
                    .append(oneDecimal(predictor.maxCorrectionPx)).append(" px  rewind ").append(lastRewind < 0 ? "-" : String.valueOf(lastRewind));
        }
        line3.append("buf ").append(minBufferDepth()).append("  delay ").append(Math.round(interpDelay * MS_PER_TICK))
                .append(" ms  extrap ").append(extrapolatingCount()).append("  shoves ").append(shovesSeen);
        return true;
    }

    @Override
    public Object[] csvExtras() {
        return new Object[] {
                predictor != null ? predictor.lastCorrectionPx : null,
                predictor != null ? predictor.maxCorrectionPx : null,
                predictor != null ? predictor.pendingCount() : null,
                minBufferDepth(), extrapolatingCount(), lastSnapshotBytes, 0,
                Math.round(interpDelay * MS_PER_TICK)};
    }

    @Override public Actor buildUi(Skin skin) { return null; }

    @Override
    public void dispose() {
        ctx.scene.clearPointLights();
        ctx.audio.music(AssetPaths.MUSIC_LOBBY);
    }
}
