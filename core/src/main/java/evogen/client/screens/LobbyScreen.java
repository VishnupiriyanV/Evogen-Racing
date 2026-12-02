package evogen.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.utils.Align;
import evogen.client.EvogenGame;
import evogen.common.game.LobbyCodec;
import evogen.client.fx.BadgeRenderer;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.client.services.Sfx;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.JoinLink;
import evogen.netclient.NetEvent;

public final class LobbyScreen extends BaseScreen {
    private static final int COLUMNS = 4;
    private static final float CARD_W = 214, CARD_H = 68, GAP_X = 10, GAP_Y = 8, GRID_X = 33, GRID_TOP = 420;
    private static final float PORTRAIT = 46, EMPTY_SEAT_ALPHA = 0.55f;
    private static final float STAMP_SECONDS = 0.35f;

    private final TextButton readyButton;
    private final TextButton teamButton;
    /** The host's race-length button; everyone sees the choice on it (only the host can press it). */
    private final TextButton lengthButton;
    /** The host's damage switch, left of the race length (everyone sees it; only the host can press it). */
    private final TextButton damageButton;
    private static final float DAMAGE_BTN_X = 12, DAMAGE_BTN_W = 104;
    private static final float LENGTH_BTN_X = 122, LENGTH_BTN_Y = 52, LENGTH_BTN_W = 190, LENGTH_BTN_H = 40;
    private static final String[] LENGTH_LABELS = {"RACE: TRACK LAPS", "RACE: SHORT", "RACE: MEDIUM", "RACE: LONG"};
    private static final float TEAM_BTN_X = 648, TEAM_BTN_Y = 52, TEAM_BTN_W = 190, TEAM_BTN_H = 40;
    private static final float TEAM_TAG = 14;
    private int shownTeam = -1;
    private final TextButton[] addBot = new TextButton[GameConstants.MAX_PLAYERS];
    private static final float INVITE_X = 450, INVITE_Y = 432, INVITE_W = 480, INVITE_H = 92;
    private final JoinLink invite;
    private boolean wasReady;
    private float stampT = 1f;
    private float countdownStart = -1;
    private int countdownTicks;
    private int lastCountdownNumber = -1;
    private boolean autoReadied;
    private static final float ENTER = 0.5f, ENTER_STAGGER = 0.08f, HOP = 0.45f;
    private final boolean[] seatReady = new boolean[GameConstants.MAX_PLAYERS];
    private final boolean[] seatTaken = new boolean[GameConstants.MAX_PLAYERS];
    private final float[] hopAt = new float[GameConstants.MAX_PLAYERS];
    private final float[] joinAt = new float[GameConstants.MAX_PLAYERS];

    public LobbyScreen(EvogenGame game) {
        super(game);
        readyButton = game.ui.button("READY UP", "default", this::toggleReady);
        readyButton.setBounds(330, 40, 300, 64);
        stage.addActor(readyButton);
        teamButton = game.ui.button("TEAM", "small", this::nextTeam);
        teamButton.setBounds(TEAM_BTN_X, TEAM_BTN_Y, TEAM_BTN_W, TEAM_BTN_H);
        stage.addActor(teamButton);
        lengthButton = game.ui.button(LENGTH_LABELS[0], "small", this::nextLength);
        lengthButton.setBounds(LENGTH_BTN_X, LENGTH_BTN_Y, LENGTH_BTN_W, LENGTH_BTN_H);
        stage.addActor(lengthButton);
        damageButton = game.ui.button("DAMAGE OFF", "small", this::toggleDamage);
        damageButton.setBounds(DAMAGE_BTN_X, LENGTH_BTN_Y, DAMAGE_BTN_W, LENGTH_BTN_H);
        stage.addActor(damageButton);
        TextButton leave = game.ui.button("Leave", "small", game::leave);
        leave.setPosition(40, 448);
        stage.addActor(leave);
        for (int i = 0; i < addBot.length; i++) {
            addBot[i] = game.ui.button("Add bot", "small", game::addBot);
            addBot[i].setPosition(cardX(i) + CARD_W - addBot[i].getPrefWidth() - 10, cardY(i) + (CARD_H - addBot[i].getPrefHeight()) / 2);
            stage.addActor(addBot[i]);
        }
        invite = game.invite();
        if (invite != null) {
            TextButton copy = game.ui.button("COPY INVITE", "small", this::copyInvite);
            copy.setPosition(INVITE_X + INVITE_W - copy.getPrefWidth() - 12, INVITE_Y + 36);
            stage.addActor(copy);
        }
        syncCountdown();
        java.util.Arrays.fill(hopAt, -100);
        java.util.Arrays.fill(joinAt, -100);
        for (int i = 0; i < seatTaken.length; i++) {
            seatTaken[i] = game.model.players.containsKey(i);
            Boolean r = game.model.ready.get(i);
            seatReady[i] = r != null && r;
        }
        game.particles.clear();
    }

