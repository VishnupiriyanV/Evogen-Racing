package party.client.games.roulette;

import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import party.client.fx.BadgeRenderer;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.AssetPaths;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.client.services.UiSkin;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.util.Log;
import party.netclient.ClientModel;
import party.netclient.roulette.RouletteVerifier;

/**
 * Russian Roulette on the client (docs/games/10 §7). It only animates what the server says, and
 * checks every revealed cylinder with RouletteVerifier.
 */
public final class RouletteView implements ClientMinigame {
    private static final float TABLE_X = 480, TABLE_Y = 255, TABLE_RX = 300, TABLE_RY = 170;
    private static final float CYL_R = 82, HOLE_R = 17, HOLE_DIST = 48, PIN_R = 10;
    private static final float AVATAR = 88, TIMER_R = 54;
    private static final float[][] SEAT_POS = {{480, 70}, {130, 255}, {480, 445}, {830, 255}};
    private static final Color FELT = Color.valueOf("123B36"), FELT_EDGE = Color.valueOf("0C2724");
    private static final Color RIM = Color.valueOf("3A2A44");
    private static final Color CYL_LIGHT = Color.valueOf("9AA0B4"), CYL_DARK = Color.valueOf("4B4F60");
    private static final int GRADIENT_STEPS = 40;
    private static final float CLICK_ROT = 0.35f, SPIN_ROT = 1.1f, BANG_FLASH = 0.3f;
    private static final float VERIFIED_SHOW = 3f;

    private final GameRenderContext ctx;
    private final UiSkin ui;
    private final RouletteVerifier verifier = new RouletteVerifier();
    private final SecureRandom secure = new SecureRandom();
    private final ByteBuffer out = ByteBuffer.allocate(64);
    private final Color tmp = new Color(), tmp2 = new Color();
    private final TextureRegion glowRegion, triangle;

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private int mySeat;
    private float time;

    // game state as told by the server
    private int cylinderNo;
    private final List<Integer> alive = new ArrayList<>();
    private final Set<Integer> out_ = new HashSet<>();
    private int actor = RouletteCodec.NO_ACTOR;
    private int actorSpinsLeft;
    private int shotsSinceSpin;
    private float promptAt = -100, turnSeconds;
    private int winner = -1;
    private float winnerAt;

    // animation
    private int chamberCount;          // unwrapped chamber position, for a continuous rotation
    private float rotFrom, rotTo, rotStart, rotDuration;
    private final List<RouletteCodec.PullResult> pendingResults = new ArrayList<>();
    private float resultsBlockedUntil;
    private float clickTextAt = -100, bangAt = -100;
    private final float[] outAt = new float[GameConstants.MAX_PLAYERS];
    private int bulletGlow = -1;
    private float bulletGlowAt = -100;

    // fairness badge
    private String badge = "";
    private Color badgeColor = Palette.TEXT_MUTED;
    private float verifiedAt = -100;
    private boolean tampered;
    private RouletteVerifier.Result lastResult;
    private byte[] lastSeed;

    private TextButton pullButton, spinButton;

    public RouletteView(GameRenderContext ctx, UiSkin ui) {
        this.ctx = ctx;
        this.ui = ui;
        glowRegion = new TextureRegion(ctx.tex.glow);
        triangle = new TextureRegion(ctx.tex.badges[0]);
        java.util.Arrays.fill(outAt, -100);
    }

    @Override public MinigameId id() { return MinigameId.ROULETTE; }
    @Override public boolean drawsOwnBackground() { return false; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        mySeat = Math.max(0, seatIndex(myId));
        for (int id : seats) alive.add(id);
    }

