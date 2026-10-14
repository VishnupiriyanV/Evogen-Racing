package party.client.games.goldrush;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.goldrush.GoldRushCodec;
import party.common.game.goldrush.GoldRushRules;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.netclient.ClientModel;

/**
 * Gold Rush Lite on the client (docs/games/20 §5), drawn in 3D (GoldRushScene3D) with a 2D HUD on
 * top. It knows only what the server told it: the values of the tiles I dug, and who dug where.
 * Everyone else's holes show a floating "?" until the showdown.
 */
public final class GoldRushView implements ClientMinigame {
    private static final Color SKY_TOP = Color.valueOf("0B0920"), SKY_MID = Color.valueOf("1B1433"), SKY_LOW = Color.valueOf("4A2A2A");
    private static final Color UNKNOWN = Color.valueOf("E8D7A8"), MOON = Color.valueOf("F4EBD0");
    private static final Color PANEL = Color.valueOf("1A1220"), PANEL_EDGE = Color.valueOf("C8963E");
    private static final Color DIRT_FX = Color.valueOf("8B5A2B"), DIRT_FX_DARK = Color.valueOf("5A3A20");
    private static final Color FIRE = Color.valueOf("FF8A3D"), CAVE_FLASH = Color.valueOf("FF7A30");
    private static final float FLIP = 0.4f, COLLAPSE = 0.55f, RISE_DELAY = 0.35f, RISE = 0.5f, SHOW_RISE = 0.35f;
    private static final float HOVER_RATE = 1 / 0.12f, HOP = 0.45f;
    private static final float SKY_HORIZON = 330;
    private static final int STARS = 70;
    private static final int[] LEGEND_VALUES = {5, 3, 1, 0, -2};
    private static final int[] LEGEND_COUNTS = {1, 2, 3, 2, 1};
    private static final String[] LEGEND_ITEMS = {"gem", "gold coin", "bronze coin", "rocks", "bomb"};
    // numpad layout: 7 8 9 is the top row
    private static final int[] KEY_TO_TILE = {-1, 6, 7, 8, 3, 4, 5, 0, 1, 2};
    private static final String[] KEY_LABEL = new String[GoldRushRules.TILES];

    static {
        for (int k = 1; k <= 9; k++) KEY_LABEL[KEY_TO_TILE[k]] = String.valueOf(k);
    }

    private final GameRenderContext ctx;
    private final GoldRushScene3D scene3d;
    private final Color tmp = new Color(), tmp2 = new Color();
    private final Vector2 s2 = new Vector2();
    private final Vector3 v3 = new Vector3();
    private final float[] starX = new float[STARS], starY = new float[STARS], starP = new float[STARS], starS = new float[STARS];

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private float time;
    private boolean lit;

    // what I know
    private int phase = 1;
    private int availableMask = GoldRushRules.ALL_TILES_MASK;
    private float promptAt = -100, pickSeconds;
    private boolean picking;
    private int myPick = -1;
    private float myPickAt = -100;
    private int pickedMask;
    private final int[] dugBy = new int[GoldRushRules.TILES];
    private final int[] myValue = new int[GoldRushRules.TILES];
    private final int[] myShare = new int[GoldRushRules.TILES];
    private final String[] shareLabel = new String[GoldRushRules.TILES];
    private final String[] valueLabel = new String[GoldRushRules.TILES];
    private final boolean[] known = new boolean[GoldRushRules.TILES];
    private final boolean[] knownFx = new boolean[GoldRushRules.TILES];
    private final float[] dugAt = new float[GoldRushRules.TILES];
    private int myTotal;
    private int[] showValues;
    private List<GoldRushCodec.Total> totals = List.of();
    private float showdownAt = -100;
    private final boolean[] flipped = new boolean[GoldRushRules.TILES];
    private int hover = -1;
    private final float[] hoverAmt = new float[GoldRushRules.TILES];
    private final float[] hopAt = new float[GameConstants.MAX_PLAYERS];
    private final float[] hopHeight = new float[GameConstants.MAX_PLAYERS];
    private final int[] lastDig = new int[GameConstants.MAX_PLAYERS];
    private final float[] lastDigAt = new float[GameConstants.MAX_PLAYERS];
    private float caveFlash;
    private final List<String> facts = new ArrayList<>();