    private static float cardX(int i) {
        return GRID_X + (i % COLUMNS) * (CARD_W + GAP_X);
    }

    private static float cardY(int i) {
        return GRID_TOP - (i / COLUMNS + 1) * CARD_H - (i / COLUMNS) * GAP_Y;
    }

    private void toggleReady() {
        ClientSession s = game.session();
        if (s == null || game.model.isSpectator()) return;
        s.setReady(!isReady());
    }

    /**
     * Host only: cycles the race length (track laps, short 10 %, medium 25 %, long 50 % of a Grand Prix; the three set
     * lengths race with tyre wear, pit stops and ERS). The server checks it and echoes it in LOBBY_STATE.
     */
    private void nextLength() {
        ClientSession s = game.session();
        if (s == null || game.model.myId != 0 || game.model.phase != ClientModel.Phase.LOBBY) return;
        s.setLength((game.model.raceLength + 1) % LobbyCodec.LENGTHS);
        game.audio.play(Sfx.SELECT);
    }

    /** Host only: the damage rule (hits cost speed, yellow flags and the virtual safety car). Key K. */
    private void toggleDamage() {
        ClientSession s = game.session();
        if (s == null || game.model.myId != 0 || game.model.phase != ClientModel.Phase.LOBBY) return;
        s.setDamage(!game.model.damage);
        game.audio.play(Sfx.SELECT);
    }

    /** Cycles my team; the server checks the value and echoes it in LOBBY_STATE. */
    private void nextTeam() {
        ClientSession s = game.session();
        PlayerInfo me = game.model.me();
        if (s == null || me == null || game.model.phase != ClientModel.Phase.LOBBY) return;
        s.setTeam((me.team() + 1) % PlayerInfo.TEAMS);
        game.audio.play(Sfx.SELECT);
    }

    private boolean isReady() {
        Boolean r = game.model.ready.get(game.model.myId);
        return r != null && r;
    }

    @Override
    protected boolean onKey(int keycode) {
        if (keycode == com.badlogic.gdx.Input.Keys.ENTER || keycode == com.badlogic.gdx.Input.Keys.SPACE) {
            toggleReady();
            return true;
        }
        if (keycode == com.badlogic.gdx.Input.Keys.T) {
            nextTeam();
            return true;
        }
        if (keycode == com.badlogic.gdx.Input.Keys.K) {
            toggleDamage();
            return true;
        }
        if (keycode == com.badlogic.gdx.Input.Keys.L) {
            nextLength();
            return true;
        }
        return super.onKey(keycode);
    }

    @Override
    protected boolean onBack() {
        game.leave();
        return true;
    }

    @Override
    public void onNetEvent(NetEvent e) {
        if (e instanceof NetEvent.LobbyState) syncCountdown();
    }

    private void syncCountdown() {
        if (game.model.phase == ClientModel.Phase.COUNTDOWN) {
            if (countdownStart < 0) {
                countdownStart = time;
                countdownTicks = game.model.lobbyCountdownTicks;
            }
        } else {
            countdownStart = -1;
            lastCountdownNumber = -1;
        }
    }

