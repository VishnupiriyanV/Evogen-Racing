package party.client;

import com.badlogic.gdx.Game;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Screen;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.utils.BufferUtils;
import com.badlogic.gdx.utils.ScreenUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.viewport.FitViewport;
import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import party.client.fx.AvatarRenderer;
import party.client.fx.Banner;
import party.client.fx.Flash;
import party.client.fx.Particles;
import party.client.fx.PartyBackground;
import party.client.fx.ScreenShake;
import party.client.fx.TextureFactory;
import party.client.games.ClientMinigameRegistry;
import party.client.games.goldrush.GoldRushView;
import party.client.games.hill.HillView;
import party.client.games.hunt.HuntView;
import party.client.games.race.NeonRaceView;
import party.client.games.roulette.RouletteView;
import party.client.games.GameRenderContext;
import party.client.input.GlobalKeys;
import party.client.three.Models;
import party.client.three.Scene3D;
import party.client.overlay.DebugFlags;
import party.client.overlay.HelpOverlay;
import party.client.overlay.HowToPlay;
import party.client.overlay.NetGraphOverlay;
import party.client.overlay.Toast;
import party.client.screens.BaseScreen;
import party.client.screens.BoardScreen;
import party.client.screens.ConnectScreen;
import party.client.screens.FinalScreen;
import party.client.screens.GameScreen;
import party.client.screens.IntroScreen;
import party.client.screens.LobbyScreen;
import party.client.screens.MenuScreen;
import party.client.screens.ResultsScreen;
import party.client.screens.SplashScreen;
import party.client.services.Assets;
import party.client.services.Audio;
import party.client.services.AssetPaths;
import party.client.services.FontStyle;
import party.client.services.Fonts;
import party.client.services.Palette;
import party.client.services.Settings;
import party.client.services.UiSkin;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.SessionCodec;
import party.common.net.ConditionerProfile;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.net.Ports;
import party.common.util.Log;
import party.netclient.ClientModel;
import party.netclient.ClientSession;
import party.netclient.JoinLink;
import party.netclient.NetEvent;
import party.netclient.bot.BotBrains;
import party.netclient.bot.BotClient;
import party.netclient.metrics.CsvLogger;
import party.netclient.metrics.NetSnapshot;
import party.server.ServerConfig;
import party.server.ServerMain;

/**
 * The libGDX application: owns the services, the network session, the screens and the overlays.
 * Every frame it drains network events, routes them to the model and the screens, renders the
 * current screen, then the overlays and the fade.
 */
public final class MiniPartyGame extends Game {
    public static final float W = 960, H = 540;
    private static final float FADE_OUT = 0.3f, FADE_IN = 0.35f;
    private static final float MAX_DELTA = 0.25f;
    private static final float RECONNECT_EVERY = 2f, RECONNECT_FOR = 30f;
    private static final float TICK = 1f / GameConstants.TICK_HZ;

    public FitViewport viewport;
    public SpriteBatch batch;
    public ShapeRenderer shapes;
    public TextureFactory tex;
    public Assets assets;
    public Fonts fonts;
    public Audio audio;
    public UiSkin ui;
    public Settings settings;
    public PartyBackground background;
    public Particles particles;
    public ScreenShake shake;
    public Flash flash;
    public AvatarRenderer avatars;
    public Toast toasts;
    public Banner banner;
    public DebugFlags debug;
    public GlobalKeys keys;
    public GameRenderContext renderContext;
    public Scene3D scene3D;
    public Models models3D;
    public final ClientMinigameRegistry minigames = new ClientMinigameRegistry();
    public final ClientModel model = new ClientModel();

    private final String[] launchArgs;
    private HelpOverlay help;
    private NetGraphOverlay netGraph;
    private ClientSession session;
    private ServerMain.ServerHandle hosted;
    private final List<BotClient> bots = new ArrayList<>();
    private final CsvLogger csv = new CsvLogger();
    private ConditionerProfile preset = ConditionerProfile.PERFECT;
    private String host;
    private int tcpPort = Ports.TCP;
    private String playerName = "Player";
    private int avatar;

    private Screen nextScreen;
    private float fade;
    private boolean fadingOut, fadingIn;
    private final Color fadeColor = new Color();

    private boolean reconnecting;
    private float reconnectElapsed, reconnectWait;
    private boolean screenshotRequested;
    private float csvAcc;
    private long csvStartNs;
    private int csvTick;

    public MiniPartyGame(String... launchArgs) {
        this.launchArgs = launchArgs;
    }

