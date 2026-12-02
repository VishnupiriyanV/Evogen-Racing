package evogen.client.screens;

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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import com.badlogic.gdx.scenes.scene2d.ui.Image;
import evogen.client.EvogenGame;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.client.services.Sfx;
import evogen.common.game.GameConstants;
import evogen.common.game.race.Tracks;
import evogen.common.net.Ports;
import evogen.common.game.LobbyCodec;
import evogen.netclient.ConnectionCheck;
import evogen.netclient.JoinLink;
import evogen.netclient.LanBrowser;
import evogen.netclient.NetEvent;

public final class ConnectScreen extends BaseScreen {
    private static final float PANEL_X = 200, PANEL_Y = 40, PANEL_W = 560, PANEL_H = 372;
    private static final int AVATAR_SIZE = 56, AVATAR_GAP = 10;
    /** The spinner takes the footer line while a join is in progress. */
    private static final float SPINNER_Y = 20;
    /** Nine tracks do not fit across the panel: wrap the calendar chips. */
    private static final int CHIPS_PER_ROW = 5;
    private static final float CHIP_H = 28, CHIP_GAP = 6;
    /** The host's time-of-day chip cycles through the server's --time values. */
    private static final String[] TIMES = {"night", "day", "dusk", "random"};
    private TextButton timeChip;
    private int timeIdx;
    private static final String HINT = "press CHECK CONNECTION to find out why";

    // connection checker: runs on its own thread (it opens sockets), the result is polled in update()
    private static final float CHECK_H = 32, CHECK_PANEL_W = 600, CHECK_PANEL_H = 330, SCRIM_ALPHA = 0.75f;
    private final AtomicReference<ConnectionCheck.Report> checkResult = new AtomicReference<>();
    private final Table checkPanel = new Table();
    private final Image checkScrim;
    private boolean checking;
    /** The last attempt was JOIN or WATCH (not HOST): a failure then runs the check on its own. */
    private boolean lastAttemptJoined;

    private final TextField nameField;
    private final TextField hostField;
    private final Label status;
    private final TextButton hostButton, joinButton, watchButton;
    private static final float BUTTON_W = 150, BUTTON_H = 52, BUTTON_GAP = 16;
    private final List<TextButton> trackToggles = new ArrayList<>();
    private int avatar;
    private boolean connecting;

    // "Games on this network", right of the panel; the scan runs on LanBrowser's own thread
    private static final float LAN_X = 772, LAN_W = 176, LAN_ROW_H = 30;
    private static final int LAN_ROWS = 6;
    private final LanBrowser lan = new LanBrowser();
    private final Table lanList = new Table();
    private List<LanBrowser.Game> lanShown = null;

