package evogen.client.games.race;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Align;
import evogen.client.fx.TextureFactory;
import evogen.client.services.FontStyle;
import evogen.client.services.Fonts;
import evogen.client.services.Palette;
import evogen.common.game.GameConstants;

final class BroadcastHud {
    private static final float REFRESH = 0.25f;
    private static final float TOWER_X = 12, TOWER_TOP = 528, TOWER_W = 196, HEADER_H = 30, ROW_H = 19;
    private static final int LIGHTS = 5;
    private static final float LIGHT_PITCH = 46, LIGHT_W = 38, LIGHT_H = 84, LIGHT_Y = 404, LIGHT_D = 28;
    private static final float LIGHTS_FADE = 0.8f;
    private static final float L3_X = 40, L3_Y = 64, L3_H = 44, L3_HOLD = 3.2f, L3_SLIDE = 0.35f;
    private static final int L3_QUEUE = 6;
    private static final float TEL_X = 794, TEL_Y = 14, TEL_W = 154, TEL_H = 74;
    private static final float DRS_Y = TEL_Y + TEL_H + 6, DRS_H = 24;
    /** Damage readout, above the DRS panel; the bar turns red from half damage, where the car starts to smoke. */
    private static final float DMG_Y = DRS_Y + DRS_H + 6, DMG_H = 24, DMG_BAR_X = 46, DMG_BAR_W = 62, DMG_BAR_H = 8;
    private static final int DMG_MAX = 100, DMG_RED_FROM = 50;
    /**
     * The position box ends below the tower's 16th row (TOWER_TOP - HEADER_H - 16 * ROW_H = 194). The lap time and the
     * sector strip sit in the right column above the telemetry, DRS and damage panels: on the left they overlapped a
     * full 16-car tower.
     */
    private static final float POS_X = 12, POS_Y = 114, POS_W = 150, POS_H = 72;
    /** The tyre rule: compound, wear and the box call, above the damage panel's row. */
    private static final float TYRE_Y = DMG_Y + DMG_H + 6, TYRE_H = 24;
    private static final float SEC_X = TEL_X, SEC_W = TEL_W, SEC_Y = TYRE_Y + TYRE_H + 6, SEC_H = 20, SEC_GAP = 3;
    private static final float LAPT_X = TEL_X, LAPT_W = TEL_W, LAPT_Y = SEC_Y + SEC_H + 6, LAPT_H = 30, LAPT_HOLD = 3f, LAPT_FADE = 1f;
    private static final float WRONG_Y = 380, WRONG_W = 300, WRONG_H = 46, WRONG_BLINK = 6f;
    private static final float TAG_H = 16, TAG_BAR = 4, TAG_PAD = 5;
    static final int DRS_HIDDEN = 0, DRS_OFF = 1, DRS_AVAILABLE = 2, DRS_OPEN = 3;

    private static final Color PANEL = Color.valueOf("0B0B12"), ROW = Color.valueOf("15141F"), ROW_ME = Color.valueOf("2C2944");
    private static final Color POS_BG = Color.valueOf("F2F2F5"), POS_TEXT = Color.valueOf("0B0B12");
    private static final Color LIGHT_RED = Color.valueOf("FF1E1E"), LIGHT_DARK = Color.valueOf("2A1012");
    private static final Color LIVE_RED = Color.valueOf("E10600"), DRS_GREEN = Color.valueOf("2BD46A");
    private static final Color GREY = Color.valueOf("8A8796"), PURPLE = Palette.LAP_PURPLE;
    private static final Color THROTTLE = Color.valueOf("2BD46A"), BRAKE = Color.valueOf("FF2D2D");
    private static final String[] POS = new String[GameConstants.MAX_PLAYERS];
    static {
        for (int i = 0; i < POS.length; i++) POS[i] = String.valueOf(i + 1);
    }