    // =====================================================================================
    // Lifecycle
    // =====================================================================================

    @Override
    public void create() {
        Log.toFile(outputPath("logs/client-" + stamp() + ".log"));
        settings = new Settings();
        viewport = new FitViewport(W, H, new OrthographicCamera());
        viewport.getCamera().position.set(W / 2, H / 2, 0);
        batch = new SpriteBatch();
        shapes = new ShapeRenderer();
        tex = new TextureFactory();
        fonts = new Fonts();
        fonts.load();
        assets = new Assets();
        audio = new Audio(settings);
        ui = new UiSkin(fonts, audio, tex);
        minigames.register(MinigameId.ROULETTE, c -> new RouletteView(c, ui));
        minigames.register(MinigameId.GOLD_RUSH, GoldRushView::new);
        minigames.register(MinigameId.NEON_RACE, NeonRaceView::new);
        minigames.register(MinigameId.KING_OF_THE_HILL, HillView::new);
        minigames.register(MinigameId.SHADOW_HUNT, HuntView::new);
        background = new PartyBackground(tex);
        particles = new Particles(tex, assets);
        shake = new ScreenShake();
        flash = new Flash();
        avatars = new AvatarRenderer(tex, assets, fonts);
        toasts = new Toast(fonts, tex);
        banner = new Banner(fonts, tex);
        debug = new DebugFlags();
        help = new HelpOverlay();
        netGraph = new NetGraphOverlay();
        netGraph.setExtra((l2, l3) -> targetScreen() instanceof GameScreen gs && gs.netGraphLines(l2, l3));
        keys = new GlobalKeys(this);
        scene3D = new Scene3D(viewport);
        models3D = new Models(assets);
        renderContext = new GameRenderContext(batch, shapes, (OrthographicCamera) viewport.getCamera(), assets,
                fonts, audio, particles, shake, flash, tex, avatars, toasts, model, debug, banner, scene3D, models3D, () -> session);
        applyLaunchArgs();
        audio.music(AssetPaths.MUSIC_MENU);
        setScreen(new SplashScreen(this));
    }

    private void applyLaunchArgs() {
        for (String a : launchArgs) {
            if (a.startsWith("--preset=")) preset = ConditionerProfile.byName(a.substring(9));
            if (a.equals("--debug")) {
                debug.netGraph = true;
                debug.debug = true;
            }
        }
    }

    /** Launcher option --host=IP --name=N --autoconnect, used by the Connect screen. */
    public String launchOption(String key) {
        for (String a : launchArgs) {
            if (a.equals("--" + key)) return "";
            if (a.startsWith("--" + key + "=")) return a.substring(key.length() + 3);
        }
        return null;
    }

    @Override
    public void render() {
        float delta = Math.min(Gdx.graphics.getDeltaTime(), MAX_DELTA);
        drainEvents();
        updateReconnect(delta);
        updateCsv(delta);
        audio.update(delta);
        toasts.update(delta);
        banner.update(delta);
        if (session != null) netGraph.update(delta, session.metrics(), "delta");

        ScreenUtils.clear(Palette.BG_DEEP);
        viewport.apply();
        batch.setProjectionMatrix(viewport.getCamera().combined);
        if (screen != null) screen.render(delta);
        drawOverlays(delta);
        if (screenshotRequested) {
            screenshotRequested = false;
            screenshot();
        }
    }

    private void drawOverlays(float delta) {
        batch.setProjectionMatrix(viewport.getCamera().combined);
        if (debug.netGraph) netGraph.draw(batch, shapes, fonts, tex, session != null ? session.metrics() : NetSnapshot.EMPTY);
        batch.begin();
        if (reconnecting) {
            toastBanner("Reconnecting… " + (int) (RECONNECT_FOR - reconnectElapsed) + " s");
        }
        banner.draw(batch, W / 2, H / 2);
        toasts.draw(batch);
        drawHelp();
        drawFade(delta);
        batch.end();
    }

    private final Vector2 mouse = new Vector2();
    /** Addresses still to try for the join in progress (see joinAny). */
    private final ArrayDeque<String> fallbackHosts = new ArrayDeque<>();

    private void drawHelp() {
        mouse.set(Gdx.input.getX(), Gdx.input.getY());
        viewport.unproject(mouse);
        help.drawButton(batch, fonts, tex, HelpOverlay.hitsButton(mouse.x, mouse.y), debug.help);
        if (!debug.help) return;
        MinigameId id = helpGame();
        help.draw(batch, fonts, tex, id != null ? HowToPlay.of(id) : HowToPlay.PARTY,
                id != null ? Palette.accent(id) : Palette.CTA);
    }

