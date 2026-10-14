package party.client.games.goldrush;

import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import party.client.fx.BadgeRenderer;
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
 * Gold Rush Lite on the client (docs/games/20 §5). It knows only what the server told it: the
 * values of the tiles I dug, and who dug where. Everything else stays a "?" until the showdown.
 */
public final class GoldRushView implements ClientMinigame {
    private static final float TILE = 116, STEP = 130, BOARD_X = 278, BOARD_Y = 60, BOARD = 404;
    private static final Color SKY_TOP = Color.valueOf("1B1433"), SKY_BOTTOM = Color.valueOf("3A2617");
    private static final Color WOOD = Color.valueOf("5A3B22"), WOOD_DARK = Color.valueOf("3B2615");
    private static final Color DIRT = Color.valueOf("7A5230"), HOLE = Color.valueOf("24170D");
    private static final Color UNKNOWN = Color.valueOf("C9B48A"), MESA = Color.valueOf("120D1E");
    private static final float FLIP = 0.4f;
    private static final String DIRT_IMAGE = "goldrush/dirt.png";
    private static final int STARS = 40, SPECKLES = 12;
    private static final int[] LEGEND_VALUES = {5, 3, 1, 0, -2};
    private static final int[] LEGEND_COUNTS = {1, 2, 3, 2, 1};
    // numpad layout: 7 8 9 is the top row
    private static final int[] KEY_TO_TILE = {-1, 6, 7, 8, 3, 4, 5, 0, 1, 2};

    private final GameRenderContext ctx;
    private final Color tmp = new Color(), tmp2 = new Color();
    private final float[][] speckles = new float[GoldRushRules.TILES][SPECKLES * 3];
    private final float[] starX = new float[STARS], starY = new float[STARS], starP = new float[STARS];

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private float time;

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
    private final boolean[] known = new boolean[GoldRushRules.TILES];
    private final float[] dugAt = new float[GoldRushRules.TILES];
    private int myTotal;
    private int[] showValues;
    private List<GoldRushCodec.Total> totals = List.of();
    private float showdownAt = -100;
    private final boolean[] flipped = new boolean[GoldRushRules.TILES];
    private int hover = -1;
    private final List<String> facts = new ArrayList<>();