    @Override
    protected void update(float delta) {
        if (!autoReadied && game.launchOption("autoready") != null && game.model.myId >= 0
                && game.model.phase == ClientModel.Phase.LOBBY && game.model.ready.containsKey(game.model.myId)) {
            autoReadied = true;
            if (!isReady()) toggleReady();
        }
        boolean ready = isReady();
        if (ready != wasReady) {
            wasReady = ready;
            readyButton.setText(ready ? "READY  ·  WAITING" : "READY UP");
            readyButton.setStyle(game.ui.skin.get(ready ? "success" : "default", TextButton.TextButtonStyle.class));
            if (ready) {
                stampT = 0;
                game.audio.play(Sfx.READY);
            }
        }
        stampT = Math.min(1f, stampT + delta / STAMP_SECONDS);
        float scale = 1.06f - 0.06f * Interpolation.pow2Out.apply(stampT);
        readyButton.setTransform(true);
        readyButton.setOrigin(Align.center);
        if (stampT < 1f) readyButton.setScale(scale);
        boolean watching = game.model.isSpectator();
        readyButton.setVisible(game.model.myId >= 0 && !watching);
        PlayerInfo me = game.model.me();
        teamButton.setVisible(me != null && !watching && game.model.phase == ClientModel.Phase.LOBBY);
        lengthButton.setVisible(game.model.phase == ClientModel.Phase.LOBBY);
        damageButton.setVisible(game.model.phase == ClientModel.Phase.LOBBY);
        damageButton.setDisabled(game.model.myId != 0);
        damageButton.setText(game.model.damage ? "DAMAGE ON" : "DAMAGE OFF");
        lengthButton.setDisabled(game.model.myId != 0);
        lengthButton.setText(LENGTH_LABELS[Math.max(0, Math.min(LENGTH_LABELS.length - 1, game.model.raceLength))]
                + (game.model.myId == 0 ? "  [L]" : ""));
        if (me != null && me.team() != shownTeam) {
            shownTeam = me.team();
            teamButton.setText("TEAM " + Palette.teamName(shownTeam) + "  [T]");
        }

        game.particles.update(delta);
        for (int i = 0; i < seatTaken.length; i++) {
            boolean taken = game.model.players.containsKey(i);
            if (taken && !seatTaken[i]) {
                joinAt[i] = time;
                game.audio.play(Sfx.SELECT);
            }
            seatTaken[i] = taken;
            Boolean r = game.model.ready.get(i);
            boolean seatIsReady = taken && r != null && r;
            if (seatIsReady && !seatReady[i]) {
                hopAt[i] = time;
                game.particles.dust(cardX(i) + 34, cardY(i) + 10);
            }
            seatReady[i] = seatIsReady;
        }

        boolean canAdd = game.model.phase == ClientModel.Phase.LOBBY;
        for (int i = 0; i < addBot.length; i++) addBot[i].setVisible(canAdd && !game.model.players.containsKey(i));
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        game.fonts.draw(b, FontStyle.TITLE_48, "LOBBY", 40, 520, Palette.TEXT, Align.left);
        String drivers = game.model.players.size() + " / " + GameConstants.MAX_PLAYERS + " drivers";
        if (game.model.spectators > 0) drivers += "  ·  " + game.model.spectators + " watching";
        game.fonts.draw(b, FontStyle.BODY_16, drivers, 130, 468, Palette.TEXT_MUTED, Align.left);
        if (game.model.isSpectator()) {
            game.fonts.draw(b, FontStyle.RACE_24, "YOU ARE WATCHING", 480, 84, Palette.NEON_CYAN, Align.center);
            game.fonts.draw(b, FontStyle.BODY_16, "The race starts when the drivers are ready", 480, 52, Palette.TEXT_MUTED, Align.center);
        }
        if (invite != null) drawInvite(b);
        for (int i = 0; i < GameConstants.MAX_PLAYERS; i++) {
            float t = MathUtils.clamp((time - i * ENTER_STAGGER) / ENTER, 0, 1);
            float dy = -(1 - Interpolation.pow3Out.apply(t)) * 120;
            b.getTransformMatrix().translate(0, dy, 0);
            b.setTransformMatrix(b.getTransformMatrix());
            PlayerInfo p = game.model.players.get(i);
            if (p == null) drawEmptySeat(b, i);
            else drawSeat(b, i, p);
            b.getTransformMatrix().translate(0, -dy, 0);
            b.setTransformMatrix(b.getTransformMatrix());
        }
        game.particles.draw(b);
    }

    @Override
    protected void drawOverlay(Batch b, float delta) {
        if (countdownStart >= 0) drawCountdown(b);
    }

    private void copyInvite() {
        String text = invite.link();
        com.badlogic.gdx.Gdx.app.getClipboard().setContents(text);
        game.toasts.show("Invite copied: " + text, Palette.SUCCESS);
    }

    private void drawInvite(Batch b) {
        b.setColor(tmp().set(Palette.PANEL).mul(1, 1, 1, 0.92f));
        game.tex.roundedPatch(3).draw(b, INVITE_X, INVITE_Y, INVITE_W, INVITE_H);
        b.setColor(Palette.CTA);
        game.tex.roundedPatch(1).draw(b, INVITE_X + 10, INVITE_Y + 10, 4, INVITE_H - 20);
        b.setColor(Color.WHITE);
        String label = game.isHosting() ? "INVITE FRIENDS" : "INVITE MORE";
        if (invite.alt() != null) label += "  ·  WI-FI + TAILSCALE";
        game.fonts.draw(b, FontStyle.BODY_16, label, INVITE_X + 28, INVITE_Y + INVITE_H - 12, Palette.TEXT_MUTED, Align.left);
        String code = invite.code();
        FontStyle style = code != null && code.length() > 11 ? FontStyle.BUTTON_24 : FontStyle.TITLE_32;
        game.fonts.draw(b, style, code != null ? code : invite.host(), INVITE_X + 28, INVITE_Y + 58, Palette.TEXT, Align.left);
        game.fonts.draw(b, FontStyle.MONO_14, invite.link(), INVITE_X + 28, INVITE_Y + 22, Palette.TEXT_MUTED, Align.left);
    }