    private int seatIndex(int playerId) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == playerId) return i;
        return -1;
    }

    // =====================================================================================
    // Messages
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        switch (type) {
            case MsgType.COMMIT -> onCommit(RouletteCodec.decodeCommit(body));
            case MsgType.TURN_PROMPT -> onPrompt(RouletteCodec.decodeTurnPrompt(body));
            case MsgType.REVEAL -> onReveal(RouletteCodec.decodeReveal(body));
            case MsgType.EVENT, MsgType.PRIVATE_EVENT -> onEvent(body.get() & 0xFF, body);
            default -> { }
        }
    }

    private void onCommit(RouletteCodec.Commit c) {
        cylinderNo = c.cylinderNo();
        verifier.onCommit(c.cylinderNo(), c.commit());
        if (!tampered) {
            badge = "commit " + RouletteVerifier.shortHex(c.commit());
            badgeColor = Palette.TEXT_MUTED;
        }
        // a fresh cylinder starts at chamber 0, under the pointer
        chamberCount = 0;
        rotFrom = rotTo = 0;
        rotDuration = 0;
        if (seatIndex(myId) < 0) return;
        byte[] nonce = new byte[RouletteRng.NONCE_BYTES];
        secure.nextBytes(nonce);
        verifier.setMyNonce(c.cylinderNo(), nonce);
        send(MsgType.NONCE, b -> RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(c.cylinderNo(), nonce)));
    }

    private void onPrompt(RouletteCodec.TurnPrompt p) {
        actor = p.actorId();
        actorSpinsLeft = p.actorSpinsLeft();
        shotsSinceSpin = p.shotsSinceSpin();
        turnSeconds = p.timeoutTicks() / (float) GameConstants.TICK_HZ;
        promptAt = time;
        ctx.audio.play(Sfx.TURN);
    }

    private void onEvent(int code, ByteBuffer body) {
        switch (code) {
            case RouletteCodec.EV_CYLINDER_ARMED -> {
                RouletteCodec.CylinderArmed a = RouletteCodec.decodeCylinderArmed(body);
                alive.clear();
                alive.addAll(a.aliveIds());
                shotsSinceSpin = 0;
            }
            case RouletteCodec.EV_PULL_RESULT -> {
                RouletteCodec.PullResult r = RouletteCodec.decodePullResult(body);
                verifier.onPull(r.cylinderNo(), new RouletteCodec.Pull(r.actorId(), r.spun(), r.chamber(), r.bang()));
                actor = RouletteCodec.NO_ACTOR;
                pendingResults.add(r);
            }
            case RouletteCodec.EV_GAME_OVER -> {
                winner = RouletteCodec.decodeGameOver(body);
                winnerAt = time + 1.2f;
            }
            case RouletteCodec.EV_STATE_SYNC -> onSync(RouletteCodec.decodeStateSync(body));
            default -> { }
        }
    }

    private void onSync(RouletteCodec.StateSync s) {
        cylinderNo = s.cylinderNo();
        verifier.loadSync(s.cylinderNo(), s.commit(), s.pulls());
        alive.clear();
        alive.addAll(s.aliveIds());
        for (int id : seats) if (!alive.contains(id)) out_.add(id);
        shotsSinceSpin = s.shotsSinceSpin();
        actor = s.actorId();
        actorSpinsLeft = actor != RouletteCodec.NO_ACTOR && seatIndex(actor) >= 0 ? s.spinsLeft()[seatIndex(actor)] : 0;
        turnSeconds = s.timeoutTicksLeft() / (float) GameConstants.TICK_HZ;
        promptAt = time;
        chamberCount = s.chamber();
        rotFrom = rotTo = chamberCount * 60f;
        badge = "commit " + RouletteVerifier.shortHex(s.commit());
        Log.info("[roulette] state restored after reconnect: cylinder %d", cylinderNo);
    }

    private void onReveal(RouletteCodec.Reveal r) {
        lastSeed = r.seed();
        RouletteVerifier.Result res = verifier.onReveal(r.cylinderNo(), r.seed(), r.nonceBySeat(), seatIndex(myId));
        lastResult = res;
        Log.info("[roulette] cylinder %d check: %s", r.cylinderNo(), res.verified() ? "VERIFIED" : "TAMPER (" + res.failure() + ")");
        for (String step : res.steps()) Log.info("[roulette]   %s", step);
        if (res.verified()) {
            if (!tampered) {
                badge = "VERIFIED";
                badgeColor = Palette.SUCCESS;
            }
            verifiedAt = time + resultDelay();
            bulletGlow = res.bullet();
            bulletGlowAt = time + resultDelay();
            ctx.audio.play(Sfx.VERIFY);
        } else {
            tampered = true;
            badge = "TAMPER DETECTED";
            badgeColor = Palette.DANGER;
            Log.warn("[roulette] TAMPER DETECTED: %s", res.failure());
        }
    }

    /** How long until queued pull animations are done, so the reveal glow comes after the bang. */
    private float resultDelay() {
        return Math.max(0, resultsBlockedUntil - time) + 0.3f;
    }

    // =====================================================================================
    // Input
    // =====================================================================================

    private boolean myTurn() {
        return actor == myId && pendingResults.isEmpty();
    }

    private void act(int action) {
        if (!myTurn()) return;
        if (action == RouletteCodec.ACTION_SPIN_AND_PULL && actorSpinsLeft <= 0) return;
        actor = RouletteCodec.NO_ACTOR; // no double sends; the server answers with PULL_RESULT
        send(MsgType.TURN_ACTION, b -> RouletteCodec.encodeTurnAction(b, action));
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode == Input.Keys.SPACE || keycode == Input.Keys.ENTER) {
            act(RouletteCodec.ACTION_PULL);
            return true;
        }
        if (keycode == Input.Keys.S) {
            act(RouletteCodec.ACTION_SPIN_AND_PULL);
            return true;
        }
        return false;
    }

    @Override
    public Actor buildUi(Skin skin) {
        Group g = new Group();
        pullButton = ui.button("PULL", "default", () -> act(RouletteCodec.ACTION_PULL));
        pullButton.setBounds(640, 40, 170, 54);
        spinButton = ui.button("SPIN & PULL", "secondary", () -> act(RouletteCodec.ACTION_SPIN_AND_PULL));
        spinButton.setBounds(820, 40, 130, 54);
        spinButton.getLabel().setFontScale(0.8f);
        g.addActor(pullButton);
        g.addActor(spinButton);
        return g;
    }

    private interface Body { void write(ByteBuffer b); }

    private void send(int type, Body body) {
        if (ctx.session() == null) return;
        out.clear();
        out.put((byte) id().code);
        body.write(out);
        byte[] bytes = new byte[out.position()];
        System.arraycopy(out.array(), 0, bytes, 0, bytes.length);
        ctx.session().sendReliable(Connection.CH_TURN, type, bytes);
    }

    // =====================================================================================
    // Update
    // =====================================================================================

    @Override public void fixedTick() {}

    @Override
    public void update(float delta) {
        time += delta;
        while (!pendingResults.isEmpty() && time >= resultsBlockedUntil) playResult(pendingResults.remove(0));
        boolean mine = myTurn();
        if (pullButton != null) {
            pullButton.setVisible(mine);
            spinButton.setVisible(mine);
            spinButton.setDisabled(actorSpinsLeft <= 0);
        }
    }

    private void playResult(RouletteCodec.PullResult r) {
        float start = time;
        if (r.spun()) {
            // two full turns plus whatever it takes to land on the new chamber
            int target = chamberCount - Math.floorMod(chamberCount, 6) + 12 + r.chamber();
            rotate(target, SPIN_ROT, Interpolation.pow3Out);
            ctx.audio.play(Sfx.SPIN);
            shotsSinceSpin = 0;
            start = time + SPIN_ROT;
        }
        if (r.bang()) {
            bangAt = start;
            out_.add(r.actorId());
            alive.remove(Integer.valueOf(r.actorId()));
            int seat = seatIndex(r.actorId());
            if (seat >= 0) outAt[seat] = start + 0.15f;
            resultsBlockedUntil = start + 1.2f;
        } else {
            clickTextAt = start;
            resultsBlockedUntil = start + CLICK_ROT;
        }
        pendingFx = r;
        pendingFxAt = start;
    }

    private RouletteCodec.PullResult pendingFx;
    private float pendingFxAt;

    private void triggerFx() {
        if (pendingFx == null || time < pendingFxAt) return;
        RouletteCodec.PullResult r = pendingFx;
        pendingFx = null;
        if (r.bang()) {
            ctx.audio.play(Sfx.BANG);
            ctx.flash.trigger(0.9f, BANG_FLASH);
            ctx.shake.shake(12, 0.5f);
            float[] pos = seatPos(seatIndex(r.actorId()));
            ctx.particles.confetti(pos[0], pos[1], 60);
        } else {
            ctx.audio.play(Sfx.CLICK);
            ctx.shake.shake(2, 0.15f);
            rotate(chamberCount + 1, CLICK_ROT, Interpolation.swingOut);
            shotsSinceSpin++;
        }
    }

    private Interpolation rotInterp = Interpolation.linear;

    private void rotate(int toCount, float duration, Interpolation interp) {
        rotFrom = currentRotation();
        chamberCount = toCount;
        rotTo = toCount * 60f;
        rotStart = time;
        rotDuration = duration;
        rotInterp = interp;
    }

    private float currentRotation() {
        if (rotDuration <= 0) return rotTo;
        float t = Math.min(1f, (time - rotStart) / rotDuration);
        return MathUtils.lerp(rotFrom, rotTo, rotInterp.apply(t));
    }

    private float[] seatPos(int seat) {
        int display = (Math.max(0, seat) - mySeat + 4) % 4;
        return SEAT_POS[display];
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        triggerFx();
        Batch b = r.batch;
        drawTable(b);
        drawSpotlight(b);
        drawCylinder(b);
        for (int s = 0; s < seats.length; s++) drawSeat(b, s);
        drawBang(b);
        b.setColor(Color.WHITE);
    }

    private void drawTable(Batch b) {
        b.setColor(tmp.set(0, 0, 0, 0.35f));
        ellipse(b, TABLE_X, TABLE_Y - 12, TABLE_RX + 10, TABLE_RY + 10);
        b.setColor(RIM);
        ellipse(b, TABLE_X, TABLE_Y, TABLE_RX + 10, TABLE_RY + 10);
        for (int i = 0; i < GRADIENT_STEPS; i++) {
            float k = i / (float) (GRADIENT_STEPS - 1);
            b.setColor(tmp.set(FELT_EDGE).lerp(FELT, k));
            ellipse(b, TABLE_X, TABLE_Y, TABLE_RX * (1 - k * 0.85f), TABLE_RY * (1 - k * 0.85f));
        }
    }

    private void ellipse(Batch b, float cx, float cy, float rx, float ry) {
        b.draw(ctx.tex.circle, cx - rx, cy - ry, rx * 2, ry * 2);
    }

    private void drawSpotlight(Batch b) {
        if (actor == RouletteCodec.NO_ACTOR || seatIndex(actor) < 0) return;
        float[] p = seatPos(seatIndex(actor));
        float dx = p[0] - 480, dy = p[1] - 540;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float angle = MathUtils.atan2(dy, dx) * MathUtils.radiansToDegrees;
        float a = 0.25f + 0.15f * (0.5f + 0.5f * MathUtils.sin(time * 4));
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        b.setColor(tmp.set(1, 0.95f, 0.85f, a));
        b.draw(glowRegion, 480, 540 - 60, 0, 60, len + 60, 120, 1, 1, angle);
        b.setColor(tmp.set(1, 0.95f, 0.85f, a));
        b.draw(ctx.tex.glow, p[0] - 110, p[1] - 110, 220, 220);
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void drawCylinder(Batch b) {
        for (int i = 0; i < 12; i++) {
            float k = i / 11f;
            b.setColor(tmp.set(CYL_DARK).lerp(CYL_LIGHT, k));
            float r = CYL_R * (1 - k * 0.5f);
            b.draw(ctx.tex.circle, TABLE_X - r - k * 10, TABLE_Y - r + k * 10, r * 2, r * 2);
        }
        float rot = currentRotation();
        for (int i = 0; i < 6; i++) {
            float ang = (90 - i * 60 + rot) * MathUtils.degreesToRadians;
            float hx = TABLE_X + MathUtils.cos(ang) * HOLE_DIST, hy = TABLE_Y + MathUtils.sin(ang) * HOLE_DIST;
            boolean glow = i == bulletGlow && time >= bulletGlowAt && time < bulletGlowAt + 1f;
            if (glow) {
                b.setColor(Palette.GOLD);
                b.draw(ctx.tex.glow, hx - 40, hy - 40, 80, 80);
            }
            b.setColor(glow ? Palette.GOLD : tmp.set(0.1f, 0.1f, 0.14f, 1f));
            b.draw(ctx.tex.circle, hx - HOLE_R, hy - HOLE_R, HOLE_R * 2, HOLE_R * 2);
        }
        b.setColor(CYL_LIGHT);
        b.draw(ctx.tex.circle, TABLE_X - PIN_R, TABLE_Y - PIN_R, PIN_R * 2, PIN_R * 2);
        b.setColor(Palette.CTA);
        b.draw(triangle, TABLE_X - 12, 350 - 12, 12, 12, 24, 24, 1, 1, 180);
        b.setColor(Color.WHITE);

        int k = Math.min(5, shotsSinceSpin);
        int odds = 6 - k;
        ctx.fonts.draw(b, FontStyle.TITLE_32, "1 in " + odds, 480, 162, Palette.TEXT, Align.center);
        b.setColor(Palette.STROKE);
        ctx.tex.roundedPatch(3).draw(b, 400, 120, 160, 8);
        b.setColor(tmp.set(Palette.DANGER).mul(1, 1, 1, 0.3f + 0.7f / odds));
        ctx.tex.roundedPatch(3).draw(b, 400, 120, Math.max(8, 160f / odds), 8);
        b.setColor(Color.WHITE);
    }

    private void drawSeat(Batch b, int seat) {
        int id = seats[seat];
        PlayerInfo p = model.players.get(id);
        if (p == null) return;
        float[] pos = seatPos(seat);
        boolean isOut = out_.contains(id) && time >= outAt[seat];
        float scale = 1f;
        if (id == actor) scale = 1f + 0.08f * MathUtils.sin(Math.min(1f, (time - promptAt) / 0.35f) * MathUtils.PI);
        float y = pos[1];
        if (id == winner && time >= winnerAt) y += Math.abs(MathUtils.sin((time - winnerAt) * 5)) * 30 * Math.max(0, 1 - (time - winnerAt) / 2f);
        float alpha = isOut ? 0.45f : p.connected() ? 1f : 0.5f;
        ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), pos[0], y, AVATAR * scale, alpha);
        BadgeRenderer.draw(b, ctx.tex, p.colorIdx(), pos[0] + 34, y - 34, 22, Palette.player(p.colorIdx()));

        float nameY = pos[1] - AVATAR / 2 - 12;
        float nameX = pos[0];
        int align = Align.center;
        if (seatPos(seat) == SEAT_POS[0]) {
            nameX = pos[0] + AVATAR / 2 + 12;
            nameY = pos[1] + 8;
            align = Align.left;
        }
        String label = id == myId ? p.name() + " (you)" : p.name();
        ctx.fonts.draw(b, FontStyle.BODY_16, label, nameX, nameY, tmp.set(Palette.TEXT).mul(1, 1, 1, alpha), align);

        if (id == actor && turnSeconds > 0) {
            float left = Math.max(0, turnSeconds - (time - promptAt));
            float k = left / turnSeconds;
            Color c = left < 3 ? Palette.CTA : Color.WHITE;
            int dots = 48;
            for (int i = 0; i < dots; i++) {
                if (i >= k * dots) break;
                float ang = MathUtils.PI / 2 - i * MathUtils.PI2 / dots;
                b.setColor(c);
                b.draw(ctx.tex.circle, pos[0] + MathUtils.cos(ang) * TIMER_R - 2.5f, y + MathUtils.sin(ang) * TIMER_R - 2.5f, 5, 5);
            }
        }
        if (isOut) drawOutStamp(b, pos[0], pos[1], time - outAt[seat]);
        if (id == winner && time >= winnerAt) drawCrown(b, pos[0], y + AVATAR / 2 + 4, time - winnerAt);
        b.setColor(Color.WHITE);
    }

    private void drawOutStamp(Batch b, float x, float y, float age) {
        float s = 2f - Interpolation.bounceOut.apply(Math.min(1f, age / 0.5f));
        var font = ctx.fonts.get(FontStyle.TITLE_48);
        float old = font.getData().scaleX;
        font.getData().setScale(old * s);
        // the font cannot rotate; a slanted red bar behind the word gives the stamp look
        b.setColor(tmp.set(Palette.DANGER).mul(1, 1, 1, 0.85f));
        b.draw(ctx.tex.white, x - 50 * s, y - 16 * s, 50 * s, 16 * s, 100 * s, 32 * s, 1, 1, -12);
        b.setColor(Color.WHITE);
        ctx.fonts.drawCentered(b, FontStyle.TITLE_48, "OUT", x, y, Palette.TEXT);
        font.getData().setScale(old);
    }

    private void drawCrown(Batch b, float x, float y, float age) {
        float drop = Interpolation.bounceOut.apply(Math.min(1f, age / 0.6f));
        float cy = MathUtils.lerp(y + 120, y, drop);
        if (ctx.assets.has(AssetPaths.CROWN)) {
            b.setColor(Color.WHITE);
            b.draw(ctx.assets.texture(AssetPaths.CROWN), x - 24, cy, 48, 48);
            return;
        }
        b.setColor(Palette.GOLD);
        b.draw(ctx.tex.white, x - 20, cy, 40, 12);
        for (int i = -1; i <= 1; i++) b.draw(ctx.tex.badges[0], x + i * 15 - 9, cy + 6, 18, 20);
        b.setColor(Color.WHITE);
    }

    private void drawBang(Batch b) {
        float age = time - bangAt;
        if (age < 0 || age > 1.1f) return;
        float s = Interpolation.swingOut.apply(Math.min(1f, age / 0.25f));
        float fade = age > 0.8f ? 1 - (age - 0.8f) / 0.3f : 1;
        float size = 260 * s;
        b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, fade));
        b.draw(ctx.tex.burst, TABLE_X - size / 2, TABLE_Y - size / 2, size, size);
        b.setColor(Color.WHITE);
        ctx.fonts.drawCentered(b, FontStyle.TITLE_48, "BANG!", TABLE_X, TABLE_Y, tmp2.set(Palette.DANGER).mul(1, 1, 1, fade));
    }

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        r.fonts.draw(b, FontStyle.BODY_20, "Cylinder " + Math.max(1, cylinderNo) + " · " + alive.size() + " alive", 20, 525, Palette.TEXT, Align.left);
        boolean showBadge = tampered || !"VERIFIED".equals(badge) || time - verifiedAt < VERIFIED_SHOW;
        if ("VERIFIED".equals(badge) && time < verifiedAt) showBadge = false;
        if (showBadge) {
            FontStyle style = badge.startsWith("commit") ? FontStyle.MONO_14 : FontStyle.BODY_20;
            r.fonts.draw(b, style, badge, 940, 525, badgeColor, Align.right);
        } else if (verifier.commit() != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "commit " + RouletteVerifier.shortHex(verifier.commit()), 940, 525, Palette.TEXT_MUTED, Align.right);
        }
        float clickAge = time - clickTextAt;
        if (clickAge >= 0 && clickAge < 0.8f) {
            float a = 1 - clickAge / 0.8f;
            r.fonts.draw(b, FontStyle.TITLE_32, "click", TABLE_X, TABLE_Y + 120 + clickAge * 25, tmp.set(Palette.TEXT).mul(1, 1, 1, a), Align.center);
        }
        if (myTurn()) r.fonts.draw(b, FontStyle.BODY_16, "Your turn: SPACE pull · S spin & pull", 620, 112, Palette.GOLD, Align.left);
    }

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.9f));
        b.draw(r.tex.white, 20, 120, 340, 240);
        b.setColor(Color.WHITE);
        float y = 350;
        String commit = RouletteVerifier.hex(verifier.commit());
        r.fonts.draw(b, FontStyle.MONO_14, "commit", 28, y, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, commit.length() > 32 ? commit.substring(0, 32) : commit, 28, y - 16, Palette.TEXT, Align.left);
        if (commit.length() > 32) r.fonts.draw(b, FontStyle.MONO_14, commit.substring(32), 28, y - 32, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "my nonce", 28, y - 52, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, RouletteVerifier.hex(verifier.myNonce()), 28, y - 68, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "last seed", 28, y - 88, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, RouletteVerifier.shortHex(lastSeed), 28, y - 104, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "checks", 28, y - 124, Palette.DIAGNOSTIC, Align.left);
        if (lastResult != null) {
            float ly = y - 140;
            for (String step : lastResult.steps()) {
                r.fonts.draw(b, FontStyle.MONO_14, step, 28, ly, step.contains("FAIL") ? Palette.DANGER : Palette.TEXT, Align.left);
                ly -= 16;
            }
        }
    }

    @Override
    public void dispose() {}
}