    public ConnectScreen(EvogenGame game) {
        super(game);
        var skin = game.ui.skin;
        avatar = game.settings.avatar();

        String launchName = game.launchOption("name");
        String launchJoin = game.launchOption("join");
        String launchWatch = game.launchOption("watch"); // like --join, but as a spectator (TV cameras)
        String launchHost = launchJoin != null ? launchJoin : launchWatch != null ? launchWatch : game.launchOption("host");
        nameField = new TextField(launchName != null ? launchName : game.settings.name(), skin);
        nameField.setMaxLength(16);
        hostField = new TextField(launchHost != null ? launchHost : game.settings.host(), skin);
        status = new Label("", skin, "muted");
        status.setAlignment(Align.center);
        status.setWrap(true);
        hostButton = game.ui.button("HOST GAME", "default", this::host);
        joinButton = game.ui.button("JOIN", "secondary", this::join);
        watchButton = game.ui.button("WATCH", "secondary", this::watch);

        Table panel = new Table();
        panel.setBackground(game.ui.panel());
        panel.setBounds(PANEL_X, PANEL_Y, PANEL_W, PANEL_H);
        panel.pad(16, 24, 12, 24);
        panel.defaults().space(8);
        panel.add(new Label("Your name", skin, "muted")).left();
        panel.add(nameField).width(330).height(40).left().row();
        Table avatars = new Table();
        for (int i = 0; i < GameConstants.AVATAR_COUNT; i++) avatars.add(new AvatarButton(i)).size(AVATAR_SIZE).space(AVATAR_GAP / 2f);
        panel.add(avatars).colspan(2).height(AVATAR_SIZE + 8).row();
        panel.add(new Label("Address or invite", skin, "muted")).left();
        panel.add(hostField).width(330).height(40).left().row();
        panel.add(calendarPicker(game.settings.hostCalendar())).colspan(2).growX().row();
        Table buttons = new Table();
        buttons.add(hostButton).size(BUTTON_W, BUTTON_H).padRight(BUTTON_GAP);
        buttons.add(joinButton).size(BUTTON_W, BUTTON_H).padRight(BUTTON_GAP);
        buttons.add(watchButton).size(BUTTON_W, BUTTON_H);
        panel.add(buttons).colspan(2).padTop(6).row();
        panel.add(status).colspan(2).width(PANEL_W - 48).height(24);
        stage.addActor(panel);
        lanList.top().left();
        lanList.setBounds(LAN_X, PANEL_Y, LAN_W, PANEL_H);
        stage.addActor(lanList);
        rebuildLanList(List.of());
        TextButton back = game.ui.button("< MENU", "small", this::backToMenu);
        back.setPosition(20, 540 - 20 - back.getPrefHeight());
        stage.addActor(back);
        TextButton check = game.ui.button("CHECK CONNECTION", "small", this::startCheck);
        // under the "Games on this network" list, so the panel keeps its height
        check.setBounds(LAN_X, PANEL_Y, LAN_W, CHECK_H);
        stage.addActor(check);
        checkScrim = new Image(game.ui.skin.getDrawable("white"));
        checkScrim.setColor(0, 0, 0, SCRIM_ALPHA);
        checkScrim.setBounds(0, 0, 960, 540);
        checkScrim.setVisible(false);
        stage.addActor(checkScrim);
        checkPanel.setBackground(game.ui.panel());
        checkPanel.setBounds(480 - CHECK_PANEL_W / 2, 270 - CHECK_PANEL_H / 2, CHECK_PANEL_W, CHECK_PANEL_H);
        checkPanel.pad(18, 24, 16, 24);
        checkPanel.setVisible(false);
        stage.addActor(checkPanel);

        hostField.setMessageText("192.168.1.23 or 7K3MQ-2PAXB");
        if (game.launchOption("autohost") != null) host();
        else if (game.launchOption("autoconnect") != null || launchJoin != null) join();
        else if (launchWatch != null) watch();
    }

    /** "Calendar (host)" with the time-of-day chip on one line, then the track chips in rows across the panel. */
    private Table calendarPicker(String savedCsv) {
        List<String> saved = List.of(savedCsv.split(","));
        Table block = new Table();
        block.add(new Label("Calendar (host)", game.ui.skin, "muted")).left().expandX();
        timeIdx = Math.max(0, java.util.Arrays.asList(TIMES).indexOf(game.settings.hostTime()));
        timeChip = game.ui.button(timeLabel(), "small", () -> {
            timeIdx = (timeIdx + 1) % TIMES.length;
            timeChip.setText(timeLabel());
        });
        block.add(timeChip).height(CHIP_H).right().row();
        Table chips = new Table();
        // the real circuits only: Neon Loop (id 0) is no longer offered (it stays as the sim's test track)
        for (int i = Tracks.FIRST_CIRCUIT; i < Tracks.ALL.length; i++) {
            int chip = i - Tracks.FIRST_CIRCUIT;
            if (chip > 0 && chip % CHIPS_PER_ROW == 0) chips.row();
            String code = String.valueOf(i);
            TextButton[] self = new TextButton[1];
            self[0] = game.ui.button(Tracks.ALL[i].name, "toggle", () -> keepOneChecked(self[0]));
            self[0].setChecked(saved.contains(code));
            trackToggles.add(self[0]);
            chips.add(self[0]).height(CHIP_H).growX().pad(CHIP_GAP / 2f);
        }
        block.add(chips).colspan(2).growX().padTop(4);
        if (calendarCsv().isEmpty()) trackToggles.forEach(t -> t.setChecked(true));
        return block;
    }