    private final Fonts fonts;
    private final TextureFactory tex;
    private final Color tmp = new Color();
    private final StringBuilder[] gap = new StringBuilder[GameConstants.MAX_PLAYERS];
    private final StringBuilder lapText = new StringBuilder(), speedText = new StringBuilder();
    private final StringBuilder posText = new StringBuilder(), totalText = new StringBuilder(), myLapText = new StringBuilder();
    private boolean showPosition;
    private final StringBuilder lapTimeText = new StringBuilder(16);
    private Color lapTimeColor = Palette.TEXT;
    private float lapTimeAt = -1000f;
    private String headerLabel = "LAP";
    private float refresh;
    private boolean dirty = true;
    private final String[] l3Title = new String[L3_QUEUE], l3Detail = new String[L3_QUEUE];
    private final Color[] l3Accent = new Color[L3_QUEUE];
    private int l3Head, l3Count;
    private float l3Time;
    private float throttle, brake;

    BroadcastHud(Fonts fonts, TextureFactory tex) {
        this.fonts = fonts;
        this.tex = tex;
        for (int i = 0; i < gap.length; i++) gap[i] = new StringBuilder(12);
    }

    boolean tick(float delta) {
        refresh -= delta;
        if (l3Count > 0) {
            l3Time += delta;
            if (l3Time > L3_HOLD + 2 * L3_SLIDE) {
                l3Head = (l3Head + 1) % L3_QUEUE;
                l3Count--;
                l3Time = 0;
            }
        }
        if (refresh > 0 && !dirty) return false;
        refresh = REFRESH;
        dirty = false;
        return true;
    }

    void lowerThird(String title, String detail, Color accent) {
        if (l3Count == L3_QUEUE) return;
        int slot = (l3Head + l3Count) % L3_QUEUE;
        l3Title[slot] = title;
        l3Detail[slot] = detail;
        l3Accent[slot] = accent;
        if (l3Count == 0) l3Time = 0;
        l3Count++;
    }

    void setLap(int lap, int laps) {
        headerLabel = "LAP";
        lapText.setLength(0);
        lapText.append(lap).append(" / ").append(laps);
    }

    void setClock(String label, int seconds) {
        headerLabel = label;
        lapText.setLength(0);
        lapText.append(seconds / 60).append(':');
        if (seconds % 60 < 10) lapText.append('0');
        lapText.append(seconds % 60);
    }

    void setLapTime(int row, float seconds) {
        StringBuilder s = gap[row];
        s.setLength(0);
        if (seconds <= 0) s.append("NO TIME");
        else s.append(lapTime(seconds));
    }

    /** Race only: my place, the field size and my own lap (not the leader's, which the tower header shows). */
    void setPosition(int place, int total, int lap, int laps) {
        showPosition = place > 0;
        posText.setLength(0);
        posText.append('P').append(place);
        totalText.setLength(0);
        totalText.append("/ ").append(total);
        myLapText.setLength(0);
        myLapText.append("LAP ").append(lap).append(" / ").append(laps);
    }

    void hidePosition() { showPosition = false; }

    /** The local driver's lap time, shown for a few seconds in the colour of its rating. */
    void showLapTime(float seconds, Color color, float now) {
        lapTimeText.setLength(0);
        lapTimeText.append("LAP  ");
        int m = (int) (seconds / 60);
        lapTimeText.append(m).append(':');
        float rest = seconds - m * 60;
        if (rest < 10) lapTimeText.append('0');
        appendSeconds(lapTimeText, rest);
        lapTimeColor = color;
        lapTimeAt = now;
    }

    void setSpeed(int kmh) {
        speedText.setLength(0);
        speedText.append(kmh);
    }

    void setGap(int row, boolean leader, boolean finished, float seconds, int lapsDown) {
        StringBuilder s = gap[row];
        s.setLength(0);
        if (finished) s.append("FIN");
        else if (leader) s.append("LEADER");
        else if (lapsDown > 0) s.append('+').append(lapsDown).append(lapsDown == 1 ? " LAP" : " LAPS");
        else appendSeconds(s.append('+'), seconds);
    }