    /** The game the help page is about: the one being played, or the one coming up next. */
    private MinigameId helpGame() {
        return switch (model.phase) {
            case INTRO, GAME, RESULTS -> model.currentGame;
            case BOARD -> model.nextGame;
            default -> null;
        };
    }

    private void toastBanner(String text) {
        batch.setColor(fadeColor.set(0, 0, 0, 0.55f));
        batch.draw(tex.white, 0, 0, W, H);
        batch.setColor(Color.WHITE);
        fonts.drawCentered(batch, FontStyle.TITLE_48, text, W / 2, H / 2, Palette.TEXT);
    }

    private void drawFade(float delta) {
        if (fadingOut) {
            fade += delta / FADE_OUT;
            if (fade >= 1f) {
                fade = 1f;
                fadingOut = false;
                fadingIn = true;
                Screen old = screen;
                setScreen(nextScreen);
                nextScreen = null;
                if (old != null) old.dispose();
            }
        } else if (fadingIn) {
            fade -= delta / FADE_IN;
            if (fade <= 0) {
                fade = 0;
                fadingIn = false;
            }
        }
        if (fade > 0) drawIris(fade);
    }

    /**
     * Party-show iris wipe: a circle closes on the centre of the screen, the screen changes while
     * it is shut, and it opens again. closed = 0 fully open, 1 fully shut.
     */
    private void drawIris(float closed) {
        float maxR = (float) Math.hypot(W / 2, H / 2) + 4;
        float r = maxR * (1 - Interpolation.pow2In.apply(closed));
        batch.setColor(Palette.BG_DEEP);
        if (r < 1) {
            batch.draw(tex.white, 0, 0, W, H);
        } else {
            float cx = W / 2, cy = H / 2;
            batch.draw(tex.iris, cx - r, cy - r, 2 * r, 2 * r);
            batch.draw(tex.white, 0, 0, W, Math.max(0, cy - r));
            batch.draw(tex.white, 0, cy + r, W, Math.max(0, H - cy - r));
            batch.draw(tex.white, 0, cy - r, Math.max(0, cx - r), 2 * r);
            batch.draw(tex.white, cx + r, cy - r, Math.max(0, W - cx - r), 2 * r);
        }
        batch.setColor(Color.WHITE);
    }

    /** Switches screens with a 0.2 s fade out and 0.25 s fade in. The old screen is disposed. */
    public void setScreenWithFade(Screen next) {
        // start the crossfade with the picture fade, so the two change together
        audio.music(musicFor(next));
        if (nextScreen != null) nextScreen.dispose();
        nextScreen = next;
        fadingOut = true;
        fadingIn = false;
    }

    /** One place decides the music: by screen, and in a game by which game it is. */
    private String musicFor(Screen next) {
        if (next instanceof MenuScreen || next instanceof ConnectScreen || next instanceof SplashScreen) return AssetPaths.MUSIC_MENU;
        if (next instanceof FinalScreen) return AssetPaths.MUSIC_MENU;
        if (!(next instanceof GameScreen) || model.currentGame == null) return AssetPaths.MUSIC_LOBBY;
        return switch (model.currentGame) {
            case ROULETTE -> AssetPaths.MUSIC_ROULETTE;
            case GOLD_RUSH, KING_OF_THE_HILL -> AssetPaths.MUSIC_HILL;
            case NEON_RACE -> AssetPaths.MUSIC_RACE;
            case SHADOW_HUNT -> AssetPaths.MUSIC_HUNT;
        };
    }

    /** The screen that is showing, or about to be once the fade finishes. */
    public Screen targetScreen() {
        return nextScreen != null ? nextScreen : screen;
    }

    @Override
    public void resize(int width, int height) {
        viewport.update(width, height, true);
        super.resize(width, height);
    }

    @Override
    public void dispose() {
        csv.stop();
        for (BotClient b : bots) b.stop();
        if (session != null) session.close();
        if (hosted != null) {
            // let the goodbye packets leave before the server goes away
            try { Thread.sleep(100); } catch (InterruptedException ignored) { }
            hosted.stop();
        }
        if (screen != null) screen.dispose();
        if (nextScreen != null) nextScreen.dispose();
        scene3D.dispose();
        models3D.dispose();
        ui.dispose();
        fonts.dispose();
        assets.dispose();
        audio.dispose();
        tex.dispose();
        shapes.dispose();
        batch.dispose();
    }

