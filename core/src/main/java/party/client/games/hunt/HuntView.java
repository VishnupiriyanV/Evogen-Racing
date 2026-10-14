package party.client.games.hunt;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.client.three.Scene3D;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.hunt.HuntCodec;
import party.common.game.hunt.HuntSnapshot;
import party.common.game.hunt.HuntState;
import party.common.game.race.Buttons;
import party.common.game.race.RaceCodec;
import party.common.net.Header;
import party.common.net.MsgType;
import party.netclient.ClientModel;
import party.netclient.ServerClock;
import party.netclient.hunt.HuntPredictor;
import party.netclient.hunt.HuntSnapshots;

/**
 * Shadow Hunt on the client (docs/games/50 §5). My own pet is predicted; the others come only from
 * what the server chose to send me, interpolated a little in the past. Someone who leaves my sight
 * is simply missing from the next snapshot: they fade out where I last saw them.
 */
public final class HuntView implements ClientMinigame {
    private static final int MAX = GameConstants.MAX_PLAYERS;
    private static final int INTERP_DELAY_TICKS = 3;
    private static final float TICK_SECONDS = 1f / GameConstants.TICK_HZ;
    private static final float MS_PER_TICK = 1000f / GameConstants.TICK_HZ;
    private static final float FADE_IN = 6f, FADE_OUT = 3f;
    private static final float SCAN_PULSE_SECONDS = 1.1f;
    private static final float HUD_REFRESH = 0.25f;
    private static final Color HUNTER_RED = Color.valueOf("FF5A3C"), HIDER_GREEN = Color.valueOf("5BC98D");

    private final GameRenderContext ctx;
    private final HuntPredictor predictor = new HuntPredictor();
    private final HuntSnapshots snapshots = new HuntSnapshots();
    private final ServerClock clock = new ServerClock();
    private final HuntSnapshots.Pose pose = new HuntSnapshots.Pose();
    private final ByteBuffer out = ByteBuffer.allocate(16);
    private final int[] seqs = new int[3], buttons = new int[3];
    private final float[] rx = new float[MAX], ry = new float[MAX], rh = new float[MAX], alpha = new float[MAX];
    private final int[] rflags = new int[MAX];
    private final boolean[] seenEver = new boolean[MAX];
    private final Vector3 w3 = new Vector3();
    private final Vector2 s2 = new Vector2();
    private final Color tmp = new Color();
    private final StringBuilder timerText = new StringBuilder();

    private HuntScene3D scene3d;
    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private float time;
    private int lastAppliedTick = Integer.MIN_VALUE;
    private int phase = HuntCodec.PHASE_COUNTDOWN;
    private int ticksLeft;
    private int role = -1;
    private int moodRole = -1;
    private int hunterId = -1;
    private int scanCooldown, scanTicks;
    private int aliveMask = 0xF;
    private float scanStart = -10;
    private float scanX, scanY;
    private boolean scanOriginKnown;
    private int lastCount, lastBytes, undecodable;
    private long bytesSum, snapshotsCounted;
    private float hudTimer;
    private boolean announcedRole, announcedEnd, announcedGo;
    private float renderAlpha;
    private final float[] ownPoseOut = new float[3];

    public HuntView(GameRenderContext ctx) {
        this.ctx = ctx;
    }