    private String timeLabel() {
        return "TIME: " + TIMES[timeIdx].toUpperCase();
    }

    private void keepOneChecked(TextButton clicked) {
        if (calendarCsv().isEmpty()) clicked.setChecked(true);
    }

    private String calendarCsv() {
        StringBuilder csv = new StringBuilder();
        for (int i = 0; i < trackToggles.size(); i++) {
            if (!trackToggles.get(i).isChecked()) continue;
            if (!csv.isEmpty()) csv.append(',');
            csv.append(i + Tracks.FIRST_CIRCUIT);
        }
        return csv.toString();
    }

    @Override
    public void show() {
        super.show();
        stage.setKeyboardFocus(nameField);
        lan.start();
    }

    @Override
    protected void update(float delta) {
        ConnectionCheck.Report report = checkResult.getAndSet(null);
        if (report != null) showReport(report);
        List<LanBrowser.Game> games = lan.games();
        if (!games.equals(lanShown)) rebuildLanList(games);
    }

    /** Tests the address in the box step by step and says what to fix (off the render thread: it opens sockets). */
    private void startCheck() {
        if (checking || connecting) return;
        String target = hostField.getText().trim();
        checking = true;
        checkPanel.clearChildren();
        checkPanel.add(new Label("CONNECTION CHECK", game.ui.skin)).left().padBottom(10).row();
        checkPanel.add(new Label("Checking " + (target.isEmpty() ? "?" : target) + "… this takes up to 10 seconds.",
                game.ui.skin, "muted")).left().expand().top().row();
        checkScrim.setVisible(true);
        checkPanel.setVisible(true);
        Thread t = new Thread(() -> checkResult.set(ConnectionCheck.run(target, Ports.TCP)), "connection-check");
        t.setDaemon(true);
        t.start();
    }

    private void showReport(ConnectionCheck.Report r) {
        checking = false;
        status.setText(r.verdict());
        var skin = game.ui.skin;
        float textW = CHECK_PANEL_W - 48;
        checkPanel.clearChildren();
        checkPanel.defaults().left();
        checkPanel.add(new Label("CONNECTION CHECK", skin)).colspan(3).padBottom(10).row();
        for (ConnectionCheck.Line l : r.lines()) {
            Label outcome = new Label(switch (l.outcome()) {
                case OK -> "OK";
                case FAILED -> "FAILED";
                case NOT_TESTED -> "NOT TESTED";
            }, skin, "muted");
            outcome.setColor(l.outcome() == ConnectionCheck.Outcome.OK ? Palette.SUCCESS
                    : l.outcome() == ConnectionCheck.Outcome.FAILED ? Palette.DANGER : Palette.TEXT_MUTED);
            Label detail = new Label(l.detail(), skin, "muted");
            detail.setWrap(true);
            checkPanel.add(new Label(l.label(), skin, "muted")).width(160);
            checkPanel.add(outcome).width(110);
            checkPanel.add(detail).width(textW - 270).padBottom(4).row();
        }
        Label verdict = new Label(r.verdict(), skin);
        verdict.setWrap(true);
        verdict.setColor(r.ok() ? Palette.SUCCESS : Palette.TEXT);
        checkPanel.add(verdict).colspan(3).width(textW).padTop(12).row();
        Label fix = new Label(r.fix(), skin, "muted");
        fix.setWrap(true);
        checkPanel.add(fix).colspan(3).width(textW).padTop(6).expandY().top().row();
        Table buttons = new Table();
        buttons.add(game.ui.button("CHECK AGAIN", "secondary", this::startCheck)).size(170, 42).padRight(12);
        buttons.add(game.ui.button("CLOSE", "default", this::closeCheck)).size(130, 42);
        checkPanel.add(buttons).colspan(3).right();
        game.audio.play(r.ok() ? Sfx.READY : Sfx.BACK);
    }

    private void closeCheck() {
        if (checking) return;
        checkPanel.setVisible(false);
        checkScrim.setVisible(false);
    }