    /** Elimination mode: the row of a car that is out. */
    void setOut(int row) {
        gap[row].setLength(0);
        gap[row].append("OUT");
    }

    static StringBuilder appendSeconds(StringBuilder s, float seconds) {
        int ms = Math.max(0, Math.round(seconds * 1000));
        s.append(ms / 1000).append('.');
        int frac = ms % 1000;
        if (frac < 100) s.append('0');
        if (frac < 10) s.append('0');
        return s.append(frac);
    }

    static String lapTime(float seconds) {
        int m = (int) (seconds / 60);
        StringBuilder s = new StringBuilder().append(m).append(':');
        float rest = seconds - m * 60;
        if (rest < 10) s.append('0');
        return appendSeconds(s, rest).toString();
    }

    private void rect(Batch b, float x, float y, float w, float h, Color c, float alpha) {
        b.setColor(tmp.set(c).mul(1, 1, 1, alpha));
        b.draw(tex.white, x, y, w, h);
    }

    void drawTowerHeader(Batch b) {
        float y = TOWER_TOP - HEADER_H;
        rect(b, TOWER_X, y, TOWER_W, HEADER_H, PANEL, 0.92f);
        rect(b, TOWER_X, y, 4, HEADER_H, LIVE_RED, 1f);
        fonts.draw(b, FontStyle.MONO_14, headerLabel, TOWER_X + 14, y + 21, GREY, Align.left);
        fonts.draw(b, FontStyle.RACE_24, lapText, TOWER_X + TOWER_W - 10, y + 25, Palette.TEXT, Align.right);
    }

    void drawTowerRow(Batch b, int row, String code, Color team, boolean me, boolean finished) {
        float y = TOWER_TOP - HEADER_H - 2 - (row + 1) * ROW_H;
        rect(b, TOWER_X, y, TOWER_W, ROW_H - 1, me ? ROW_ME : ROW, 0.9f);
        rect(b, TOWER_X, y, 24, ROW_H - 1, POS_BG, 1f);
        fonts.draw(b, FontStyle.BODY_16, POS[Math.min(row, POS.length - 1)], TOWER_X + 12, y + 15, POS_TEXT, Align.center);
        rect(b, TOWER_X + 28, y + 3, 4, ROW_H - 7, team, 1f);
        fonts.draw(b, FontStyle.BODY_16, code, TOWER_X + 40, y + 15, Palette.TEXT, Align.left);
        fonts.draw(b, FontStyle.MONO_14, gap[row], TOWER_X + TOWER_W - 8, y + 14, finished ? Palette.GOLD : GREY, Align.right);
    }

    void drawStartLights(Batch b, int lit, float fade) {
        if (fade <= 0) return;
        float x0 = 480 - LIGHT_PITCH * (LIGHTS - 1) / 2f;
        rect(b, x0 - LIGHT_W / 2 - 8, LIGHT_Y + LIGHT_H - 6, LIGHT_PITCH * (LIGHTS - 1) + LIGHT_W + 16, 10, PANEL, fade);
        for (int i = 0; i < LIGHTS; i++) {
            float cx = x0 + i * LIGHT_PITCH;
            b.setColor(tmp.set(PANEL).mul(1, 1, 1, 0.95f * fade));
            tex.roundedPatch(8).draw(b, cx - LIGHT_W / 2, LIGHT_Y, LIGHT_W, LIGHT_H);
            boolean on = i < lit;
            for (int k = 0; k < 2; k++) {
                float cy = LIGHT_Y + 22 + k * 40;
                b.setColor(tmp.set(on ? LIGHT_RED : LIGHT_DARK).mul(1, 1, 1, fade));
                b.draw(tex.circle, cx - LIGHT_D / 2, cy - LIGHT_D / 2, LIGHT_D, LIGHT_D);
                if (on) {
                    b.setColor(tmp.set(LIGHT_RED).mul(1, 1, 1, 0.45f * fade));
                    b.draw(tex.glow, cx - LIGHT_D * 1.3f, cy - LIGHT_D * 1.3f, LIGHT_D * 2.6f, LIGHT_D * 2.6f);
                }
            }
        }
        b.setColor(Color.WHITE);
    }