    // =====================================================================================
    // Connecting
    // =====================================================================================

    /** Starts a server in this process and joins it. Returns an error message, or null. */
    public String hostGame(String name, int avatarIdx) {
        if (hosted == null) {
            try {
                hosted = ServerMain.startInBackground(ServerConfig.defaults());
            } catch (IOException e) {
                return "Cannot host: " + e.getMessage() + " (is another server running?)";
            }
        }
        fallbackHosts.clear();
        join("127.0.0.1", hosted.tcpPort(), name, avatarIdx);
        return null;
    }

    /**
     * Joins the first address that answers: an invite can hold the LAN address and the Tailscale one,
     * and only one of them is reachable from where this player is.
     */
    public void joinAny(List<String> hosts, int tcpPort, String name, int avatarIdx) {
        fallbackHosts.clear();
        fallbackHosts.addAll(hosts.subList(1, hosts.size()));
        join(hosts.get(0), tcpPort, name, avatarIdx);
    }

    public void join(String host, int tcpPort, String name, int avatarIdx) {
        this.host = host;
        this.tcpPort = tcpPort;
        this.playerName = name;
        this.avatar = avatarIdx;
        long token = hosted != null && isLocal(host) ? 0 : settings.tokenFor(host);
        openSession(token);
    }

    private void openSession(long prevToken) {
        if (session != null) session.abort();
        session = new ClientSession();
        session.setPreset(preset);
        session.connect(host, tcpPort, playerName, avatar, false, prevToken);
    }

    public void leave() {
        reconnecting = false;
        for (BotClient b : bots) b.stop();
        bots.clear();
        if (session != null) session.close();
        session = null;
        if (hosted != null) {
            hosted.stop();
            hosted = null;
        }
        model.phase = ClientModel.Phase.CONNECTING;
        setScreenWithFade(new ConnectScreen(this));
    }

    public boolean isHosting() { return hosted != null; }

    /**
     * What to share so others can join: the host's LAN address and lobby port, plus its Tailscale
     * address when it has one (friends elsewhere). A player who joined by address can pass the same
     * invite on. null when there is nothing useful to share.
     */
    public JoinLink invite() {
        if (hosted != null) {
            String lan = bestLanAddress(), vpn = tailscaleAddress();
            if (lan == null) return vpn == null ? null : new JoinLink(vpn, hosted.tcpPort());
            return new JoinLink(lan, hosted.tcpPort(), vpn);
        }
        if (host != null && !isLocal(host)) return new JoinLink(host, tcpPort);
        return null;
    }

    /** Home networks first (192.168.x), then 10.x, then 172.16-31.x. */
    private static String bestLanAddress() {
        List<String> ips = lanAddresses();
        for (String prefix : new String[] {"192.168.", "10.", "172."}) {
            for (String ip : ips) if (ip.startsWith(prefix)) return ip;
        }
        return ips.isEmpty() ? null : ips.get(0);
    }
    public ClientSession session() { return session; }

    public void addBot() {
        if (session == null || !session.isJoined() || model.phase != ClientModel.Phase.LOBBY) {
            toasts.show("Bots can join in the lobby only");
            return;
        }
        if (model.players.size() >= GameConstants.MAX_PLAYERS) {
            toasts.show("The lobby is full", Palette.WARN);
            return;
        }
        String botHost = hosted != null ? "127.0.0.1" : host;
        BotClient bot = BotBrains.registerAll(new BotClient(botHost, tcpPort, "Bot " + (bots.size() + 1), System.nanoTime()));
        bot.start();
        bots.add(bot);
        toasts.show("Adding " + bot.name());
    }

    // =====================================================================================
    // Event routing
    // =====================================================================================

    private void drainEvents() {
        if (session == null) return;
        for (NetEvent e; session != null && (e = session.pollEvent()) != null; ) route(e);
    }