    private void rebuildLanList(List<LanBrowser.Game> games) {
        lanShown = games;
        var skin = game.ui.skin;
        lanList.clearChildren();
        lanList.add(new Label("Games on this network", skin, "muted")).left().padBottom(6).row();
        if (games.isEmpty()) {
            lanList.add(new Label("searching…", skin, "muted")).left().row();
            return;
        }
        for (int i = 0; i < Math.min(LAN_ROWS, games.size()); i++) {
            LanBrowser.Game g = games.get(i);
            String name = g.hostName().length() > 12 ? g.hostName().substring(0, 12) : g.hostName();
            String label = name + "  " + g.players() + "/" + g.maxPlayers() + (g.phase() == LobbyCodec.PHASE_IN_SESSION ? " ·racing" : "");
            lanList.add(game.ui.button(label, "small", () -> hostField.setText(g.target()))).width(LAN_W).height(LAN_ROW_H).left().padBottom(4).row();
        }
    }

    @Override
    public void dispose() {
        lan.close();
        super.dispose();
    }

    private void backToMenu() {
        if (!connecting) game.setScreenWithFade(new MenuScreen(game));
    }

    @Override
    protected boolean onBack() {
        if (checkPanel.isVisible()) {
            closeCheck();
            return true;
        }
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
        String calendar = calendarCsv();
        lastAttemptJoined = false;
        game.settings.setHostCalendar(calendar);
        game.settings.setHostTime(TIMES[timeIdx]);
        String err = game.hostGame(nameField.getText().trim(), avatar, calendar, TIMES[timeIdx]);
        if (err != null) showError(err);
        else setConnecting();
    }

    private void join() {
        joinOrWatch(false);
    }

    /** Join the address as a spectator. */
    private void watch() {
        joinOrWatch(true);
    }

    private void joinOrWatch(boolean spectator) {
        if (connecting || !validName()) return;
        lastAttemptJoined = true;
        String text = hostField.getText().trim();
        JoinLink target;
        try {
            target = JoinLink.parse(text, Ports.TCP);
        } catch (IllegalArgumentException e) {
            showError(e.getMessage(), false);
            return;
        }
        save(text);
        if (spectator) game.watchAny(target.hosts(), target.port(), nameField.getText().trim(), avatar);
        else game.joinAny(target.hosts(), target.port(), nameField.getText().trim(), avatar);
        setConnecting();
    }

    private void save(String host) {
        game.settings.setPlayer(nameField.getText().trim(), host.equals("127.0.0.1") ? hostField.getText().trim() : host, avatar);
    }

    private void setConnecting() {
        connecting = true;
        hostButton.setDisabled(true);
        joinButton.setDisabled(true);
        watchButton.setDisabled(true);
        status.setStyle(game.ui.skin.get("muted", Label.LabelStyle.class));
        status.setText("Connecting…");
    }

    public void showError(String reason) {
        showError(reason, true);
    }

    public void showError(String reason, boolean withHint) {
        connecting = false;
        hostButton.setDisabled(false);
        joinButton.setDisabled(false);
        watchButton.setDisabled(false);
        status.setStyle(game.ui.skin.get("danger", Label.LabelStyle.class));
        game.audio.play(Sfx.BACK);
        if (withHint && lastAttemptJoined) {
            // a failed join: find out why and say what to do, instead of leaving the player to guess
            status.setText("Could not connect. Checking why…");
            lastAttemptJoined = false;
            startCheck();
            return;
        }
        status.setText(reason + (withHint ? "  ·  " + HINT : ""));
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
                b.draw(game.tex.circle, 480 + MathUtils.cos(ang) * 14 - 3, SPINNER_Y + MathUtils.sin(ang) * 14 - 3, 6, 6);
            }
            b.setColor(Color.WHITE);
        }
        if (!connecting) game.fonts.draw(b, FontStyle.BODY_16, "? or F1: how to play · F11 fullscreen", 480, 26, Palette.TEXT_MUTED, Align.center);
    }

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
            game.avatars.draw(batch, idx, idx, cx, cy, size, 1f);   // helmet i is car colour i (the server keeps it if free)
        }
    }
}