    static float lightsFade(float sinceOut) {
        return sinceOut < 0 ? 1 : 1 - MathUtils.clamp(sinceOut / LIGHTS_FADE, 0, 1);
    }

    void drawLowerThird(Batch b) {
        if (l3Count == 0) return;
        String title = l3Title[l3Head], detail = l3Detail[l3Head];
        Color accent = l3Accent[l3Head];
        float in = Interpolation.pow2Out.apply(MathUtils.clamp(l3Time / L3_SLIDE, 0, 1));
        float out = Interpolation.pow2In.apply(MathUtils.clamp((l3Time - L3_HOLD - L3_SLIDE) / L3_SLIDE, 0, 1));
        float w = 24 + fonts.width(FontStyle.RACE_24, title) + (detail != null ? 18 + fonts.width(FontStyle.BODY_16, detail) : 0) + 16;
        float x = L3_X - (w + L3_X) * (1 - in) - (w + L3_X) * out;
        rect(b, x, L3_Y, w, L3_H, PANEL, 0.92f);
        rect(b, x, L3_Y, 8, L3_H, accent, 1f);
        rect(b, x, L3_Y, w, 3, accent, 1f);
        fonts.draw(b, FontStyle.RACE_24, title, x + 22, L3_Y + 33, Palette.TEXT, Align.left);
        if (detail != null) {
            fonts.draw(b, FontStyle.BODY_16, detail, x + 22 + fonts.width(FontStyle.RACE_24, title) + 18, L3_Y + 29, accent, Align.left);
        }
        b.setColor(Color.WHITE);
    }

    /** Pedal bars show the level pressed, 0..1 (a pad's trigger travel, or full for a key). */
    void drawTelemetry(Batch b, float delta, float throttleLevel, float brakeLevel) {
        float k = 1f - (float) Math.exp(-14f * delta);
        throttle += (throttleLevel - throttle) * k;
        brake += (brakeLevel - brake) * k;
        rect(b, TEL_X, TEL_Y, TEL_W, TEL_H, PANEL, 0.9f);
        rect(b, TEL_X, TEL_Y + TEL_H - 3, TEL_W, 3, LIVE_RED, 1f);
        fonts.draw(b, FontStyle.RACE_24, speedText, TEL_X + 86, TEL_Y + 52, Palette.TEXT, Align.right);
        fonts.draw(b, FontStyle.MONO_14, "KM/H", TEL_X + 90, TEL_Y + 46, GREY, Align.left);
        bar(b, TEL_Y + 18, "THR", throttle, THROTTLE);
        bar(b, TEL_Y + 6, "BRK", brake, BRAKE);
        b.setColor(Color.WHITE);
    }

    private void bar(Batch b, float y, String label, float v, Color c) {
        fonts.draw(b, FontStyle.MONO_14, label, TEL_X + 8, y + 10, GREY, Align.left);
        float x = TEL_X + 42, w = TEL_W - 50;
        rect(b, x, y, w, 8, ROW_ME, 1f);
        rect(b, x, y, w * MathUtils.clamp(v, 0, 1), 8, c, 1f);
    }

    private final StringBuilder damageText = new StringBuilder(4);
    private int damage = -1;

    /** Damage in percent; the text is rebuilt only when the number changes. */
    void setDamage(int percent) {
        if (percent == damage) return;
        damage = percent;
        damageText.setLength(0);
        damageText.append(percent).append('%');
    }