    private void route(NetEvent e) {
        boolean wasInSession = model.isInSession();
        if (reconnecting && (e instanceof NetEvent.ConnectFailed || e instanceof NetEvent.Rejected)) {
            Log.info("reconnect attempt failed: %s", e);
            return; // keep trying, the model stays as it was
        }
        if (e instanceof NetEvent.Disconnected d && wasInSession) {
            startReconnect(d.reason());
            return;
        }
        if ((e instanceof NetEvent.ConnectFailed || e instanceof NetEvent.Disconnected)
                && !fallbackHosts.isEmpty()) {
            String next = fallbackHosts.poll();
            Log.info("%s did not answer (%s), trying %s", host, e, next);
            toasts.show("Trying " + next + (JoinLink.isTailscale(next) ? " (Tailscale)" : "") + "…");
            join(next, tcpPort, playerName, avatar);
            return;
        }
        if (e instanceof NetEvent.Welcome) fallbackHosts.clear();
        model.apply(e);
        switch (e) {
            case NetEvent.Welcome w -> {
                settings.saveToken(host, w.welcome().token());
                if (reconnecting) {
                    reconnecting = false;
                    toasts.show("Reconnected", Palette.SUCCESS);
                }
            }
            case NetEvent.LobbyState ls -> {
                if (!(targetScreen() instanceof LobbyScreen) && !model.isInSession()) setScreenWithFade(new LobbyScreen(this));
            }
            case NetEvent.Message m -> routeMessage(m);
            case NetEvent.Rejected r -> failToConnect(r.reason(), false);
            case NetEvent.ConnectFailed f -> failToConnect(f.reason(), true);
            case NetEvent.Disconnected d -> failToConnect("Disconnected: " + d.reason(), true);
            case NetEvent.Joined j -> { }
        }
        if (targetScreen() instanceof BaseScreen s) s.onNetEvent(e);
    }

    private void routeMessage(NetEvent.Message m) {
        if (m.channel() == Connection.CH_SESSION) {
            switch (m.type()) {
                case MsgType.BOARD_STATE -> setScreenWithFade(new BoardScreen(this));
                case MsgType.MINIGAME_INTRO -> setScreenWithFade(new IntroScreen(this));
                case MsgType.MINIGAME_START -> setScreenWithFade(new GameScreen(this));
                case MsgType.MINIGAME_END -> setScreenWithFade(new ResultsScreen(this));
                case MsgType.SESSION_END -> setScreenWithFade(new FinalScreen(this));
                case MsgType.PLAYER_STATUS -> playerStatusToast(m.body());
                default -> { }
            }
        } else if (targetScreen() instanceof GameScreen gs) {
            gs.onGameMessage(m.type(), ByteBuffer.wrap(m.body()));
        }
    }

    private void playerStatusToast(byte[] body) {
        SessionCodec.PlayerStatus st = SessionCodec.decodePlayerStatus(ByteBuffer.wrap(body));
        PlayerInfo p = model.players.get(st.id());
        String name = p != null ? p.name() : "Player " + (st.id() + 1);
        if (st.connected()) toasts.show(name + " is back", Palette.SUCCESS);
        else toasts.show(name + " went offline", Palette.WARN);
    }

    private void failToConnect(String reason, boolean withHint) {
        Log.warn("connection failed: %s", reason);
        if (session != null) session.abort();
        session = null;
        if (targetScreen() instanceof ConnectScreen cs) cs.showError(reason, withHint);
        else {
            ConnectScreen cs = new ConnectScreen(this);
            cs.showError(reason, withHint);
            setScreenWithFade(cs);
        }
    }

    private void startReconnect(String reason) {
        Log.info("lost the server (%s), reconnecting", reason);
        reconnecting = true;
        reconnectElapsed = 0;
        reconnectWait = 0;
    }

    private void updateReconnect(float delta) {
        if (!reconnecting) return;
        reconnectElapsed += delta;
        reconnectWait -= delta;
        if (reconnectElapsed > RECONNECT_FOR) {
            reconnecting = false;
            model.phase = ClientModel.Phase.CONNECTING;
            failToConnect("Lost the server and could not reconnect within 30 s", true);
            return;
        }
        if (reconnectWait <= 0) {
            reconnectWait = RECONNECT_EVERY;
            openSession(model.token);
        }
    }

    // =====================================================================================
    // Keys: F2 screenshot, F5 preset, F7 CSV
    // =====================================================================================

    public void requestScreenshot() { screenshotRequested = true; }

    private void screenshot() {
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        byte[] pixels = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
        // make it opaque, the frame buffer alpha is meaningless here
        for (int i = 3; i < pixels.length; i += 4) pixels[i] = (byte) 255;
        Pixmap pm = new Pixmap(w, h, Pixmap.Format.RGBA8888);
        BufferUtils.copy(pixels, 0, pm.getPixels(), pixels.length);
        Path file = outputPath("reports/shots/shot-" + stamp() + ".png");
        file.getParent().toFile().mkdirs();
        PixmapIO.writePNG(Gdx.files.absolute(file.toString()), pm);
        pm.dispose();
        toasts.show("Saved " + file.getFileName());
        Log.info("screenshot %s", file);
    }

