package party.client.screens;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.scenes.scene2d.ui.TextField;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import party.client.MiniPartyGame;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.common.game.GameConstants;
import party.common.net.Ports;
import party.netclient.JoinLink;
import party.netclient.NetEvent;

/** Name, avatar, server address, HOST or JOIN (docs/05 §8.2). */
public final class ConnectScreen extends BaseScreen {
    private static final float PANEL_X = 200, PANEL_Y = 95, PANEL_W = 560, PANEL_H = 300;
    private static final int AVATAR_SIZE = 56, AVATAR_GAP = 10;
    private static final String HINT = "Check: server running? same network? firewall (docs/08)";

    private final TextField nameField;
    private final TextField hostField;
    private final Label status;
    private final TextButton hostButton, joinButton;
    private int avatar;
    private boolean connecting;

    public ConnectScreen(MiniPartyGame game) {
        super(game);
        var skin = game.ui.skin;
        avatar = game.settings.avatar();

        String launchName = game.launchOption("name");
        String launchJoin = game.launchOption("join");
        String launchHost = launchJoin != null ? launchJoin : game.launchOption("host");
        nameField = new TextField(launchName != null ? launchName : game.settings.name(), skin);
        nameField.setMaxLength(16);
        hostField = new TextField(launchHost != null ? launchHost : game.settings.host(), skin);
        status = new Label("", skin, "muted");
        status.setAlignment(Align.center);
        status.setWrap(true);
        hostButton = game.ui.button("HOST GAME", "default", this::host);
        joinButton = game.ui.button("JOIN", "secondary", this::join);

        Table panel = new Table();
        panel.setBackground(game.ui.panel());
        panel.setBounds(PANEL_X, PANEL_Y, PANEL_W, PANEL_H);
        panel.pad(16, 24, 12, 24);
        panel.defaults().space(8);
        panel.add(new Label("Your name", skin, "muted")).left();
        panel.add(nameField).width(330).height(40).left().row();
        Table avatars = new Table();
        for (int i = 0; i < GameConstants.AVATAR_COUNT; i++) avatars.add(new AvatarButton(i)).size(AVATAR_SIZE).space(AVATAR_GAP / 2f);
        panel.add(avatars).colspan(2).height(AVATAR_SIZE + 12).row();
        panel.add(new Label("Address or invite", skin, "muted")).left();
        panel.add(hostField).width(330).height(40).left().row();
        Table buttons = new Table();
        buttons.add(hostButton).size(220, 56).padRight(16);
        buttons.add(joinButton).size(220, 56);
        panel.add(buttons).colspan(2).padTop(6).row();
        panel.add(status).colspan(2).width(PANEL_W - 48).height(24);
        stage.addActor(panel);
        TextButton back = game.ui.button("< MENU", "small", this::backToMenu);
        back.setPosition(20, 540 - 20 - back.getPrefHeight());
        stage.addActor(back);

        hostField.setMessageText("192.168.1.23 or 7K3MQ-2PAXB");
        if (game.launchOption("autohost") != null) host();
        else if (game.launchOption("autoconnect") != null || launchJoin != null) join();
    }

    @Override
    public void show() {
        super.show();
        stage.setKeyboardFocus(nameField);
    }

    private void backToMenu() {
        if (!connecting) game.setScreenWithFade(new MenuScreen(game));
    }

    @Override
    protected boolean onBack() {
        backToMenu();
        return true;
    }

    private boolean validName() {
        if (nameField.getText().trim().isEmpty()) {
            showError("Please type a name");
            return false;
        }
        return true;
    }

    private void host() {
        if (connecting || !validName()) return;
        save("127.0.0.1");
        String err = game.hostGame(nameField.getText().trim(), avatar);
        if (err != null) showError(err);
        else setConnecting();
    }

    private void join() {
        if (connecting || !validName()) return;
        String text = hostField.getText().trim();
        JoinLink target;
        try {
            target = JoinLink.parse(text, Ports.TCP);
        } catch (IllegalArgumentException e) {
            showError(e.getMessage(), false);
            return;
        }
        save(text);
        game.joinAny(target.hosts(), target.port(), nameField.getText().trim(), avatar);
        setConnecting();
    }

    private void save(String host) {
        game.settings.setPlayer(nameField.getText().trim(), host.equals("127.0.0.1") ? hostField.getText().trim() : host, avatar);
    }

    private void setConnecting() {
        connecting = true;
        hostButton.setDisabled(true);
        joinButton.setDisabled(true);
        status.setStyle(game.ui.skin.get("muted", Label.LabelStyle.class));
        status.setText("Connecting…");
    }

    public void showError(String reason) {
        showError(reason, true);
    }

    /** withHint: add the network checklist (not useful when the server answered with a reject). */
    public void showError(String reason, boolean withHint) {
        connecting = false;
        hostButton.setDisabled(false);
        joinButton.setDisabled(false);
        status.setStyle(game.ui.skin.get("danger", Label.LabelStyle.class));
        status.setText(reason + "  ·  " + HINT);
        game.audio.play(Sfx.BACK);
    }

    @Override
    public void onNetEvent(NetEvent e) {
        if (e instanceof NetEvent.Welcome) status.setText("Joined! Loading the lobby…");
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        drawBrandLogo(b, 480, 415, 300);
        if (connecting) {
            float a = time * 6;
            for (int i = 0; i < 8; i++) {
                float ang = a - i * 0.5f;
                b.setColor(tmp().set(Palette.CTA).mul(1, 1, 1, 1 - i / 8f));
                b.draw(game.tex.circle, 480 + MathUtils.cos(ang) * 14 - 3, 70 + MathUtils.sin(ang) * 14 - 3, 6, 6);
            }
            b.setColor(Color.WHITE);
        }
        game.fonts.draw(b, FontStyle.BODY_16, "? or F1: how to play · F11 fullscreen", 480, 26, Palette.TEXT_MUTED, Align.center);
    }

    /** One selectable animal. */
    private final class AvatarButton extends Actor {
        private final int idx;
        private float wiggle = -1;

        AvatarButton(int idx) {
            this.idx = idx;
            setSize(AVATAR_SIZE, AVATAR_SIZE);
            addListener(new ClickListener() {
                @Override public void clicked(InputEvent event, float x, float y) {
                    avatar = idx;
                    game.audio.play(Sfx.SELECT);
                }

                @Override public void enter(InputEvent event, float x, float y, int pointer, Actor from) {
                    if (pointer == -1) {
                        wiggle = 0;
                        game.audio.play(Sfx.HOVER);
                    }
                }
            });
        }

        @Override
        public void act(float delta) {
            super.act(delta);
            if (wiggle >= 0) wiggle = wiggle + delta > 0.3f ? -1 : wiggle + delta;
        }

        @Override
        public void draw(Batch batch, float parentAlpha) {
            boolean selected = idx == avatar;
            float scale = selected ? 1.15f : 1f;
            float size = AVATAR_SIZE * scale;
            float cx = getX() + getWidth() / 2, cy = getY() + getHeight() / 2;
            if (selected) {
                batch.setColor(Palette.CTA);
                float ring = size + 8;
                batch.draw(game.tex.circle, cx - ring / 2, cy - ring / 2, ring, ring);
            }
            float rot = wiggle >= 0 ? MathUtils.sin(wiggle / 0.3f * MathUtils.PI2) * 6 : 0;
            if (rot != 0) cx += rot * 0.3f;
            // no seat yet, so borrow a seat colour just to make the row lively
            game.avatars.draw(batch, idx, idx % 4, cx, cy, size, 1f);
        }
    }
}