    void drawDamage(Batch b) {
        if (damage < 0) return;
        Color c = damage >= DMG_RED_FROM ? BRAKE : damage > 0 ? Palette.GOLD : THROTTLE;
        rect(b, TEL_X, DMG_Y, TEL_W, DMG_H, PANEL, 0.9f);
        fonts.draw(b, FontStyle.MONO_14, "DMG", TEL_X + 8, DMG_Y + 17, GREY, Align.left);
        rect(b, TEL_X + DMG_BAR_X, DMG_Y + (DMG_H - DMG_BAR_H) / 2, DMG_BAR_W, DMG_BAR_H, ROW_ME, 1f);
        rect(b, TEL_X + DMG_BAR_X, DMG_Y + (DMG_H - DMG_BAR_H) / 2, DMG_BAR_W * damage / DMG_MAX, DMG_BAR_H, c, 1f);
        fonts.draw(b, FontStyle.MONO_14, damageText, TEL_X + TEL_W - 8, DMG_Y + 17, c, Align.right);
        b.setColor(Color.WHITE);
    }

    void drawDrs(Batch b, int state) {
        if (state == DRS_HIDDEN) return;
        float x = TEL_X, w = TEL_W;
        if (state == DRS_OPEN) {
            rect(b, x, DRS_Y, w, DRS_H, DRS_GREEN, 1f);
            fonts.draw(b, FontStyle.BODY_16, "DRS", x + w / 2, DRS_Y + 18, PANEL, Align.center);
        } else if (state == DRS_AVAILABLE) {
            rect(b, x, DRS_Y, w, DRS_H, PANEL, 0.9f);
            outline(b, x, DRS_Y, w, DRS_H, DRS_GREEN);
            fonts.draw(b, FontStyle.BODY_16, "DRS AVAILABLE", x + w / 2, DRS_Y + 18, DRS_GREEN, Align.center);
        } else {
            rect(b, x, DRS_Y, w, DRS_H, PANEL, 0.75f);
            fonts.draw(b, FontStyle.BODY_16, "DRS", x + w / 2, DRS_Y + 18, GREY, Align.center);
        }
        b.setColor(Color.WHITE);
    }

    private void outline(Batch b, float x, float y, float w, float h, Color c) {
        rect(b, x, y, w, 2, c, 1f);
        rect(b, x, y + h - 2, w, 2, c, 1f);
        rect(b, x, y, 2, h, c, 1f);
        rect(b, x + w - 2, y, 2, h, c, 1f);
    }

    void drawLive(Batch b, float time) {
        float x = 886, y = 508, w = 62, h = 22;
        rect(b, x, y, w, h, LIVE_RED, 0.95f);
        float a = 0.6f + 0.4f * MathUtils.sin(time * 3);
        b.setColor(tmp.set(Color.WHITE).mul(1, 1, 1, a));
        b.draw(tex.circle, x + 7, y + 7, 8, 8);
        fonts.draw(b, FontStyle.BODY_16, "LIVE", x + 20, y + 17, Color.WHITE, Align.left);
        b.setColor(Color.WHITE);
    }

    void drawCameraHint(Batch b, CharSequence label, int rows, float alpha) {
        if (alpha <= 0) return;
        // beside the tower's header: under the tower it ran into the last rows and the position box of a 16-car field
        fonts.draw(b, FontStyle.MONO_14, label, TOWER_X + TOWER_W + 10, TOWER_TOP - 8, tmp.set(GREY).mul(1, 1, 1, alpha), Align.left);
    }

    /** Big "P2 / 3" with my lap beneath, bottom left above the lower third. */
    void drawPosition(Batch b) {
        if (!showPosition) return;
        rect(b, POS_X, POS_Y, POS_W, POS_H, PANEL, 0.9f);
        rect(b, POS_X, POS_Y, 4, POS_H, LIVE_RED, 1f);
        fonts.draw(b, FontStyle.TITLE_48, posText, POS_X + 16, POS_Y + 62, Palette.TEXT, Align.left);
        fonts.draw(b, FontStyle.RACE_24, totalText, POS_X + POS_W - 10, POS_Y + 62, GREY, Align.right);
        fonts.draw(b, FontStyle.MONO_14, myLapText, POS_X + 16, POS_Y + 14, GREY, Align.left);
        b.setColor(Color.WHITE);
    }