    @Override public MinigameId id() { return MinigameId.SHADOW_HUNT; }
    @Override public boolean drawsOwnBackground() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        ticksLeft = countdownTicks;
    }

    // =====================================================================================
    // Network
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        if (type == MsgType.EVENT) {
            if ((body.get() & 0xFF) == HuntCodec.EV_TAGGED) {
                int[] t = HuntCodec.readTagged(body);
                onTagged(t[0], t[1]);
            }
            return;
        }
        if (type != MsgType.SNAPSHOT) return;
        int bytes = body.limit() + Header.SIZE;
        HuntSnapshot s;
        try {
            s = HuntCodec.read(body);
        } catch (RuntimeException e) {
            undecodable++;
            return;
        }
        snapshots.add(s);
        clock.onSnapshot(s.serverTick, System.nanoTime());
        if (s.serverTick <= lastAppliedTick) return;
        lastAppliedTick = s.serverTick;
        lastBytes = bytes;
        bytesSum += bytes;
        snapshotsCounted++;
        lastCount = s.count;
        phase = s.phase;
        ticksLeft = s.ticksLeft;
        role = s.role;
        hunterId = s.hunterId;
        aliveMask = s.aliveMask;
        scanCooldown = s.scanCooldown;
        if (s.scanTicks > 0 && scanTicks == 0) onScan(s);
        scanTicks = s.scanTicks;
        predictor.setRole(role == HuntCodec.ROLE_HUNTER);
        predictor.reconcile(s.own, s.lastProcessed, phase == HuntCodec.PHASE_RUNNING);
    }

    private void onScan(HuntSnapshot s) {
        scanStart = time;
        if (role == HuntCodec.ROLE_HUNTER) {
            scanX = s.own.x / 65536f;
            scanY = s.own.y / 65536f;
            scanOriginKnown = true;
        } else {
            int i = s.indexOf(s.hunterId);
            scanOriginKnown = i >= 0;
            if (scanOriginKnown) {
                scanX = s.qx[i] / (float) HuntCodec.POS_SCALE;
                scanY = s.qy[i] / (float) HuntCodec.POS_SCALE;
            }
            ctx.toasts.show("The hunter scanned: you are seen!", Palette.GOLD);
        }
        ctx.audio.play(Sfx.CHECKPOINT, 0.8f, 0.7f);
    }

    private void onTagged(int hunter, int hider) {
        if (hider < 0 || hider >= MAX) return;
        aliveMask &= ~(1 << hider);
        float x, y;
        if (hider == myId && predictor.hasAuthoritative) {
            x = predictor.predicted.x / 65536f;
            y = predictor.predicted.y / 65536f;
        } else {
            x = rx[hider];
            y = ry[hider];
        }
        if (hider == myId || alpha[hider] > 0.05f) {
            float[] q = fx(x, y);
            ctx.particles.burst(q[0], q[1], 40, 80, 320, -60, 0.8f, Palette.GOLD, Color.WHITE, playerColor(hunter));
        }
        ctx.audio.play(Sfx.BOOM);
        ctx.shake.shake(hider == myId || hunter == myId ? 7 : 3, 0.35f);
        if (hider == myId) {
            ctx.banner.show("TAGGED! YOU ARE A GHOST", Palette.TEXT_MUTED, 1.4f);
            ctx.flash.trigger(0.5f, 0.4f);
        } else if (hunter == myId) {
            ctx.banner.show("GOTCHA!", HUNTER_RED, 0.9f);
        } else {
            ctx.toasts.show(name(hunter) + " tagged " + name(hider), playerColor(hider));
        }
    }

    // =====================================================================================
    // Input (30 Hz)
    // =====================================================================================

    @Override
    public void fixedTick() {
        if (ctx.session() == null) return;
        int b = 0;
        if (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)) b |= Buttons.THROTTLE;
        if (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)) b |= Buttons.BRAKE;
        if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) b |= Buttons.LEFT;
        if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) b |= Buttons.RIGHT;
        if (Gdx.input.isKeyPressed(Input.Keys.SPACE)) b |= Buttons.ACTION;
        predictor.predict(b, phase == HuntCodec.PHASE_RUNNING);
        int n = predictor.recentInputs(seqs, buttons);
        out.clear();
        out.put((byte) id().code);
        RaceCodec.writeInput(out, seqs, buttons, n);
        byte[] bytes = new byte[out.position()];
        System.arraycopy(out.array(), 0, bytes, 0, bytes.length);
        ctx.session().sendInput(bytes);
    }

    // =====================================================================================
    // Update
    // =====================================================================================

    @Override
    public void update(float delta) {
        time += delta;
        hudTimer -= delta;
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - INTERP_DELAY_TICKS : 0;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX) continue;
            if (snapshots.sample(id, renderTick, pose)) {
                rx[id] = pose.x;
                ry[id] = pose.y;
                rh[id] = pose.heading;
                rflags[id] = pose.flags;
                seenEver[id] = true;
                alpha[id] = Math.min(1, alpha[id] + FADE_IN * delta);
            } else {
                alpha[id] = Math.max(0, alpha[id] - FADE_OUT * delta);
            }
        }
        announcements();
    }

    private void announcements() {
        if (!announcedRole && role >= 0) {
            announcedRole = true;
            boolean hunter = role == HuntCodec.ROLE_HUNTER;
            ctx.banner.show(hunter ? "YOU ARE THE HUNTER" : "HIDE FROM " + name(hunterId).toUpperCase(),
                    hunter ? HUNTER_RED : HIDER_GREEN, 1.6f);
        }
        if (!announcedGo && phase == HuntCodec.PHASE_RUNNING) {
            announcedGo = true;
        }
        if (!announcedEnd && phase == HuntCodec.PHASE_DONE) {
            announcedEnd = true;
            boolean allTagged = hidersLeft() == 0;
            ctx.banner.show(allTagged ? "ALL HIDERS TAGGED" : "THE HIDERS SURVIVE", allTagged ? HUNTER_RED : HIDER_GREEN, 1.6f);
            boolean won = role == HuntCodec.ROLE_HUNTER ? allTagged : !allTagged && (aliveMask & (1 << myId)) != 0;
            ctx.audio.play(won ? Sfx.WIN : Sfx.LOSE);
        }
    }

    private int hidersLeft() {
        int n = 0;
        for (int id : seats) if (id != hunterId && id >= 0 && id < MAX && (aliveMask & (1 << id)) != 0) n++;
        return n;
    }

    // =====================================================================================
    // 3D
    // =====================================================================================

    @Override
    public void render3D(GameRenderContext r, float a) {
        renderAlpha = a;
        if (scene3d == null) scene3d = new HuntScene3D(ctx.scene, ctx.models, ctx.avatars3d);
        if (role >= 0 && moodRole != role) {
            moodRole = role;
            scene3d.setNight(role == HuntCodec.ROLE_HUNTER);
        }
        boolean flashlightDrawn = false;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || alpha[id] <= 0.01f || !seenEver[id]) continue;
            boolean isHunter = (rflags[id] & HuntCodec.F_HUNTER) != 0;
            scene3d.placePet(id, avatarOf(id), colorOf(id), rx[id], ry[id], rh[id], alpha[id],
                    (rflags[id] & HuntCodec.F_GHOST) != 0, isHunter, (rflags[id] & HuntCodec.F_SCANNED) != 0, time);
            if (isHunter) {
                scene3d.flashlight(rx[id], ry[id], rh[id], playerColor(id), alpha[id]);
                flashlightDrawn = true;
            }
        }
        if (predictor.hasAuthoritative) {
            float[] own = ownPose(a);
            boolean hunter = role == HuntCodec.ROLE_HUNTER;
            scene3d.placePet(myId, avatarOf(myId), colorOf(myId), own[0], own[1], own[2], 1f,
                    predictor.predicted.ghost, hunter, false, time);
            if (hunter) {
                scene3d.flashlight(own[0], own[1], own[2], playerColor(myId), 1f);
                flashlightDrawn = true;
            }
            scene3d.follow(own[0], own[1], Gdx.graphics.getDeltaTime());
        } else {
            scene3d.overview();
        }
        if (!flashlightDrawn) scene3d.hideFlashlight();
        float progress = (time - scanStart) / SCAN_PULSE_SECONDS;
        if (scanOriginKnown && progress <= 1) scene3d.scanPulse(scanX, scanY, progress);
        else scene3d.scanPulse(0, 0, -1);
        scene3d.render(0, 0);
    }

    /** My pet between the previous and current predicted states. */
    private float[] ownPose(float a) {
        HuntState p = predictor.previous, c = predictor.predicted;
        ownPoseOut[0] = MathUtils.lerp(p.x, c.x, a) / 65536f;
        ownPoseOut[1] = MathUtils.lerp(p.y, c.y, a) / 65536f;
        int dh = (short) (c.heading - p.heading);
        ownPoseOut[2] = (p.heading + dh * a) / 65536f * MathUtils.PI2;
        return ownPoseOut;
    }

    @Override
    public void drawWorld(GameRenderContext r, float a) {
        renderAlpha = a; // the world is 3D (render3D)
    }

    // =====================================================================================
    // HUD
    // =====================================================================================

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        b.setColor(Color.WHITE);
        b.draw(r.tex.vignette, 0, 0, 960, 540);
        if (role == HuntCodec.ROLE_HUNTER) {
            // the hunter's night is darker at the edges
            b.setColor(tmp.set(0, 0, 0, 0.35f));
            b.draw(r.tex.vignette, -60, -40, 1080, 620);
        }
        drawLabels(b);
        drawTopBar(b);
        drawScanUi(b);
        drawCountdown(b);
        b.setColor(Color.WHITE);
    }

    private void drawTopBar(Batch b) {
        b.setColor(tmp.set(0, 0, 0, 0.6f));
        b.draw(ctx.tex.white, 0, 500, 960, 40);
        b.setColor(Color.WHITE);
        String roleText;
        Color roleColor;
        if (role < 0) {
            roleText = "SHADOW HUNT";
            roleColor = Palette.TEXT;
        } else if (role == HuntCodec.ROLE_HUNTER) {
            roleText = "HUNTER";
            roleColor = HUNTER_RED;
        } else if (predictor.predicted.ghost) {
            roleText = "GHOST";
            roleColor = Palette.TEXT_MUTED;
        } else {
            roleText = "HIDER";
            roleColor = HIDER_GREEN;
        }
        ctx.fonts.draw(b, FontStyle.RACE_24, roleText, 20, 530, roleColor, Align.left);
        if (hudTimer <= 0) {
            hudTimer = HUD_REFRESH;
            int secs = phase == HuntCodec.PHASE_RUNNING ? (ticksLeft + GameConstants.TICK_HZ - 1) / GameConstants.TICK_HZ : phase == HuntCodec.PHASE_DONE ? 0 : 90;
            timerText.setLength(0);
            timerText.append(secs / 60).append(':').append(secs % 60 < 10 ? "0" : "").append(secs % 60);
        }
        Color tc = phase == HuntCodec.PHASE_RUNNING && ticksLeft < 10 * GameConstants.TICK_HZ ? Palette.DANGER : Palette.TEXT;
        ctx.fonts.draw(b, FontStyle.RACE_24, timerText, 480, 530, tc, Align.center);
        int total = Math.max(0, seats.length - 1);
        ctx.fonts.draw(b, FontStyle.BODY_16, "HIDERS LEFT", 860, 526, Palette.TEXT_MUTED, Align.right);
        ctx.fonts.draw(b, FontStyle.RACE_24, hidersLeft() + "/" + total, 940, 530, Palette.GOLD, Align.right);
    }

    private void drawScanUi(Batch b) {
        if (role == HuntCodec.ROLE_HUNTER) {
            float x = 380, y = 24, w = 200, h = 14;
            float frac = scanTicks > 0 ? 1 : 1 - Math.min(1f, scanCooldown / 300f);
            b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
            ctx.tex.roundedPatch(6).draw(b, x - 8, y - 8, w + 16, h + 34);
            b.setColor(tmp.set(scanCooldown == 0 ? Palette.GOLD : Palette.STROKE));
            b.draw(ctx.tex.white, x, y, w * frac, h);
            b.setColor(Color.WHITE);
            String label = scanTicks > 0 ? "SCANNING" : scanCooldown == 0 ? "SCAN READY  [SPACE]"
                    : "SCAN " + (scanCooldown / GameConstants.TICK_HZ + 1) + " s";
            ctx.fonts.draw(b, FontStyle.BODY_16, label, 480, y + h + 18, scanCooldown == 0 ? Palette.GOLD : Palette.TEXT_MUTED, Align.center);
        } else if (role == HuntCodec.ROLE_HIDER && scanTicks > 0 && (time * 4 % 1) < 0.6f) {
            ctx.fonts.draw(b, FontStyle.RACE_24, "SCANNED! MOVE!", 480, 60, Palette.GOLD, Align.center);
        }
    }

    /** Names over the players I can see. */
    private void drawLabels(Batch b) {
        if (scene3d == null) return;
        for (int id : seats) {
            float x, y, a;
            if (id == myId) {
                if (!predictor.hasAuthoritative) continue;
                float[] own = ownPose(renderAlpha);
                x = own[0];
                y = own[1];
                a = 1;
            } else {
                if (id < 0 || id >= MAX || alpha[id] <= 0.05f || !seenEver[id]) continue;
                x = rx[id];
                y = ry[id];
                a = alpha[id];
            }
            Scene3D.toWorld(x, y, 2.1f, w3);
            if (!ctx.scene.toScreen(w3, s2)) continue;
            Color c = tmp.set(playerColor(id));
            c.a = a;
            String label = id == hunterId ? name(id) + " • HUNTER" : name(id);
            ctx.fonts.draw(b, FontStyle.BODY_16, label, s2.x, s2.y, c, Align.center);
        }
    }

    private void drawCountdown(Batch b) {
        if (phase != HuntCodec.PHASE_COUNTDOWN || ticksLeft <= 0) return;
        int n = (ticksLeft + GameConstants.TICK_HZ - 1) / GameConstants.TICK_HZ;
        if (n > 3) return;
        ctx.fonts.drawCentered(b, FontStyle.RACE_96, String.valueOf(n), 480, 300, n == 1 ? Palette.SUCCESS : Palette.GOLD);
    }

    // =====================================================================================
    // Debug (F4): the interest-management numbers
    // =====================================================================================

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        int others = Math.max(0, seats.length - 1);
        int unfiltered = noFilterBytes();
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.88f));
        b.draw(r.tex.white, 650, 60, 300, 150);
        b.setColor(Color.WHITE);
        float y = 196;
        ctx.fonts.draw(b, FontStyle.MONO_14, "INTEREST MANAGEMENT", 662, y, Palette.DIAGNOSTIC, Align.left);
        ctx.fonts.draw(b, FontStyle.MONO_14, "entities this tick  " + lastCount + " / " + others, 662, y - 20, Palette.TEXT, Align.left);
        ctx.fonts.draw(b, FontStyle.MONO_14, "snapshot  " + lastBytes + " B", 662, y - 38, Palette.TEXT, Align.left);
        String vs = lastCount == others ? "no-filter " + unfiltered + " B (same: all visible)"
                : "no-filter " + unfiltered + " B (-" + Math.round(100f * (unfiltered - lastBytes) / unfiltered) + "%)";
        ctx.fonts.draw(b, FontStyle.MONO_14, vs, 662, y - 56, Palette.DIAGNOSTIC, Align.left);
        long avg = snapshotsCounted == 0 ? 0 : bytesSum / snapshotsCounted;
        ctx.fonts.draw(b, FontStyle.MONO_14, "avg " + avg + " B  (" + Math.round(avg * GameConstants.TICK_HZ * 8 / 1000f) + " kbit/s)", 662, y - 74, Palette.TEXT, Align.left);
        ctx.fonts.draw(b, FontStyle.MONO_14, "pred corr " + oneDecimal(predictor.lastCorrectionPx) + " / max "
                + oneDecimal(predictor.maxCorrectionPx) + " px", 662, y - 92, Palette.TEXT, Align.left);
        ctx.fonts.draw(b, FontStyle.MONO_14, "pending " + predictor.pendingCount() + "  delay "
                + Math.round(INTERP_DELAY_TICKS * MS_PER_TICK) + " ms", 662, y - 110, Palette.TEXT, Align.left);
        ctx.fonts.draw(b, FontStyle.MONO_14, "hidden data is never sent", 662, y - 128, Palette.TEXT_MUTED, Align.left);
    }

    /** What the last snapshot would have weighed with --hunt-no-filter: same codec, every other player. */
    private int noFilterBytes() {
        int others = Math.max(0, seats.length - 1);
        return lastBytes + (others - lastCount) * HuntCodec.ENTITY_BYTES;
    }

    private static String oneDecimal(float v) {
        return String.valueOf(Math.round(v * 10) / 10f);
    }

    @Override
    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) {
        line2.append("pred ").append(oneDecimal(predictor.lastCorrectionPx)).append(" px  max ")
                .append(oneDecimal(predictor.maxCorrectionPx)).append(" px");
        line3.append("seen ").append(lastCount).append('/').append(Math.max(0, seats.length - 1))
                .append("  snap ").append(lastBytes).append(" B  (all ").append(noFilterBytes()).append(" B)");
        return true;
    }

    @Override
    public Object[] csvExtras() {
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - INTERP_DELAY_TICKS : 0;
        return new Object[] {predictor.lastCorrectionPx, predictor.maxCorrectionPx, predictor.pendingCount(),
                snapshots.depth(renderTick), 0, lastBytes, undecodable, Math.round(INTERP_DELAY_TICKS * MS_PER_TICK)};
    }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    private final float[] fxOut = new float[2];

    /** Sim pixels -> screen position in the 3D view (particles are screen-space). */
    private float[] fx(float simX, float simY) {
        Scene3D.toWorld(simX, simY, 0.6f, w3);
        ctx.scene.toScreen(w3, s2);
        fxOut[0] = s2.x;
        fxOut[1] = s2.y;
        return fxOut;
    }

    private String name(int id) {
        PlayerInfo p = model == null ? null : model.players.get(id);
        return p != null ? p.name() : "P" + id;
    }

    private int colorOf(int id) {
        PlayerInfo p = model == null ? null : model.players.get(id);
        return p != null ? p.colorIdx() : Math.floorMod(id, MAX);
    }

    private int avatarOf(int id) {
        PlayerInfo p = model == null ? null : model.players.get(id);
        return p != null ? p.avatarIdx() : id;
    }

    private Color playerColor(int id) {
        return Palette.player(colorOf(id));
    }

    @Override public Actor buildUi(Skin skin) { return null; }

    @Override
    public void dispose() {
        if (scene3d != null) scene3d.dispose();
    }
}
