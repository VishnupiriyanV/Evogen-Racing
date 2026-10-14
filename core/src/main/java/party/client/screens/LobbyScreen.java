package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.utils.Align;
import party.client.MiniPartyGame;
import party.client.fx.BadgeRenderer;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.common.game.GameConstants;
import party.common.game.PlayerInfo;
import party.netclient.ClientModel;
import party.netclient.ClientSession;
import party.netclient.JoinLink;
import party.netclient.NetEvent;

/** Four seat cards, READY toggle, countdown (docs/05 §8.3). */
public final class LobbyScreen extends BaseScreen {
    private static final float CARD_W = 200, CARD_H = 270, CARD_Y = 140;
    private static final float STAMP_SECONDS = 0.35f;

    private final TextButton readyButton;
    private final TextButton[] addBot = new TextButton[GameConstants.MAX_PLAYERS];
    private static final float INVITE_X = 450, INVITE_Y = 432, INVITE_W = 480, INVITE_H = 92;
    private final JoinLink invite;
    private boolean wasReady;
    private float stampT = 1f;
    private float countdownStart = -1;
    private int countdownTicks;
    private int lastCountdownNumber = -1;
    private boolean autoReadied;
    private final PetStage pets;
    private static final float ENTER = 0.5f, ENTER_STAGGER = 0.08f, HOP = 0.45f;
    private final boolean[] seatReady = new boolean[GameConstants.MAX_PLAYERS];
    private final boolean[] seatTaken = new boolean[GameConstants.MAX_PLAYERS];
    private final float[] hopAt = new float[GameConstants.MAX_PLAYERS];
    private final float[] joinAt = new float[GameConstants.MAX_PLAYERS];