    public GoldRushView(GameRenderContext ctx) {
        this.ctx = ctx;
        this.scene3d = new GoldRushScene3D(ctx.scene, ctx.models, ctx.avatars3d);
        for (int t = 0; t < GoldRushRules.TILES; t++) dugAt[t] = -100;
        for (int i = 0; i < GameConstants.MAX_PLAYERS; i++) {
            hopAt[i] = -100;
            lastDig[i] = -1;
            lastDigAt[i] = -100;
        }
        Random r = new Random(99);
        for (int i = 0; i < STARS; i++) {
            starX[i] = r.nextFloat() * 960;
            starY[i] = SKY_HORIZON + 50 + r.nextFloat() * (540 - SKY_HORIZON - 50);
            starP[i] = r.nextFloat() * MathUtils.PI2;
            starS[i] = 1.5f + r.nextFloat() * 2.5f;
        }
    }

    @Override public MinigameId id() { return MinigameId.GOLD_RUSH; }
    @Override public boolean drawsOwnBackground() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        for (int s = 0; s < seats.length; s++) {
            PlayerInfo p = model.players.get(seats[s]);
            scene3d.setPlayer(s, seats.length, seats[s], p != null ? p.avatarIdx() : s, p != null ? p.colorIdx() : s);
        }
    }

    // =====================================================================================
    // Messages
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        if (type == MsgType.TURN_PROMPT) {
            GoldRushCodec.Prompt p = GoldRushCodec.decodePrompt(body);
            phase = p.phase();
            availableMask = p.availableMask();
            pickSeconds = p.timeoutTicks() / (float) GameConstants.TICK_HZ;
            promptAt = time;
            picking = true;
            myPick = -1;
            pickedMask = 0;
            fact("PROMPT phase " + phase);
            return;
        }
        if (type != MsgType.EVENT && type != MsgType.PRIVATE_EVENT) return;
        switch (body.get() & 0xFF) {
            case GoldRushCodec.EV_PICKED -> {
                GoldRushCodec.Picked p = GoldRushCodec.decodePicked(body);
                pickedMask |= 1 << p.playerId();
                if (p.playerId() != myId) ctx.audio.play(Sfx.TICK);
                hop(p.playerId(), 0.3f);
                fact("PICKED p" + (p.playerId() + 1));
            }
            case GoldRushCodec.EV_DIG_RESULT -> {
                GoldRushCodec.DigResult r = GoldRushCodec.decodeDigResult(body);
                learn(r.tile(), r.value(), r.share());
                myTotal += r.share();
                // the sound and sparkles wait until the item comes out of the hole (update)
                fact("DIG_RESULT tile " + (r.tile() + 1) + " = " + r.value() + " (share " + r.share() + ")");
            }
            case GoldRushCodec.EV_PHASE_DUG -> {
                GoldRushCodec.PhaseDug d = GoldRushCodec.decodePhaseDug(body);
                picking = false;
                StringBuilder sb = new StringBuilder("PHASE_DUG");
                for (GoldRushCodec.Dig dig : d.digs()) {
                    int t = dig.tile();
                    if (dugBy[t] == 0) {
                        dugAt[t] = time;
                        dirtBurst(t);
                    }
                    dugBy[t] |= 1 << dig.playerId();
                    availableMask &= ~(1 << t);
                    lastDig[dig.playerId()] = t;
                    lastDigAt[dig.playerId()] = time;
                    hop(dig.playerId(), 0.55f);
                    sb.append(" p").append(dig.playerId() + 1).append("->").append(t + 1);
                }
                if (!d.digs().isEmpty()) {
                    ctx.audio.play(Sfx.DIG);
                    scene3d.shake(0.35f);
                }
                fact(sb.toString());
            }
            case GoldRushCodec.EV_SHOWDOWN -> {
                GoldRushCodec.Showdown s = GoldRushCodec.decodeShowdown(body);
                showValues = s.values();
                for (int t = 0; t < GoldRushRules.TILES; t++) {
                    dugBy[t] = s.dugByMask()[t];
                    if (!known[t]) valueLabel[t] = String.valueOf(showValues[t]);
                }
                totals = s.totals();
                showdownAt = time;
                picking = false;
                fact("SHOWDOWN all values + totals");
            }
            case GoldRushCodec.EV_STATE_SYNC -> onSync(GoldRushCodec.decodeStateSync(body));
            default -> { }
        }
    }

    private void learn(int tile, int value, int share) {
        known[tile] = true;
        myValue[tile] = value;
        myShare[tile] = share;
        shareLabel[tile] = (share >= 0 ? "+" : "") + share;
        valueLabel[tile] = String.valueOf(value);
    }

    private void onSync(GoldRushCodec.StateSync s) {
        phase = s.phase();
        availableMask = s.availableMask();
        System.arraycopy(s.dugByMask(), 0, dugBy, 0, GoldRushRules.TILES);
        myTotal = 0;
        for (GoldRushCodec.MyResult r : s.myResults()) {
            learn(r.tile(), r.value(), r.share());
            knownFx[r.tile()] = true; // already dug before I came back: no fanfare
            myTotal += r.share();
        }
        picking = s.step() == GoldRushCodec.STEP_PICKING;
        myPick = s.myPick();
        pickedMask = s.pickedPlayersMask();
        pickSeconds = s.ticksLeft() / (float) GameConstants.TICK_HZ;
        promptAt = time;
        fact("STATE_SYNC phase " + phase + ", " + s.myResults().size() + " of my results");
    }

    private void fact(String f) {
        facts.add(f);
        if (facts.size() > 14) facts.remove(0);
    }

    private void hop(int playerId, float height) {
        if (playerId < 0 || playerId >= GameConstants.MAX_PLAYERS) return;
        hopAt[playerId] = time;
        hopHeight[playerId] = height;
    }

    // =====================================================================================
    // Input
    // =====================================================================================

    private void choose(int tile) {
        if (!picking || myPick >= 0 || tile < 0 || (availableMask & (1 << tile)) == 0 || ctx.session() == null) return;
        if (seatIndex(myId) < 0) return;
        myPick = tile;
        myPickAt = time;
        ctx.audio.play(Sfx.SELECT);
        ByteBuffer b = ByteBuffer.allocate(4);
        b.put((byte) id().code);
        GoldRushCodec.encodeAction(b, new GoldRushCodec.Action(phase, tile));
        ctx.session().sendReliable(Connection.CH_TURN, MsgType.TURN_ACTION, java.util.Arrays.copyOf(b.array(), b.position()));
    }

    private int seatIndex(int id) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == id) return i;
        return -1;
    }

    @Override
    public boolean keyDown(int keycode) {
        int digit = -1;
        if (keycode >= Input.Keys.NUM_1 && keycode <= Input.Keys.NUM_9) digit = keycode - Input.Keys.NUM_0;
        if (keycode >= Input.Keys.NUMPAD_1 && keycode <= Input.Keys.NUMPAD_9) digit = keycode - Input.Keys.NUMPAD_0;
        if (digit < 0) return false;
        choose(KEY_TO_TILE[digit]);
        return true;
    }

    @Override
    public boolean click(float x, float y) {
        int t = scene3d.pick(x, y);
        if (t < 0) return false;
        choose(t);
        return true;
    }

    @Override
    public void mouseMoved(float x, float y) {
        hover = scene3d.pick(x, y);
    }

    @Override public Actor buildUi(Skin skin) { return null; }
    @Override public void fixedTick() {}

    // =====================================================================================
    // Animation
    // =====================================================================================

    private boolean canPick(int t) {
        return picking && myPick < 0 && dugBy[t] == 0 && (availableMask & (1 << t)) != 0;
    }

    private float revealAt(int t) { return showdownAt + t * FLIP; }

    @Override
    public void update(float delta) {
        time += delta;
        caveFlash = Math.max(0, caveFlash - delta * 2.2f);
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            float target = t == hover && canPick(t) ? 1 : 0;
            hoverAmt[t] = MathUtils.clamp(hoverAmt[t] + Math.signum(target - hoverAmt[t]) * delta * HOVER_RATE, 0, 1);
            scene3d.hover[t] = Interpolation.smooth.apply(hoverAmt[t]);
            scene3d.mound[t] = moundOf(t);
            scene3d.diggers[t] = dugBy[t];
            if (known[t]) {
                scene3d.value[t] = myValue[t];
                scene3d.rise[t] = Interpolation.pow2Out.apply(MathUtils.clamp((time - dugAt[t] - RISE_DELAY) / RISE, 0, 1));
            } else if (showValues != null && time >= revealAt(t)) {
                scene3d.value[t] = showValues[t];
                scene3d.rise[t] = Interpolation.pow2Out.apply(MathUtils.clamp((time - revealAt(t)) / SHOW_RISE, 0, 1));
            } else {
                scene3d.value[t] = GoldRushScene3D.NONE;
            }
            if (known[t] && !knownFx[t] && scene3d.rise[t] >= 0.85f) {
                knownFx[t] = true;
                resultFx(t, myValue[t], myShare[t], false);
            }
            if (showValues != null && !flipped[t] && time >= revealAt(t) + SHOW_RISE * 0.7f) {
                flipped[t] = true;
                resultFx(t, showValues[t], showValues[t], true);
            }
        }
        scene3d.locked = picking ? myPick : -1;
        PlayerInfo me = model == null ? null : model.players.get(myId);
        scene3d.myColor = me != null ? me.colorIdx() : 0;
        scene3d.lockPulse = 0.5f + 0.5f * MathUtils.sin((time - myPickAt) * 6);
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            float k = (time - hopAt[id]) / HOP;
            scene3d.hop[id] = k >= 0 && k < 1 ? hopHeight[id] * MathUtils.sin(k * MathUtils.PI) : 0;
            float yaw = 0;
            if (lastDig[id] >= 0 && time - lastDigAt[id] < 2.2f) {
                float dx = GoldRushScene3D.tileX(lastDig[id]) - scene3d.petX(id), dz = GoldRushScene3D.tileZ(lastDig[id]) - GoldRushScene3D.petZ();
                yaw = MathUtils.atan2(dx, dz) * MathUtils.radiansToDegrees;
            }
            scene3d.petYaw[id] += (yaw - scene3d.petYaw[id]) * Math.min(1, delta * 8);
        }
    }

    /** 1 = untouched mound, 0 = dug out. */
    private float moundOf(int t) {
        if (dugBy[t] != 0) {
            if (dugAt[t] < 0) return 0; // dug before I (re)joined
            return 1 - Interpolation.pow2In.apply(MathUtils.clamp((time - dugAt[t]) / COLLAPSE, 0, 1));
        }
        if (showValues != null) return 1 - Interpolation.pow2In.apply(MathUtils.clamp((time - revealAt(t)) / 0.25f, 0, 1));
        return 1;
    }

    private void dirtBurst(int t) {
        if (!onScreen(GoldRushScene3D.tileX(t), 0.3f, GoldRushScene3D.tileZ(t))) return;
        ctx.particles.burst(s2.x, s2.y, 22, 60, 200, -420, 0.8f, DIRT_FX, DIRT_FX_DARK, Palette.BRONZE);
        ctx.particles.dust(s2.x, s2.y);
    }

    /** Sparkles for gold, a puff for dirt, an explosion for a cave-in. */
    private void resultFx(int t, int value, int share, boolean showdown) {
        boolean on = onScreen(GoldRushScene3D.tileX(t), GoldRushScene3D.itemCentreY(1), GoldRushScene3D.tileZ(t));
        if (value > 0) {
            if (on) ctx.particles.sparkle(s2.x, s2.y, showdown ? 25 : 12 + 4 * value);
            ctx.audio.play(Sfx.COIN, 0.8f, 0.9f + value * 0.05f);
        } else if (value < 0) {
            scene3d.shake(1f);
            ctx.shake.shake(8, 0.4f);
            caveFlash = 0.55f;
            if (on) {
                ctx.particles.burst(s2.x, s2.y, 34, 80, 260, -300, 0.9f, DIRT_FX, FIRE, Palette.GOLD);
                ctx.particles.dust(s2.x, s2.y);
            }
            ctx.audio.play(Sfx.BOOM);
        } else {
            if (on) ctx.particles.dust(s2.x, s2.y);
            ctx.audio.play(Sfx.THUD);
        }
    }

    private boolean onScreen(float x, float y, float z) {
        return scene3d.toScreen(x, y, z, s2);
    }

    // =====================================================================================
    // Drawing: 3D world, then labels that belong to it
    // =====================================================================================

    @Override
    public void render3D(GameRenderContext r, float alpha) {
        if (!lit) {
            scene3d.applyLighting();
            lit = true;
        }
        Batch b = r.batch;
        b.setProjectionMatrix(r.camera.combined);
        b.begin();
        drawSky(b);
        b.end();
        scene3d.render(time, Gdx.graphics.getDeltaTime());
    }

    private void drawSky(Batch b) {
        int bands = 36;
        for (int i = 0; i < bands; i++) {
            float k = i / (float) (bands - 1);
            if (k < 0.45f) tmp.set(SKY_LOW).lerp(SKY_MID, k / 0.45f);
            else tmp.set(SKY_MID).lerp(SKY_TOP, (k - 0.45f) / 0.55f);
            b.setColor(tmp);
            b.draw(ctx.tex.white, 0, SKY_HORIZON + i * (540 - SKY_HORIZON) / bands, 960, (540 - SKY_HORIZON) / bands + 1);
        }
        b.setColor(SKY_LOW);
        b.draw(ctx.tex.white, 0, 0, 960, SKY_HORIZON + 1);
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
        for (int i = 0; i < STARS; i++) {
            float a = 0.25f + 0.6f * (0.5f + 0.5f * MathUtils.sin(time * 1.7f + starP[i]));
            b.setColor(tmp.set(1, 0.96f, 0.85f, a));
            b.draw(ctx.tex.circle, starX[i], starY[i], starS[i], starS[i]);
        }
        b.setColor(tmp.set(MOON).mul(1, 1, 1, 0.22f));
        b.draw(ctx.tex.glow, 600 - 70, 470 - 70, 140, 140);
        b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        b.setColor(MOON);
        b.draw(ctx.tex.circle, 600 - 17, 470 - 17, 34, 34);
        b.setColor(tmp.set(SKY_TOP).lerp(SKY_MID, 0.3f));
        b.draw(ctx.tex.circle, 600 - 9, 470 - 13, 30, 30); // crescent bite
        b.setColor(Color.WHITE);
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        if (model == null) return;
        Batch b = r.batch;
        for (int t = 0; t < GoldRushRules.TILES; t++) drawTileLabels(b, t);
        drawNameTags(b);
        b.setColor(Color.WHITE);
    }

    private void drawTileLabels(Batch b, int t) {
        float x = GoldRushScene3D.tileX(t), z = GoldRushScene3D.tileZ(t);
        int v = scene3d.value[t];
        if (v != GoldRushScene3D.NONE) {
            float rise = scene3d.rise[t];
            if (v > 0 && onScreen(x, GoldRushScene3D.itemCentreY(rise), z)) {
                // a soft additive halo makes gold read as gold at night
                float size = (v == 5 ? 120 : v == 3 ? 90 : 60) * (0.85f + 0.15f * MathUtils.sin(time * 3 + t));
                b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE);
                b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, 0.35f * rise));
                b.draw(ctx.tex.glow, s2.x - size / 2, s2.y - size / 2, size, size);
                b.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
            }
            if (rise > 0.6f && onScreen(x, 0.05f, z + 0.55f)) {
                float a = Math.min(1, (rise - 0.6f) / 0.3f);
                Color c = v < 0 ? Palette.DANGER : v > 0 ? Palette.GOLD : Palette.TEXT;
                ctx.fonts.draw(b, FontStyle.TITLE_32, valueLabel[t], s2.x, s2.y + 8, tmp2.set(c).mul(1, 1, 1, a), Align.center);
                if (known[t]) {
                    PlayerInfo me = model.players.get(myId);
                    Color mine = me != null ? Palette.player(me.colorIdx()) : Palette.GOLD;
                    ctx.fonts.draw(b, FontStyle.BODY_20, shareLabel[t], s2.x + 46, s2.y + 2, tmp2.set(mine).mul(1, 1, 1, a), Align.center);
                }
            }
            return;
        }
        if (dugBy[t] != 0 && scene3d.mound[t] < 0.3f) {
            // somebody else's hole: I was never told what is in it
            float bob = MathUtils.sin(time * 2.4f + t) * 0.08f;
            if (onScreen(x, 1.0f + bob, z)) {
                ctx.fonts.drawCentered(b, FontStyle.TITLE_48, "?", s2.x, s2.y, UNKNOWN);
                int n = Integer.bitCount(dugBy[t]), i = 0;
                for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
                    if ((dugBy[t] & (1 << id)) == 0) continue;
                    PlayerInfo p = model.players.get(id);
                    if (p == null) continue;
                    ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), s2.x + (i - (n - 1) / 2f) * 22, s2.y - 34, 20, 1f);
                    i++;
                }
            }
            return;
        }
        if (canPick(t) && onScreen(x - 0.52f, 0.1f, z + 0.55f)) {
            ctx.fonts.draw(b, FontStyle.BODY_16, KEY_LABEL[t], s2.x, s2.y, tmp2.set(1, 1, 1, 0.45f + 0.4f * scene3d.hover[t]), Align.center);
        }
        if (t == myPick && picking && onScreen(x, 1.75f, z)) {
            ctx.fonts.draw(b, FontStyle.BODY_16, "LOCKED", s2.x, s2.y + 8, Palette.TEXT, Align.center);
        }
    }

    private void drawNameTags(Batch b) {
        for (int id : seats) {
            PlayerInfo p = model.players.get(id);
            if (p == null) continue;
            scene3d.petHead(id, v3);
            if (!onScreen(v3.x, v3.y, v3.z)) continue;
            Color c = Palette.player(p.colorIdx());
            ctx.fonts.draw(b, FontStyle.BODY_16, id == myId ? "YOU" : p.name(), s2.x, s2.y + 6, tmp.set(c).mul(1, 1, 1, p.connected() ? 1f : 0.45f), Align.center);
            if (picking && (pickedMask & (1 << id)) != 0) drawCheck(b, s2.x, s2.y + 24);
        }
    }

    // =====================================================================================
    // HUD
    // =====================================================================================

    @Override
    public void drawHud(GameRenderContext r) {
        if (model == null) return;
        Batch b = r.batch;
        if (caveFlash > 0) {
            b.setColor(tmp.set(CAVE_FLASH).mul(1, 1, 1, caveFlash * caveFlash));
            b.draw(ctx.tex.white, 0, 0, 960, 540);
        }
        drawPlayersPanel(b);
        drawInfoPanel(b);
        String hint = picking && myPick < 0 ? "Click a mound or press 1–9 (numpad layout), then wait for the others"
                : picking ? "Locked in. Waiting for the others…" : "";
        if (!hint.isEmpty()) {
            float w = ctx.fonts.width(FontStyle.BODY_16, hint) + 36;
            b.setColor(tmp.set(PANEL).mul(1, 1, 1, 0.7f));
            ctx.tex.roundedPatch(14).draw(b, 480 - w / 2, 18, w, 30);
            ctx.fonts.draw(b, FontStyle.BODY_16, hint, 480, 40, Palette.TEXT, Align.center);
        }
        if (showValues != null) drawTotals(b);
        b.setColor(Color.WHITE);
    }

    private void panel(Batch b, float x, float y, float w, float h) {
        b.setColor(tmp.set(PANEL_EDGE).mul(1, 1, 1, 0.55f));
        ctx.tex.roundedPatch(18).draw(b, x - 2, y - 2, w + 4, h + 4);
        b.setColor(tmp.set(PANEL).mul(1, 1, 1, 0.86f));
        ctx.tex.roundedPatch(18).draw(b, x, y, w, h);
        b.setColor(Color.WHITE);
    }

    private void drawPlayersPanel(Batch b) {
        panel(b, 30, 80, 220, 380);
        ctx.fonts.draw(b, FontStyle.BODY_16, "MINERS", 140, 446, PANEL_EDGE, Align.center);
        float y = 400;
        for (int id : seats) {
            PlayerInfo p = model.players.get(id);
            if (p == null) continue;
            b.setColor(tmp.set(Palette.player(p.colorIdx())).mul(1, 1, 1, 0.25f));
            b.draw(ctx.tex.circle, 66 - 27, y - 27, 54, 54);
            ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 66, y, 44, p.connected() ? 1f : 0.4f);
            ctx.fonts.draw(b, FontStyle.BODY_16, id == myId ? p.name() + " (you)" : p.name(), 96, y + 8, Palette.TEXT, Align.left);
            if (picking) {
                boolean done = (pickedMask & (1 << id)) != 0;
                ctx.fonts.draw(b, FontStyle.BODY_16, done ? "picked" : "thinking…", 96, y - 12, done ? Palette.SUCCESS : Palette.TEXT_MUTED, Align.left);
                if (done) drawCheck(b, 228, y);
            }
            y -= 60;
        }
        b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, 0.12f));
        ctx.tex.roundedPatch(14).draw(b, 50, 92, 180, 70);
        ctx.fonts.draw(b, FontStyle.TITLE_32, String.valueOf(myTotal), 140, 146, Palette.GOLD, Align.center);
        ctx.fonts.draw(b, FontStyle.BODY_16, "yours (secret)", 140, 110, Palette.TEXT_MUTED, Align.center);
    }

    private void drawCheck(Batch b, float x, float y) {
        b.setColor(Palette.SUCCESS);
        b.draw(ctx.tex.white, x - 8, y - 2, 0, 1.5f, 8, 3, 1, 1, -45);
        b.draw(ctx.tex.white, x - 3, y - 7, 0, 1.5f, 14, 3, 1, 1, 50);
        b.setColor(Color.WHITE);
    }

    private void drawInfoPanel(Batch b) {
        panel(b, 710, 80, 220, 380);
        String title = showValues != null ? "SHOWDOWN" : "DIG " + phase + " OF " + GoldRushRules.PHASES;
        ctx.fonts.draw(b, FontStyle.TITLE_32, title, 820, 448, Palette.GOLD, Align.center);
        if (picking && pickSeconds > 0) {
            float left = Math.max(0, pickSeconds - (time - promptAt));
            int dots = 40;
            for (int i = 0; i < dots; i++) {
                float ang = MathUtils.PI / 2 - i * MathUtils.PI2 / dots;
                b.setColor(i < left / pickSeconds * dots ? (left < 3 ? Palette.CTA : Palette.GOLD) : Palette.STROKE);
                b.draw(ctx.tex.circle, 820 + MathUtils.cos(ang) * 46 - 3, 350 + MathUtils.sin(ang) * 46 - 3, 6, 6);
            }
            b.setColor(Color.WHITE);
            ctx.fonts.drawCentered(b, FontStyle.TITLE_32, String.valueOf((int) Math.ceil(left)), 820, 350, Palette.TEXT);
        } else if (showValues == null) {
            ctx.fonts.drawCentered(b, FontStyle.BODY_20, "digging…", 820, 350, Palette.TEXT_MUTED);
        }
        ctx.fonts.draw(b, FontStyle.BODY_16, "WHAT'S DOWN THERE", 820, 286, PANEL_EDGE, Align.center);
        float y = 252;
        for (int i = 0; i < LEGEND_VALUES.length; i++) {
            drawLegendIcon(b, LEGEND_VALUES[i], 748, y - 4, 28);
            ctx.fonts.draw(b, FontStyle.BODY_16, GoldRushRules.tileName(LEGEND_VALUES[i]), 778, y + 10, Palette.TEXT, Align.left);
            ctx.fonts.draw(b, FontStyle.BODY_16, LEGEND_ITEMS[i], 778, y - 8, Palette.TEXT_MUTED, Align.left);
            int v = LEGEND_VALUES[i];
            ctx.fonts.draw(b, FontStyle.BODY_16, (v > 0 ? "+" : "") + v + " ×" + LEGEND_COUNTS[i], 918, y + 2,
                    v < 0 ? Palette.DANGER : v > 0 ? Palette.GOLD : Palette.TEXT_MUTED, Align.right);
            y -= 36;
        }
    }

    /** Gem / gold coin / bronze coin / rocks / bomb, from the 2D icons if present, else shapes. */
    private void drawLegendIcon(Batch b, int value, float cx, float cy, float size) {
        String path = switch (value) {
            case 5 -> "goldrush/gold_big.png";
            case 3 -> "goldrush/gold_bar.png";
            case 1 -> "goldrush/nugget.png";
            case 0 -> "goldrush/pebbles.png";
            default -> "goldrush/tnt.png";
        };
        if (ctx.assets.has(path)) {
            b.setColor(Color.WHITE);
            b.draw(ctx.assets.texture(path), cx - size / 2, cy - size * 0.4f, size, size);
            return;
        }
        float h = size / 2;
        switch (value) {
            case 5 -> {
                b.setColor(Palette.GOLD);
                b.draw(ctx.tex.white, cx - h * 0.6f, cy - h * 0.6f, h * 0.6f, h * 0.6f, h * 1.2f, h * 1.2f, 1, 1, 45);
            }
            case 3 -> {
                b.setColor(Palette.GOLD);
                b.draw(ctx.tex.circle, cx - h * 0.8f, cy - h * 0.8f, h * 1.6f, h * 1.6f);
            }
            case 1 -> {
                b.setColor(Palette.BRONZE);
                b.draw(ctx.tex.circle, cx - h * 0.6f, cy - h * 0.6f, h * 1.2f, h * 1.2f);
            }
            case 0 -> {
                b.setColor(Palette.TEXT_MUTED);
                b.draw(ctx.tex.circle, cx - h, cy - h * 0.4f, h, h * 0.8f);
                b.draw(ctx.tex.circle, cx - h * 0.2f, cy - h * 0.5f, h * 1.1f, h * 0.9f);
            }
            default -> {
                b.setColor(Palette.DANGER);
                b.draw(ctx.tex.circle, cx - h * 0.8f, cy - h * 0.8f, h * 1.6f, h * 1.6f);
                b.setColor(Palette.GOLD);
                b.draw(ctx.tex.white, cx - 1, cy + h * 0.6f, 2, h * 0.6f);
            }
        }
        b.setColor(Color.WHITE);
    }

    private void drawTotals(Batch b) {
        float start = showdownAt + GoldRushRules.TILES * FLIP + 0.3f;
        float t = MathUtils.clamp((time - start) / 0.6f, 0, 1);
        if (t <= 0) return;
        float y = MathUtils.lerp(-200, 60, Interpolation.swingOut.apply(t));
        float h = 60 + totals.size() * 34;
        panel(b, 250, y, 460, h);
        ctx.fonts.draw(b, FontStyle.BODY_20, "TOTALS", 480, y + h - 14, Palette.GOLD, Align.center);
        int max = 1;
        for (GoldRushCodec.Total tt : totals) max = Math.max(max, Math.abs(tt.total()));
        List<GoldRushCodec.Total> sorted = new ArrayList<>(totals);
        sorted.sort((a, c) -> Integer.compare(c.total(), a.total()));
        float ry = y + h - 52;
        int place = 0, prev = Integer.MIN_VALUE, index = 0;
        for (GoldRushCodec.Total tt : sorted) {
            index++;
            if (tt.total() != prev) place = index; // ties share a placement
            prev = tt.total();
            PlayerInfo p = model.players.get(tt.playerId());
            if (p == null) continue;
            ctx.fonts.draw(b, FontStyle.BODY_16, place + ".", 270, ry + 8, Palette.TEXT_MUTED, Align.left);
            ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 305, ry + 2, 24, 1f);
            ctx.fonts.draw(b, FontStyle.BODY_16, p.name(), 324, ry + 8, Palette.TEXT, Align.left);
            float barW = 180f * Math.max(0, tt.total()) / max * Math.min(1f, (time - start) / 1.2f);
            b.setColor(Palette.player(p.colorIdx()));
            if (barW > 6) ctx.tex.roundedPatch(3).draw(b, 470, ry - 6, barW, 12);
            b.setColor(Color.WHITE);
            ctx.fonts.draw(b, FontStyle.BODY_16, String.valueOf(tt.total()), 690, ry + 8, Palette.TEXT, Align.right);
            ry -= 34;
        }
    }

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.93f));
        b.draw(r.tex.white, 20, 80, 420, 300);
        b.setColor(Color.WHITE);
        int knownCount = 0;
        for (int t = 0; t < GoldRushRules.TILES; t++) if (known[t] || flipped[t]) knownCount++;
        r.fonts.draw(b, FontStyle.MONO_14, "WHAT THE SERVER TOLD ME", 30, 370, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "Values I know: " + knownCount + " of 9", 300, 370, Palette.DIAGNOSTIC, Align.left);
        float y = 346;
        for (String f : facts) {
            r.fonts.draw(b, FontStyle.MONO_14, f, 30, y, Palette.TEXT, Align.left);
            y -= 18;
        }
    }

    @Override
    public void dispose() {
        scene3d.restore();
    }
}