    void drawLapTime(Batch b, float now) {
        float age = now - lapTimeAt;
        if (age < 0 || age > LAPT_HOLD + LAPT_FADE) return;
        float a = 1f - MathUtils.clamp((age - LAPT_HOLD) / LAPT_FADE, 0, 1);
        rect(b, LAPT_X, LAPT_Y, LAPT_W, LAPT_H, PANEL, 0.9f * a);
        rect(b, LAPT_X, LAPT_Y, 4, LAPT_H, lapTimeColor, a);
        fonts.draw(b, FontStyle.BODY_16, lapTimeText, LAPT_X + LAPT_W / 2 + 2, LAPT_Y + 21, tmp.set(lapTimeColor).mul(1, 1, 1, a), Align.center);
        b.setColor(Color.WHITE);
    }

    void drawWrongWay(Batch b, float time) {
        float a = 0.65f + 0.35f * MathUtils.sin(time * WRONG_BLINK);
        float x = 480 - WRONG_W / 2;
        rect(b, x, WRONG_Y, WRONG_W, WRONG_H, LIVE_RED, 0.85f * a);
        rect(b, x, WRONG_Y, WRONG_W, 3, Color.WHITE, a);
        fonts.draw(b, FontStyle.RACE_24, "WRONG WAY", 480, WRONG_Y + 33, tmp.set(Color.WHITE).mul(1, 1, 1, a), Align.center);
        b.setColor(Color.WHITE);
    }

    /** A name tag centred on x with its bottom edge at y: team colour bar plus the short driver code. */
    void drawNameTag(Batch b, float x, float y, CharSequence code, Color team, float alpha) {
        float w = TAG_BAR + TAG_PAD * 2 + fonts.width(FontStyle.MONO_14, code);
        float left = x - w / 2;
        rect(b, left, y, w, TAG_H, PANEL, 0.75f * alpha);
        rect(b, left, y, TAG_BAR, TAG_H, team, alpha);
        fonts.draw(b, FontStyle.MONO_14, code, left + TAG_BAR + TAG_PAD, y + 13, tmp.set(Palette.TEXT).mul(1, 1, 1, alpha), Align.left);
        b.setColor(Color.WHITE);
    }

    private static final float GHOST_X = TEL_X, GHOST_Y = DRS_Y + DRS_H + 6, GHOST_H = 24;
    private final StringBuilder ghostText = new StringBuilder(16);
    private int ghostTicksShown = Integer.MIN_VALUE;

    /** Time trial: gap to the ghost at the last checkpoint, green when ahead, red when behind. */
    void drawGhostDelta(Batch b, int deltaTicks) {
        if (deltaTicks != ghostTicksShown) {
            ghostTicksShown = deltaTicks;
            ghostText.setLength(0);
            ghostText.append("GHOST ").append(deltaTicks <= 0 ? '-' : '+');
            appendSeconds(ghostText, Math.abs(deltaTicks) / (float) GameConstants.TICK_HZ);
        }
        rect(b, GHOST_X, GHOST_Y, TEL_W, GHOST_H, PANEL, 0.9f);
        fonts.draw(b, FontStyle.BODY_16, ghostText, GHOST_X + TEL_W / 2, GHOST_Y + 18,
                deltaTicks <= 0 ? DRS_GREEN : BRAKE, Align.center);
        b.setColor(Color.WHITE);
    }

    /** Sector strip under the position box: three cells, each the split time in its broadcast colour. */
    private static final Color SEC_GREEN = Color.valueOf("2BD46A"), SEC_YELLOW = Color.valueOf("F2C230");
    private final StringBuilder[] secText = {new StringBuilder(8), new StringBuilder(8), new StringBuilder(8)};