    public void nextPreset() {
        preset = preset.next();
        if (session != null) session.setPreset(preset);
        toasts.show("Network: " + preset.label(), Palette.DIAGNOSTIC);
    }

    /** F6: UDP <-> TCP tunnelling, the head-of-line blocking demo. */
    public void toggleTransport() {
        if (session == null || !session.isJoined()) {
            toasts.show("Connect first");
            return;
        }
        boolean tcp = !session.isTcpMode();
        session.setTransportTcp(tcp);
        toasts.show(tcp ? "Transport: TCP (watch the stutter)" : "Transport: UDP", tcp ? Palette.DANGER : Palette.SUCCESS);
    }

    public void toggleCsv() {
        if (csv.isCapturing()) {
            csv.stop();
            toasts.show("CSV saved: " + csv.path().getFileName());
            return;
        }
        try {
            csv.start(outputPath("logs/client-" + stamp() + ".csv"));
            csvStartNs = System.nanoTime();
            csvTick = 0;
            toasts.show("CSV capture: " + csv.path().getFileName());
        } catch (IOException e) {
            toasts.show("CSV failed: " + e.getMessage(), Palette.DANGER);
        }
    }

    private void updateCsv(float delta) {
        if (!csv.isCapturing() || session == null) return;
        csvAcc += delta;
        while (csvAcc >= TICK) {
            csvAcc -= TICK;
            writeCsvRow(session.metrics());
        }
    }

    private void writeCsvRow(NetSnapshot s) {
        Object[] extra = targetScreen() instanceof GameScreen gs ? gs.csvExtras() : null;
        // extras: predErrPx, maxCorrPx, pendingInputs, snapBuffer, extrapolating, snapshotBytes, undecodable, interpDelayMs
        Object ex = null;
        csv.row((System.nanoTime() - csvStartNs) / 1_000_000L, csvTick++,
                model.currentGame != null && model.phase == ClientModel.Phase.GAME ? model.currentGame.name() : "",
                preset.name(), s.tcp() ? "tcp" : "udp", "delta",
                extra != null ? extra[7] : ex,
                round1(s.rttMs()), round1(s.rttVarMs()), round1(s.jitterMs()), round1(s.lossOutPct()), round1(s.lossInPct()),
                Math.round(s.bytesInPerSec()), Math.round(s.bytesOutPerSec()),
                Math.round(s.pktsInPerSec()), Math.round(s.pktsOutPerSec()),
                s.resends(), s.dupes(), s.outOfOrder(),
                extra != null ? extra[6] : ex,
                extra != null ? extra[0] : ex, extra != null ? extra[1] : ex, extra != null ? extra[2] : ex,
                extra != null ? extra[3] : ex, extra != null ? extra[4] : ex, extra != null ? extra[5] : ex);
    }

    private static float round1(float v) {
        return Math.round(v * 10) / 10f;
    }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    /** This machine's Tailscale address (100.64.0.0/10), or null without Tailscale. */
    public static String tailscaleAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && JoinLink.isTailscale(a.getHostAddress())) return a.getHostAddress();
                }
            }
        } catch (IOException e) {
            Log.warn("cannot list network interfaces: %s", e.getMessage());
        }
        return null;
    }

    /** Site-local IPv4 addresses, for "Others join: ..." in the lobby. */
    public static List<String> lanAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) out.add(a.getHostAddress());
                }
            }
        } catch (IOException e) {
            Log.warn("cannot list network interfaces: %s", e.getMessage());
        }
        return out;
    }

    private static boolean isLocal(String host) {
        return host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost");
    }

    /**
     * Logs and reports go to the project root even though the desktop run task starts in assets/,
     * or to ~/MiniParty when the working folder is read-only.
     */
    public static Path outputPath(String relative) {
        File cwd = new File("").getAbsoluteFile();
        File root = cwd.getName().equals("assets") && cwd.getParentFile() != null ? cwd.getParentFile() : cwd;
        // a packaged app can start in a folder it may not write to (macOS starts apps in "/")
        if (!root.canWrite()) root = new File(System.getProperty("user.home"), "MiniParty");
        return root.toPath().resolve(relative);
    }

    private static String stamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    public NetSnapshot net() {
        return session != null ? session.metrics() : NetSnapshot.EMPTY;
    }

    public NetGraphOverlay netGraph() { return netGraph; }
    public ConditionerProfile preset() { return preset; }
}