    public GoldRushView(GameRenderContext ctx) {
        this.ctx = ctx;
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            Random r = new Random(t * 31L + 7); // fixed per tile so the dirt never flickers
            for (int i = 0; i < SPECKLES; i++) {
                speckles[t][i * 3] = 12 + r.nextFloat() * (TILE - 24);
                speckles[t][i * 3 + 1] = 12 + r.nextFloat() * (TILE - 24);
                speckles[t][i * 3 + 2] = 3 + r.nextFloat() * 5;
            }
            dugAt[t] = -100;
        }
        Random r = new Random(99);
        for (int i = 0; i < STARS; i++) {
            starX[i] = r.nextFloat() * 960;
            starY[i] = 330 + r.nextFloat() * 210;
            starP[i] = r.nextFloat() * MathUtils.PI2;
        }
    }

    @Override public MinigameId id() { return MinigameId.GOLD_RUSH; }
    @Override public boolean drawsOwnBackground() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
    }

    private static float tileX(int t) { return 292 + (t % 3) * STEP; }
    private static float tileY(int t) { return 334 - (t / 3) * STEP; }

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
                fact("PICKED p" + (p.playerId() + 1));
            }
            case GoldRushCodec.EV_DIG_RESULT -> {
                GoldRushCodec.DigResult r = GoldRushCodec.decodeDigResult(body);
                known[r.tile()] = true;
                myValue[r.tile()] = r.value();
                myShare[r.tile()] = r.share();
                myTotal += r.share();
                ctx.audio.play(r.share() > 0 ? Sfx.COIN : r.share() < 0 ? Sfx.BOOM : Sfx.THUD);
                float cx = tileX(r.tile()) + TILE / 2, cy = tileY(r.tile()) + TILE / 2;
                if (r.value() > 0) ctx.particles.sparkle(cx, cy, 12 + 4 * r.value());
                if (r.value() < 0) ctx.shake.shake(5, 0.3f);
                fact("DIG_RESULT tile " + (r.tile() + 1) + " = " + r.value() + " (share " + r.share() + ")");
            }
            case GoldRushCodec.EV_PHASE_DUG -> {
                GoldRushCodec.PhaseDug d = GoldRushCodec.decodePhaseDug(body);
                picking = false;
                StringBuilder sb = new StringBuilder("PHASE_DUG");
                for (GoldRushCodec.Dig dig : d.digs()) {
                    if (dugBy[dig.tile()] == 0) {
                        dugAt[dig.tile()] = time;
                        ctx.particles.dust(tileX(dig.tile()) + TILE / 2, tileY(dig.tile()) + 30);
                    }
                    dugBy[dig.tile()] |= 1 << dig.playerId();
                    availableMask &= ~(1 << dig.tile());
                    sb.append(" p").append(dig.playerId() + 1).append("->").append(dig.tile() + 1);
                }
                if (!d.digs().isEmpty()) ctx.audio.play(Sfx.DIG);
                fact(sb.toString());
            }
            case GoldRushCodec.EV_SHOWDOWN -> {
                GoldRushCodec.Showdown s = GoldRushCodec.decodeShowdown(body);
                showValues = s.values();
                for (int t = 0; t < GoldRushRules.TILES; t++) dugBy[t] = s.dugByMask()[t];
                totals = s.totals();
                showdownAt = time;
                picking = false;
                fact("SHOWDOWN all values + totals");
            }
            case GoldRushCodec.EV_STATE_SYNC -> onSync(GoldRushCodec.decodeStateSync(body));
            default -> { }
        }
    }

    private void onSync(GoldRushCodec.StateSync s) {
        phase = s.phase();
        availableMask = s.availableMask();
        System.arraycopy(s.dugByMask(), 0, dugBy, 0, GoldRushRules.TILES);
        myTotal = 0;
        for (GoldRushCodec.MyResult r : s.myResults()) {
            known[r.tile()] = true;
            myValue[r.tile()] = r.value();
            myShare[r.tile()] = r.share();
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

    private int tileAt(float x, float y) {
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            if (x >= tileX(t) && x <= tileX(t) + TILE && y >= tileY(t) && y <= tileY(t) + TILE) return t;
        }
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
        int t = tileAt(x, y);
        if (t < 0) return false;
        choose(t);
        return true;
    }

    @Override
    public void mouseMoved(float x, float y) {
        hover = tileAt(x, y);
    }

    @Override public Actor buildUi(Skin skin) { return null; }
    @Override public void fixedTick() {}

    @Override
    public void update(float delta) {
        time += delta;
        if (showValues == null) return;
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            if (flipped[t] || time < showdownAt + t * FLIP + FLIP / 2) continue;
            flipped[t] = true;
            float cx = tileX(t) + TILE / 2, cy = tileY(t) + TILE / 2;
            int v = showValues[t];
            if (v > 0) {
                ctx.particles.sparkle(cx, cy, 25);
                ctx.audio.play(Sfx.COIN, 0.8f, 0.9f + v * 0.05f);
            } else if (v < 0) {
                ctx.shake.shake(8, 0.4f);
                ctx.particles.burst(cx, cy, 30, 60, 220, -300, 0.9f, Color.valueOf("8B5A2B"), Color.valueOf("FF8A3D"));
                ctx.audio.play(Sfx.BOOM);
            } else {
                ctx.particles.dust(cx, cy);
                ctx.audio.play(Sfx.THUD);
            }
        }
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {
        Batch b = r.batch;
        drawSky(b);
        b.setColor(WOOD_DARK);
        r.tex.roundedPatch(18).draw(b, BOARD_X - 6, BOARD_Y - 6, BOARD + 12, BOARD + 12);
        b.setColor(WOOD);
        r.tex.roundedPatch(18).draw(b, BOARD_X, BOARD_Y, BOARD, BOARD);
        for (int t = 0; t < GoldRushRules.TILES; t++) drawTile(b, t);
        b.setColor(Color.WHITE);
    }

    private void drawSky(Batch b) {
        int bands = 30;
        for (int i = 0; i < bands; i++) {
            b.setColor(tmp.set(SKY_BOTTOM).lerp(SKY_TOP, i / (float) (bands - 1)));
            b.draw(ctx.tex.white, 0, i * 540f / bands, 960, 540f / bands + 1);
        }
        for (int i = 0; i < STARS; i++) {
            b.setColor(tmp.set(1, 1, 0.9f, 0.3f + 0.5f * (0.5f + 0.5f * MathUtils.sin(time * 2 + starP[i]))));
            b.draw(ctx.tex.circle, starX[i], starY[i], 3, 3);
        }
        // distant mesas
        b.setColor(MESA);
        b.draw(ctx.tex.white, 0, 0, 960, 250);
        b.draw(ctx.tex.white, 40, 250, 190, 70);
        b.draw(ctx.tex.white, 700, 250, 240, 50);
        b.draw(ctx.tex.white, 760, 300, 120, 30);
        b.draw(ctx.tex.white, 0, 250, 90, 30);
        b.setColor(Color.WHITE);
    }

    private void drawTile(Batch b, int t) {
        float x = tileX(t), y = tileY(t);
        boolean dug = dugBy[t] != 0;
        boolean revealed = flipped[t];
        float flipT = showValues == null ? -1 : (time - showdownAt - t * FLIP) / FLIP;
        float sx = 1f;
        if (flipT >= 0 && flipT < 1) {
            sx = flipT < 0.5f ? 1 - Interpolation.pow2In.apply(flipT * 2) : Interpolation.pow2Out.apply((flipT - 0.5f) * 2);
        }
        float scale = 1f;
        boolean canPick = picking && myPick < 0 && !dug && (availableMask & (1 << t)) != 0;
        if (t == hover && canPick) scale = 1.04f;
        if (t == myPick) scale = 1f + 0.08f * Math.max(0, 1 - (time - myPickAt) / 0.3f) * MathUtils.sin((time - myPickAt) * 20);
        float pop = dugAt[t] > 0 ? Math.max(0, 1 - (time - dugAt[t]) / 0.4f) : 0;
        scale *= 1f + 0.1f * pop;
        float w = TILE * scale * sx, h = TILE * scale;
        float dx = x + (TILE - w) / 2, dy = y + (TILE - h) / 2;
        float cx = x + TILE / 2, cy = y + TILE / 2;

        if (!dug && !revealed && ctx.assets.has(DIRT_IMAGE)) {
            b.setColor(t == hover && canPick ? tmp.set(1.15f, 1.15f, 1.15f, 1f) : tmp.set(Color.WHITE));
            b.draw(ctx.assets.texture(DIRT_IMAGE), dx, dy, w, h);
            ctx.fonts.draw(b, FontStyle.BODY_16, String.valueOf(tileKey(t)), dx + 10, dy + h - 8, tmp2.set(1, 1, 1, 0.5f), Align.left);
        } else if (!dug && !revealed) {
            Color c = t == hover && canPick ? tmp.set(DIRT).lerp(Color.WHITE, 0.15f) : tmp.set(DIRT);
            b.setColor(c);
            ctx.tex.roundedPatch(14).draw(b, dx, dy, w, h);
            b.setColor(tmp.set(DIRT).lerp(Color.BLACK, 0.3f));
            for (int i = 0; i < SPECKLES; i++) {
                float s = speckles[t][i * 3 + 2] * scale;
                float px = dx + speckles[t][i * 3] * scale * sx;
                b.draw(ctx.tex.circle, px, dy + speckles[t][i * 3 + 1] * scale, s * sx, s);
            }
            ctx.fonts.draw(b, FontStyle.BODY_16, String.valueOf(tileKey(t)), dx + 10, dy + h - 8, tmp2.set(1, 1, 1, 0.35f), Align.left);
        } else {
            b.setColor(WOOD_DARK);
            ctx.tex.roundedPatch(14).draw(b, dx, dy, w, h);
            b.setColor(HOLE);
            b.draw(ctx.tex.circle, dx + w * 0.1f, dy + h * 0.12f, w * 0.8f, h * 0.7f);
            if (sx > 0.3f) {
                if (revealed) drawValue(b, showValues[t], cx, cy, true);
                else if (known[t]) drawValue(b, myValue[t], cx, cy, true);
                else ctx.fonts.drawCentered(b, FontStyle.TITLE_48, "?", cx, cy + 6, UNKNOWN);
            }
            drawDiggers(b, t, x, y);
            if (known[t] && sx > 0.3f) {
                PlayerInfo me = model.players.get(myId);
                Color mine = me != null ? Palette.player(me.colorIdx()) : Palette.GOLD;
                String share = (myShare[t] >= 0 ? "+" : "") + myShare[t];
                ctx.fonts.draw(b, FontStyle.TITLE_32, share, x + TILE - 6, y + TILE - 4, mine, Align.right);
            }
        }
        if (t == myPick && picking) {
            PlayerInfo me = model.players.get(myId);
            Color mine = me != null ? Palette.player(me.colorIdx()) : Palette.GOLD;
            float a = 0.6f + 0.4f * (0.5f + 0.5f * MathUtils.sin(time * 6));
            b.setColor(tmp.set(mine).mul(1, 1, 1, a));
            ctx.tex.roundedPatch(14).draw(b, x - 4, y - 4, TILE + 8, 4);
            ctx.tex.roundedPatch(14).draw(b, x - 4, y + TILE, TILE + 8, 4);
            b.draw(ctx.tex.white, x - 4, y - 4, 4, TILE + 8);
            b.draw(ctx.tex.white, x + TILE, y - 4, 4, TILE + 8);
            if (me != null) BadgeRenderer.draw(b, ctx.tex, me.colorIdx(), x + TILE - 14, y + TILE - 14, 16, mine);
            ctx.fonts.draw(b, FontStyle.BODY_16, "LOCKED", cx, y + 22, Palette.TEXT, Align.center);
        }
        b.setColor(Color.WHITE);
    }

    private static int tileKey(int t) {
        for (int k = 1; k <= 9; k++) if (KEY_TO_TILE[k] == t) return k;
        return 0;
    }

    private void drawDiggers(Batch b, int t, float x, float y) {
        int n = 0;
        for (int id = 0; id < GameConstants.MAX_PLAYERS; id++) {
            if ((dugBy[t] & (1 << id)) == 0) continue;
            PlayerInfo p = model.players.get(id);
            if (p == null) continue;
            ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), x + 16 + n * 22, y + 14, 20, 1f);
            n++;
        }
    }

    /** Gold pile / bar / nugget / pebbles / TNT, from files if present, else simple shapes. */
    private void drawValue(Batch b, int value, float cx, float cy, boolean withText) {
        drawValue(b, value, cx, cy, withText, 64);
    }

    private void drawValue(Batch b, int value, float cx, float cy, boolean withText, float imageSize) {
        String path = switch (value) {
            case 5 -> "goldrush/gold_big.png";
            case 3 -> "goldrush/gold_bar.png";
            case 1 -> "goldrush/nugget.png";
            case 0 -> "goldrush/pebbles.png";
            default -> "goldrush/tnt.png";
        };
        float bob = MathUtils.sin(time * 3 + cx) * 2;
        if (ctx.assets.has(path)) {
            b.setColor(Color.WHITE);
            b.draw(ctx.assets.texture(path), cx - imageSize / 2, cy - imageSize * 0.4f + bob, imageSize, imageSize);
        } else {
            switch (value) {
                case 5 -> {
                    b.setColor(tmp.set(Palette.GOLD).mul(1, 1, 1, 0.35f));
                    b.draw(ctx.tex.glow, cx - 50, cy - 40, 100, 100);
                    b.setColor(Palette.GOLD);
                    b.draw(ctx.tex.circle, cx - 26, cy - 18 + bob, 52, 40);
                    b.draw(ctx.tex.circle, cx - 14, cy + 4 + bob, 28, 24);
                }
                case 3 -> {
                    b.setColor(Palette.GOLD);
                    ctx.tex.roundedPatch(6).draw(b, cx - 26, cy - 6 + bob, 52, 22);
                    b.setColor(tmp.set(Palette.GOLD).lerp(Color.WHITE, 0.4f));
                    b.draw(ctx.tex.white, cx - 18, cy + 8 + bob, 36, 3);
                }
                case 1 -> {
                    b.setColor(Palette.GOLD);
                    b.draw(ctx.tex.circle, cx - 12, cy - 4 + bob, 24, 20);
                }
                case 0 -> {
                    b.setColor(Palette.TEXT_MUTED);
                    b.draw(ctx.tex.circle, cx - 20, cy - 4, 14, 12);
                    b.draw(ctx.tex.circle, cx - 2, cy - 2, 18, 14);
                    b.draw(ctx.tex.circle, cx + 10, cy - 8, 12, 10);
                }
                default -> {
                    b.setColor(Palette.DANGER);
                    ctx.tex.roundedPatch(4).draw(b, cx - 18, cy - 14 + bob, 36, 30);
                    b.setColor(Palette.GOLD);
                    b.draw(ctx.tex.white, cx - 1, cy + 16 + bob, 2, 10);
                    b.draw(ctx.tex.glow, cx - 6, cy + 22 + bob, 12, 12);
                }
            }
        }
        b.setColor(Color.WHITE);
        if (withText) ctx.fonts.draw(b, FontStyle.TITLE_32, String.valueOf(value), cx, cy - 22, value < 0 ? Palette.DANGER : Palette.TEXT, Align.center);
    }

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        drawPlayersPanel(b);
        drawInfoPanel(b);
        String hint = picking && myPick < 0 ? "Click a tile or press 1–9 (numpad layout), then wait for the others"
                : picking ? "Locked in. Waiting for the others…" : "";
        if (!hint.isEmpty()) r.fonts.draw(b, FontStyle.BODY_16, hint, 480, 40, Palette.TEXT_MUTED, Align.center);
        if (showValues != null) drawTotals(b);
    }

    private void drawPlayersPanel(Batch b) {
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        ctx.tex.roundedPatch(18).draw(b, 30, 80, 220, 380);
        b.setColor(Color.WHITE);
        ctx.fonts.draw(b, FontStyle.BODY_16, "MINERS", 140, 446, Palette.TEXT_MUTED, Align.center);
        float y = 400;
        for (int id : seats) {
            PlayerInfo p = model.players.get(id);
            if (p == null) continue;
            ctx.avatars.draw(b, p.avatarIdx(), p.colorIdx(), 66, y, 44, p.connected() ? 1f : 0.4f);
            ctx.fonts.draw(b, FontStyle.BODY_16, id == myId ? p.name() + " (you)" : p.name(), 96, y + 8, Palette.TEXT, Align.left);
            if ((pickedMask & (1 << id)) != 0 && picking) drawCheck(b, 228, y);
            y -= 60;
        }
        ctx.fonts.draw(b, FontStyle.TITLE_32, String.valueOf(myTotal), 140, 140, Palette.GOLD, Align.center);
        ctx.fonts.draw(b, FontStyle.BODY_16, "yours (secret)", 140, 100, Palette.TEXT_MUTED, Align.center);
    }

    private void drawCheck(Batch b, float x, float y) {
        b.setColor(Palette.SUCCESS);
        b.draw(ctx.tex.white, x - 8, y - 2, 0, 1.5f, 8, 3, 1, 1, -45);
        b.draw(ctx.tex.white, x - 3, y - 7, 0, 1.5f, 14, 3, 1, 1, 50);
        b.setColor(Color.WHITE);
    }

    private void drawInfoPanel(Batch b) {
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        ctx.tex.roundedPatch(18).draw(b, 710, 80, 220, 380);
        b.setColor(Color.WHITE);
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
        }
        float y = 270;
        for (int i = 0; i < LEGEND_VALUES.length; i++) {
            drawValue(b, LEGEND_VALUES[i], 748, y - 4, false, 28);
            ctx.fonts.draw(b, FontStyle.BODY_16, GoldRushRules.tileName(LEGEND_VALUES[i]), 784, y + 10, Palette.TEXT, Align.left);
            ctx.fonts.draw(b, FontStyle.BODY_16, LEGEND_VALUES[i] + "  ×" + LEGEND_COUNTS[i], 784, y - 8, Palette.TEXT_MUTED, Align.left);
            y -= 40;
        }
    }

    private void drawTotals(Batch b) {
        float start = showdownAt + GoldRushRules.TILES * FLIP + 0.3f;
        float t = MathUtils.clamp((time - start) / 0.6f, 0, 1);
        if (t <= 0) return;
        float y = MathUtils.lerp(-200, 60, Interpolation.swingOut.apply(t));
        float h = 60 + totals.size() * 34;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.96f));
        ctx.tex.roundedPatch(18).draw(b, 250, y, 460, h);
        b.setColor(Color.WHITE);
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
            ctx.fonts.draw(b, FontStyle.BODY_16, p.name(), 296, ry + 8, Palette.TEXT, Align.left);
            float barW = 180f * Math.max(0, tt.total()) / max * Math.min(1f, (time - start) / 1.2f);
            b.setColor(Palette.player(p.colorIdx()));
            if (barW > 6) ctx.tex.roundedPatch(3).draw(b, 440, ry - 6, barW, 12);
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

    @Override public void dispose() {}
}