    void drawSectors(Batch b, float[] split, int[] colour) {
        float w = (SEC_W - 2 * SEC_GAP) / SectorTimer.SECTORS;
        for (int k = 0; k < SectorTimer.SECTORS; k++) {
            float x = SEC_X + k * (w + SEC_GAP);
            Color c = colour[k] == SectorTimer.PURPLE ? PURPLE : colour[k] == SectorTimer.GREEN ? SEC_GREEN
                    : colour[k] == SectorTimer.YELLOW ? SEC_YELLOW : GREY;
            rect(b, x, SEC_Y, w, SEC_H, PANEL, 0.85f);
            rect(b, x, SEC_Y, w, 3, c, split[k] > 0 ? 1f : 0.35f);
            StringBuilder t = secText[k];
            t.setLength(0);
            if (split[k] > 0) {
                int ms = Math.round(split[k] * 1000);
                t.append(ms / 1000).append('.');
                int frac = ms % 1000;
                if (frac < 100) t.append('0');
                if (frac < 10) t.append('0');
                t.append(frac);
            } else {
                t.append('S').append(k + 1);
            }
            fonts.draw(b, FontStyle.MONO_14, t, x + w / 2, SEC_Y + 15, split[k] > 0 ? c : GREY, Align.center);
        }
        b.setColor(Color.WHITE);
    }

    /** Soft red, medium yellow, hard white: the broadcast's compound colours. */
    private static final Color[] COMPOUND = {Color.valueOf("E8202A"), Color.valueOf("F2C230"), Color.valueOf("EEEEF2")};
    private final StringBuilder tyreText = new StringBuilder(24);

    /** Compound letter in its colour, wear in percent with a bar, and BOX / the stop's countdown. */
    /** {@code choice}: the compound picked for the stop, -1 for the team's pick (shown as AUTO). */
    void drawTyres(Batch b, int compound, int wornPct, boolean boxing, int choice, int stopTicks, float time, int batteryPct) {
        Color c = COMPOUND[Math.max(0, Math.min(COMPOUND.length - 1, compound))];
        rect(b, TEL_X, TYRE_Y, TEL_W, TYRE_H, PANEL, 0.9f);
        rect(b, TEL_X + 6, TYRE_Y + 4, 16, 16, c, 1f);
        fonts.draw(b, FontStyle.MONO_14, evogen.common.game.race.Tyres.NAMES[compound].substring(0, 1), TEL_X + 14, TYRE_Y + 17, PANEL, Align.center);
        // a box call needs room for its pick (BOX AUTO): the wear bar shortens
        float barX = TEL_X + 28, barW = boxing && stopTicks == 0 ? 40 : 56, frac = Math.max(0f, 1f - Math.min(100, wornPct) / 100f);
        rect(b, barX, TYRE_Y + 9, barW, 6, GREY, 0.35f);
        rect(b, barX, TYRE_Y + 9, barW * frac, 6, wornPct >= 100 ? LIVE_RED : c, 1f);
        tyreText.setLength(0);
        if (stopTicks > 0) tyreText.append("STOP ").append((stopTicks + 29) / 30).append('s');
        else if (boxing) tyreText.append("BOX ").append(choice < 0 ? "AUTO" : evogen.common.game.race.Tyres.NAMES[choice].substring(0, 1));
        else tyreText.append(Math.min(999, wornPct)).append('%');
        // ERS battery: a thin cyan bar along the panel's foot
        rect(b, TEL_X, TYRE_Y, TEL_W * Math.max(0, Math.min(100, batteryPct)) / 100f, 3, Palette.NEON_CYAN, 0.9f);
        boolean blink = boxing && stopTicks == 0 && (int) (time * 3) % 2 == 0;
        fonts.draw(b, FontStyle.MONO_14, tyreText, TEL_X + TEL_W - 8, TYRE_Y + 17, boxing || stopTicks > 0 ? (blink ? Palette.TEXT : LIVE_RED) : GREY, Align.right);
        b.setColor(Color.WHITE);
    }

    static Color fastestLapColor() { return PURPLE; }

    static Color liveRed() { return LIVE_RED; }
}