    private void drawSeat(Batch b, int i, PlayerInfo p) {
        float x = cardX(i), y = cardY(i);
        float alpha = p.connected() ? 1f : 0.4f;
        Color seat = Palette.player(p.colorIdx());
        b.setColor(tmp().set(p.id() == game.model.myId ? Palette.PANEL_LIGHT : Palette.PANEL).mul(1, 1, 1, 0.92f * alpha));
        game.tex.roundedPatch(3).draw(b, x, y, CARD_W, CARD_H);
        b.setColor(tmp().set(seat).mul(1, 1, 1, alpha));
        game.tex.roundedPatch(3).draw(b, x, y + 8, 5, CARD_H - 16);
        float hopT = (time - hopAt[i]) / HOP;
        float hop = hopT >= 0 && hopT < 1 ? MathUtils.sin(hopT * MathUtils.PI) * 3 : 0;
        float pop = joinAt[i] < 0 ? 1f : Interpolation.pow2Out.apply(MathUtils.clamp((time - joinAt[i]) / 0.25f, 0, 1));
        game.avatars.draw(b, p.avatarIdx(), p.colorIdx(), x + 34, y + CARD_H / 2 + hop, PORTRAIT * pop, alpha);
        BadgeRenderer.draw(b, game.tex, p.colorIdx(), x + CARD_W - 16, y + CARD_H - 15, 14, tmp().set(seat).mul(1, 1, 1, alpha));
        b.setColor(tmp().set(Palette.team(p.team())).mul(1, 1, 1, alpha));
        game.tex.roundedPatch(5).draw(b, x + CARD_W - 40 - TEAM_TAG / 2, y + CARD_H - 15 - TEAM_TAG / 2, TEAM_TAG, TEAM_TAG);
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, FontStyle.MONO_14, Palette.teamName(p.team()).substring(0, 1), x + CARD_W - 40, y + CARD_H - 15, Palette.BG_DEEP);
        String name = p.id() == game.model.myId ? p.name() + " (you)" : p.name();
        game.fonts.draw(b, FontStyle.BODY_16, name, x + 64, y + CARD_H - 14, tmp().set(Palette.TEXT).mul(1, 1, 1, alpha), Align.left);

        Boolean readyFlag = game.model.ready.get(p.id());
        boolean ready = readyFlag != null && readyFlag;
        String chip = !p.connected() ? "OFFLINE" : ready ? "READY" : "NOT READY";
        Color chipColor = !p.connected() ? Palette.DANGER : ready ? Palette.SUCCESS : Palette.STROKE;
        float chipW = game.fonts.width(FontStyle.BODY_16, chip) + 18;
        drawChip(b, x + 64, y + 9, chipW, chip, chipColor, ready ? Palette.BG_DEEP : Palette.TEXT);
        if (p.bot()) drawChip(b, x + 70 + chipW, y + 9, game.fonts.width(FontStyle.BODY_16, "BOT") + 16, "BOT", Palette.STROKE, Palette.TEXT_MUTED);
    }

    private void drawChip(Batch b, float x, float y, float w, String text, Color bg, Color fg) {
        b.setColor(bg);
        game.tex.roundedPatch(3).draw(b, x, y, w, 24);
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, FontStyle.BODY_16, text, x + w / 2, y + 12, fg);
    }

    private void drawEmptySeat(Batch b, int i) {
        float x = cardX(i), y = cardY(i);
        b.setColor(Palette.STROKE);
        game.tex.dashedPatch(3).draw(b, x, y, CARD_W, CARD_H);
        b.setColor(Color.WHITE);
        game.fonts.draw(b, FontStyle.BODY_16, "OPEN", x + 16, y + CARD_H / 2 + 8,
                tmp().set(Palette.TEXT_MUTED).mul(1, 1, 1, EMPTY_SEAT_ALPHA), Align.left);
    }

    private void drawCountdown(Batch b) {
        float seconds = countdownTicks / (float) GameConstants.TICK_HZ - (time - countdownStart);
        if (seconds <= 0) return;
        int number = (int) Math.ceil(seconds);
        if (number != lastCountdownNumber) {
            lastCountdownNumber = number;
            game.audio.play(Sfx.COUNTDOWN);
        }
        float frac = number - seconds;
        float scale = 1.5f - 0.5f * Interpolation.pow3Out.apply(Math.min(1f, frac * 3));
        b.setColor(tmp().set(0, 0, 0, 0.45f));
        b.draw(game.tex.white, 0, 0, 960, 540);
        b.setColor(Color.WHITE);
        var font = game.fonts.get(FontStyle.TITLE_96);
        float old = font.getData().scaleX;
        font.getData().setScale(old * scale);
        game.fonts.drawCentered(b, FontStyle.TITLE_96, String.valueOf(number), 480, 290, Palette.TEXT);
        font.getData().setScale(old);
    }
}