    public LobbyScreen(MiniPartyGame game) {
        super(game);
        pets = new PetStage(game);
        readyButton = game.ui.button("I'M READY", "default", this::toggleReady);
        readyButton.setBounds(330, 40, 300, 64);
        stage.addActor(readyButton);
        TextButton leave = game.ui.button("Leave", "small", game::leave);
        leave.setPosition(40, 448);
        stage.addActor(leave);
        for (int i = 0; i < addBot.length; i++) {
            addBot[i] = game.ui.button("Add bot", "small", game::addBot);
            addBot[i].setPosition(cardX(i) + CARD_W / 2 - addBot[i].getPrefWidth() / 2, CARD_Y + 24);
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
        return 35 + i * 230;
    }

    private void toggleReady() {
        ClientSession s = game.session();
        if (s == null) return;
        s.setReady(!isReady());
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
            readyButton.setText(ready ? "READY!" : "I'M READY");
            readyButton.setStyle(game.ui.skin.get(ready ? "success" : "default", TextButton.TextButtonStyle.class));
            if (ready) {
                stampT = 0;
                game.audio.play(Sfx.READY);
            }
        }
        stampT = Math.min(1f, stampT + delta / STAMP_SECONDS);
        float scale = 1.3f - 0.3f * Interpolation.bounceOut.apply(stampT);
        readyButton.setTransform(true);
        readyButton.setOrigin(Align.center);
        if (stampT < 1f) readyButton.setScale(scale);
        readyButton.setVisible(game.model.myId >= 0);

        game.particles.update(delta);
        for (int i = 0; i < seatTaken.length; i++) {
            boolean taken = game.model.players.containsKey(i);
            if (taken && !seatTaken[i]) {
                joinAt[i] = time;
                game.particles.burst(cardX(i) + CARD_W / 2, CARD_Y + 175, 18, 60, 180, -200, 0.7f, Palette.player(i), Palette.GOLD);
                game.audio.play(Sfx.SELECT);
            }
            seatTaken[i] = taken;
            Boolean r = game.model.ready.get(i);
            boolean seatIsReady = taken && r != null && r;
            if (seatIsReady && !seatReady[i]) {
                hopAt[i] = time;
                game.particles.dust(cardX(i) + CARD_W / 2, CARD_Y + 120);
            }
            seatReady[i] = seatIsReady;
        }

        boolean canAdd = game.model.phase == ClientModel.Phase.LOBBY;
        for (int i = 0; i < addBot.length; i++) addBot[i].setVisible(canAdd && !game.model.players.containsKey(i));
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        game.fonts.draw(b, FontStyle.TITLE_48, "LOBBY", 40, 520, Palette.TEXT, Align.left);
        if (invite != null) drawInvite(b);
        for (int i = 0; i < GameConstants.MAX_PLAYERS; i++) {
            float t = MathUtils.clamp((time - i * ENTER_STAGGER) / ENTER, 0, 1);
            float dy = -(1 - Interpolation.swingOut.apply(t)) * 420;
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

    @Override
    protected void render3D(float delta) {
        pets.begin();
        for (int i = 0; i < GameConstants.MAX_PLAYERS; i++) {
            PlayerInfo p = game.model.players.get(i);
            if (p == null) continue;
            float t = MathUtils.clamp((time - i * ENTER_STAGGER) / ENTER, 0, 1);
            float hop = 0;
            float hopT = (time - hopAt[i]) / HOP;
            if (hopT >= 0 && hopT < 1) hop = MathUtils.sin(hopT * MathUtils.PI) * 0.9f;
            Boolean rf = game.model.ready.get(p.id());
            if (rf != null && rf && (hopT < 0 || hopT >= 1)) hop += Math.abs(MathUtils.sin(time * 5f + i)) * 0.15f;
            float pop = joinAt[i] < 0 ? 1f : Interpolation.swingOut.apply(MathUtils.clamp((time - joinAt[i]) / 0.4f, 0, 1));
            float slide = -(1 - Interpolation.swingOut.apply(t)) * 420; // same entrance as the cards
            pets.pet(i, p.avatarIdx(), p.colorIdx(), cardX(i) + CARD_W / 2, CARD_Y + 122 + slide, 0.78f * pop, hop, PetStage.sway(time, i));
        }
        pets.render();
    }

    private void copyInvite() {
        String text = invite.link();
        com.badlogic.gdx.Gdx.app.getClipboard().setContents(text);
        game.toasts.show("Invite copied: " + text, Palette.SUCCESS);
    }

    /** The invite card: a short code to read out, and the link to paste (same network). */
    private void drawInvite(Batch b) {
        b.setColor(tmp().set(Palette.PANEL).mul(1, 1, 1, 0.92f));
        game.tex.roundedPatch(14).draw(b, INVITE_X, INVITE_Y, INVITE_W, INVITE_H);
        b.setColor(Palette.GOLD);
        game.tex.roundedPatch(3).draw(b, INVITE_X + 10, INVITE_Y + 10, 6, INVITE_H - 20);
        b.setColor(Color.WHITE);
        String label = game.isHosting() ? "INVITE FRIENDS" : "INVITE MORE";
        if (invite.alt() != null) label += "  ·  WI-FI + TAILSCALE";
        game.fonts.draw(b, FontStyle.BODY_16, label, INVITE_X + 28, INVITE_Y + INVITE_H - 12, Palette.TEXT_MUTED, Align.left);
        String code = invite.code();
        // the two-address code is 19 characters: one size down so it clears the copy button
        FontStyle style = code != null && code.length() > 11 ? FontStyle.BUTTON_24 : FontStyle.TITLE_32;
        game.fonts.draw(b, style, code != null ? code : invite.host(), INVITE_X + 28, INVITE_Y + 58, Palette.GOLD, Align.left);
        game.fonts.draw(b, FontStyle.MONO_14, invite.link(), INVITE_X + 28, INVITE_Y + 22, Palette.TEXT_MUTED, Align.left);
    }

    private void drawSeat(Batch b, int i, PlayerInfo p) {
        float x = cardX(i), y = CARD_Y;
        float alpha = p.connected() ? 1f : 0.4f;
        Color seat = Palette.player(p.colorIdx());
        b.setColor(tmp().set(Palette.PANEL).mul(1, 1, 1, 0.92f * alpha));
        game.tex.roundedPatch(18).draw(b, x, y, CARD_W, CARD_H);
        b.setColor(tmp().set(seat).mul(1, 1, 1, alpha));
        game.tex.roundedPatch(3).draw(b, x + 14, y + CARD_H - 14, CARD_W - 28, 8);
        BadgeRenderer.draw(b, game.tex, p.colorIdx(), x + CARD_W - 26, y + CARD_H - 34, 18, tmp().set(seat).mul(1, 1, 1, alpha));
        // the player itself is a 3D pet standing in the card, drawn in render3D
        game.fonts.draw(b, FontStyle.BODY_20, p.name(), x + CARD_W / 2, y + 100, tmp().set(Palette.TEXT).mul(1, 1, 1, alpha), Align.center);
        if (p.id() == game.model.myId) game.fonts.draw(b, FontStyle.BODY_16, "you", x + CARD_W / 2, y + 74, Palette.TEXT_MUTED, Align.center);

        Boolean readyFlag = game.model.ready.get(p.id());
        boolean ready = readyFlag != null && readyFlag;
        String chip = !p.connected() ? "OFFLINE" : ready ? "READY" : "NOT READY";
        Color chipColor = !p.connected() ? Palette.DANGER : ready ? Palette.SUCCESS : Palette.STROKE;
        float chipW = game.fonts.width(FontStyle.BODY_16, chip) + 24;
        float botW = p.bot() ? game.fonts.width(FontStyle.BODY_16, "BOT") + 20 : 0;
        float cx = x + CARD_W / 2 - (chipW + (botW > 0 ? botW + 6 : 0)) / 2;
        drawChip(b, cx, y + 22, chipW, chip, chipColor, ready ? Palette.BG_DEEP : Palette.TEXT);
        if (p.bot()) drawChip(b, cx + chipW + 6, y + 22, botW, "BOT", Palette.VIOLET, Palette.TEXT);
    }

    private void drawChip(Batch b, float x, float y, float w, String text, Color bg, Color fg) {
        b.setColor(bg);
        game.tex.roundedPatch(12).draw(b, x, y, w, 28);
        b.setColor(Color.WHITE);
        game.fonts.drawCentered(b, FontStyle.BODY_16, text, x + w / 2, y + 14, fg);
    }

    private void drawEmptySeat(Batch b, int i) {
        float x = cardX(i), y = CARD_Y;
        b.setColor(Palette.STROKE);
        game.tex.dashedPatch(18).draw(b, x, y, CARD_W, CARD_H);
        float pulse = 0.45f + 0.35f * (0.5f + 0.5f * MathUtils.sin(time * 3 + i));
        b.setColor(Color.WHITE);
        game.fonts.draw(b, FontStyle.BODY_16, "Waiting for player…", x + CARD_W / 2, y + 150,
                tmp().set(Palette.TEXT_MUTED).mul(1, 1, 1, pulse), Align.center);
    }

    private void drawCountdown(Batch b) {
        float seconds = countdownTicks / (float) GameConstants.TICK_HZ - (time - countdownStart);
        if (seconds <= 0) return;
        int number = (int) Math.ceil(seconds);
        if (number != lastCountdownNumber) {
            lastCountdownNumber = number;
            game.audio.play(Sfx.COUNTDOWN);
        }
        float frac = number - seconds; // 0 at the start of each second
        float scale = 1.5f - 0.5f * Interpolation.pow3Out.apply(Math.min(1f, frac * 3));
        b.setColor(tmp().set(0, 0, 0, 0.45f));
        b.draw(game.tex.white, 0, 0, 960, 540);
        b.setColor(Color.WHITE);
        var font = game.fonts.get(FontStyle.TITLE_96);
        float old = font.getData().scaleX;
        font.getData().setScale(old * scale);
        game.fonts.drawCentered(b, FontStyle.TITLE_96, String.valueOf(number), 480, 290, Palette.GOLD);
        font.getData().setScale(old);
    }
}
