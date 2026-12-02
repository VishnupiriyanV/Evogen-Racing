package evogen.client;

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
import evogen.client.fx.AvatarRenderer;
import evogen.client.fx.Banner;
import evogen.client.fx.Flash;
import evogen.client.fx.Particles;
import evogen.client.fx.MenuBackground;
import evogen.client.fx.ScreenShake;
import evogen.client.fx.TextureFactory;
import evogen.client.games.GameRenderContext;
import evogen.client.games.race.EarlyTrackMessages;
import evogen.client.input.GamepadInput;
import evogen.client.input.GlobalKeys;
import evogen.client.three.Models;
import evogen.client.three.Scene3D;
import evogen.client.overlay.DebugFlags;
import evogen.client.overlay.HelpOverlay;
import evogen.client.overlay.HowToPlay;
import evogen.client.overlay.NetGraphOverlay;
import evogen.client.overlay.Toast;
import evogen.client.screens.BaseScreen;
import evogen.client.screens.ClassificationScreen;
import evogen.client.screens.ConnectScreen;
import evogen.client.screens.FinalScreen;
import evogen.client.screens.GameScreen;
import evogen.client.screens.LobbyScreen;
import evogen.client.screens.MenuScreen;
import evogen.client.screens.SplashScreen;
import evogen.client.screens.StandingsScreen;
import evogen.client.services.Assets;
import evogen.client.services.Audio;
import evogen.client.services.AssetPaths;
import evogen.client.services.FontStyle;
import evogen.client.services.Fonts;
import evogen.client.services.Palette;
import evogen.client.services.Settings;
import evogen.client.services.UiSkin;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.common.net.Ports;
import evogen.common.util.Log;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.JoinLink;
import evogen.netclient.NetEvent;
import evogen.netclient.bot.BotClient;
import evogen.netclient.metrics.CsvLogger;
import evogen.netclient.metrics.NetSnapshot;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;

public final class EvogenGame extends Game {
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
    public MenuBackground background;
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
    public final ClientModel model = new ClientModel();
    public final GamepadInput gamepad = new GamepadInput();
    private LocalSeat localSeat;
    private boolean splitLaunched;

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
    /** Joined with WATCH: a spectator, also on reconnect. */
    private boolean spectating;

    private Screen nextScreen;
    private float fade;
    private boolean fadingOut, fadingIn;
    private final Color fadeColor = new Color();

    private boolean reconnecting;
    private float reconnectElapsed, reconnectWait;
    private boolean screenshotRequested;
    private float autoShotEvery, autoShotWait;
    /** --frame-stats: log frame pacing (delta min/mean/max/stddev, ) every FRAME_STATS_EVERY seconds. */
    private static final float FRAME_STATS_EVERY = 5f;
    private boolean frameStats;
    /** Null when the launch options set the frame rate or turned vsync off. */
    private FramePacer pacer;
    private com.badlogic.gdx.Screen pacedScreen;
    private float statsWait, statsMin = Float.MAX_VALUE, statsMax;
    private double statsSum, statsSq, statsCpu;
    private float statsCpuMax;
    private int statsFrames;
    private float csvAcc;
    private long csvStartNs;
    private int csvTick;

    public EvogenGame(String... launchArgs) {
        this.launchArgs = launchArgs;
    }

    @Override
    public void create() {
        Log.toFile(outputPath("logs/client-" + stamp() + ".log"));
        settings = new Settings();
        if (settings.fullscreen()) evogen.client.input.GlobalKeys.applyFullscreen(true);
        evogen.client.input.KeyBindings.load(settings);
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
        background = new MenuBackground(tex);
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
        String shots = launchOption("autoshot");
        if (shots != null && !shots.isEmpty()) autoShotEvery = Float.parseFloat(shots);
        frameStats = launchOption("frame-stats") != null;
        if (launchOption("fps") == null && !"off".equals(launchOption("vsync"))) {
            pacer = new FramePacer(Gdx.graphics.getDisplayMode().refreshRate);
        }
        if (frameStats) Log.info("frame stats: display reports %d Hz", Gdx.graphics.getDisplayMode().refreshRate);
        audio.music(AssetPaths.MUSIC_MENU);
        setScreen(new SplashScreen(this));
    }

    private void applyLaunchArgs() {
        for (String a : launchArgs) {
            if (a.startsWith("--preset=")) preset = ConditionerProfile.byName(a.substring(9));
            if (a.startsWith("--input-redundancy=")) {
                debug.inputRedundancy = Math.max(1, Math.min(evogen.common.game.race.RaceCodec.MAX_INPUTS,
                        Integer.parseInt(a.substring("--input-redundancy=".length()))));
            }
            if (a.equals("--cockpit")) debug.startCamera = "cockpit";
            if (a.startsWith("--camera=")) debug.startCamera = a.substring("--camera=".length()).toLowerCase();
            if (a.equals("--debug")) {
                debug.netGraph = true;
                debug.debug = true;
            }
        }
    }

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
        long cpuFrom = frameStats ? System.nanoTime() : 0;
        if (frameStats) frameStats(delta);
        pace(delta);
        drainEvents();
        updateLocalSeat();
        gamepad.update(delta, nextScreen == null && screen instanceof BaseScreen bs ? bs.stage() : null);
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
        if (autoShotEvery > 0 && targetScreen() instanceof GameScreen) {
            autoShotWait -= delta;
            if (autoShotWait <= 0) {
                autoShotWait = autoShotEvery;
                screenshotRequested = true;
            }
        }
        if (screenshotRequested) {
            screenshotRequested = false;
            screenshot();
        }
        if (frameStats) {
            // GL calls are queued, so this is the CPU side of the frame; the rest of the frame time is the swap
            float cpu = (System.nanoTime() - cpuFrom) / 1e9f;
            statsCpu += cpu;
            statsCpuMax = Math.max(statsCpuMax, cpu);
        }
    }

    /** Races measure their own frame pacing (FramePacer); every other screen runs at the display rate. */
    private void pace(float delta) {
        if (pacer == null) return;
        if (screen != pacedScreen) {
            pacedScreen = screen;
            int was = pacer.cap();
            if (screen instanceof GameScreen) pacer.restart();
            else pacer.stop();
            if (pacer.cap() != was) Gdx.graphics.setForegroundFPS(pacer.cap());
            return;
        }
        if (screen instanceof GameScreen && pacer.frame(delta)) {
            Gdx.graphics.setForegroundFPS(pacer.cap());
            Log.info("frame pacing: frames slower than the display, capped at %d fps for even motion", pacer.cap());
        }
    }

    private void frameStats(float delta) {
        statsFrames++;
        statsSum += delta;
        statsSq += (double) delta * delta;
        statsMin = Math.min(statsMin, delta);
        statsMax = Math.max(statsMax, delta);
        statsWait += delta;
        if (statsWait < FRAME_STATS_EVERY) return;
        double mean = statsSum / statsFrames, sd = Math.sqrt(Math.max(0, statsSq / statsFrames - mean * mean));
        Log.info("frame stats: %d frames, mean %.2f ms, sd %.2f ms, min %.2f ms, max %.2f ms, cpu mean %.2f ms max %.2f ms",
                statsFrames, mean * 1000, sd * 1000, statsMin * 1000, statsMax * 1000,
                statsCpu / statsFrames * 1000, statsCpuMax * 1000f);
        statsWait = 0;
        statsFrames = 0;
        statsSum = statsSq = statsCpu = 0;
        statsCpuMax = 0;
        statsMin = Float.MAX_VALUE;
        statsMax = 0;
    }

    private void drawOverlays(float delta) {
        batch.setProjectionMatrix(viewport.getCamera().combined);
        if (debug.netGraph) netGraph.draw(batch, shapes, fonts, tex, session != null ? session.metrics() : NetSnapshot.EMPTY);
        batch.begin();
        if (reconnecting) {
            toastBanner("Reconnecting… " + (int) (RECONNECT_FOR - reconnectElapsed) + " s");
        }
        banner.draw(batch, W / 2, H / 2);
        gamepad.drawFocus(batch, tex);
        toasts.draw(batch);
        drawHelp();
        drawFade(delta);
        batch.end();
    }

    private final Vector2 mouse = new Vector2();
    private final ArrayDeque<String> fallbackHosts = new ArrayDeque<>();

    private void drawHelp() {
        mouse.set(Gdx.input.getX(), Gdx.input.getY());
        viewport.unproject(mouse);
        help.drawButton(batch, fonts, tex, HelpOverlay.hitsButton(mouse.x, mouse.y), debug.help);
        if (!debug.help) return;
        boolean onTrack = model.phase == ClientModel.Phase.ON_TRACK && model.part != null;
        help.draw(batch, fonts, tex, onTrack ? HowToPlay.of(model.part) : HowToPlay.CHAMPIONSHIP, Palette.NEON_CYAN);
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

    public void setScreenWithFade(Screen next) {
        audio.music(musicFor(next));
        if (nextScreen != null) nextScreen.dispose();
        nextScreen = next;
        fadingOut = true;
        fadingIn = false;
    }

    private String musicFor(Screen next) {
        if (next instanceof MenuScreen || next instanceof ConnectScreen || next instanceof SplashScreen) return AssetPaths.MUSIC_MENU;
        if (next instanceof FinalScreen) return AssetPaths.MUSIC_MENU;
        return next instanceof GameScreen ? AssetPaths.MUSIC_RACE : AssetPaths.MUSIC_LOBBY;
    }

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
        dropLocalSeat(null);
        for (BotClient b : bots) b.stop();
        if (session != null) session.close();
        if (hosted != null) {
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

    public String hostGame(String name, int avatarIdx, String calendarCsv, String timeOfDay) {
        spectating = false;
        if (hosted == null) {
            try {
                String damage = launchOption("damage");
                // --damage on the client's command line turns the optional damage rule on for games it hosts
                hosted = ServerMain.startInBackground(ServerConfig.parse(new String[] {"--calendar=" + calendarCsv,
                        "--replay-dir=" + outputPath(evogen.client.screens.ReplayScreen.DIR),
                        "--damage=" + (damage != null && !damage.equals("off") ? "on" : "off"),
                        "--time=" + timeOfDay}));
            } catch (IOException e) {
                return "Cannot host: " + e.getMessage() + " (is another server running?)";
            }
        }
        fallbackHosts.clear();
        join("127.0.0.1", hosted.tcpPort(), name, avatarIdx);
        return null;
    }

    /** Like {@link #joinAny} but as a spectator: no seat, TV cameras only. */
    public void watchAny(List<String> hosts, int tcpPort, String name, int avatarIdx) {
        connectAny(hosts, tcpPort, name, avatarIdx, true);
    }

    public void joinAny(List<String> hosts, int tcpPort, String name, int avatarIdx) {
        connectAny(hosts, tcpPort, name, avatarIdx, false);
    }

    private void connectAny(List<String> hosts, int tcpPort, String name, int avatarIdx, boolean spectator) {
        spectating = spectator;
        fallbackHosts.clear();
        fallbackHosts.addAll(hosts.subList(1, hosts.size()));
        join(hosts.get(0), tcpPort, name, avatarIdx);
    }

    public void join(String host, int tcpPort, String name, int avatarIdx) {
        this.host = host;
        this.tcpPort = tcpPort;
        this.playerName = name;
        this.avatar = avatarIdx;
        long token = spectating || (hosted != null && isLocal(host)) ? 0 : settings.tokenFor(host);
        openSession(token);
    }

    private void openSession(long prevToken) {
        if (session != null) session.abort();
        session = new ClientSession();
        session.setPreset(preset);
        if (spectating) session.connectAsSpectator(host, tcpPort, playerName, avatar, prevToken);
        else session.connect(host, tcpPort, playerName, avatar, false, prevToken);
    }

    public void leave() {
        reconnecting = false;
        dropLocalSeat(null);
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

    public JoinLink invite() {
        if (hosted != null) {
            String lan = bestLanAddress(), vpn = tailscaleAddress();
            if (lan == null) return vpn == null ? null : new JoinLink(vpn, hosted.tcpPort());
            return new JoinLink(lan, hosted.tcpPort(), vpn);
        }
        if (host != null && !isLocal(host)) return new JoinLink(host, tcpPort);
        return null;
    }

    private static String bestLanAddress() {
        List<String> ips = lanAddresses();
        for (String prefix : new String[] {"192.168.", "10.", "172."}) {
            for (String ip : ips) if (ip.startsWith(prefix)) return ip;
        }
        return ips.isEmpty() ? null : ips.get(0);
    }
    public ClientSession session() { return session; }

    /** The second local driver (split-screen), or null. */
    public LocalSeat localSeat() { return localSeat; }

    /** F9 in the lobby: add or remove a second driver on this machine (split-screen). */
    public void toggleLocalPlayer() {
        if (localSeat != null) {
            if (model.isInSession()) {
                toasts.show("The second driver stays until the championship ends");
                return;
            }
            dropLocalSeat("Split-screen off");
            return;
        }
        if (session == null || !session.isJoined() || model.phase != ClientModel.Phase.LOBBY) {
            toasts.show("A second local driver can join in the lobby only");
            return;
        }
        if (model.players.size() >= GameConstants.MAX_PLAYERS) {
            toasts.show("The lobby is full", Palette.WARN);
            return;
        }
        String seatHost = hosted != null ? "127.0.0.1" : host;
        localSeat = new LocalSeat(seatHost, tcpPort, playerName + " 2", (avatar + 1) % GameConstants.AVATAR_COUNT);
        toasts.show("Split-screen: " + localSeat.name() + " drives with the arrow keys or pad 2");
    }

    private void updateLocalSeat() {
        if (!splitLaunched && localSeat == null && model.phase == ClientModel.Phase.LOBBY && session != null
                && session.isJoined() && launchOption("split") != null) {
            splitLaunched = true;
            toggleLocalPlayer();
        }
        if (localSeat == null) return;
        localSeat.update(model);
        if (localSeat.failure() != null) dropLocalSeat(localSeat.name() + ": " + localSeat.failure());
    }

    private void dropLocalSeat(String toast) {
        if (localSeat == null) return;
        localSeat.close();
        localSeat = null;
        if (toast != null) toasts.show(toast, Palette.WARN);
    }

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
        BotClient bot = new BotClient(botHost, tcpPort, "Bot " + (bots.size() + 1), System.nanoTime());
        bot.start();
        bots.add(bot);
        toasts.show("Adding " + bot.name());
    }

    private void drainEvents() {
        if (session == null) return;
        for (NetEvent e; session != null && (e = session.pollEvent()) != null; ) route(e);
    }

    private void route(NetEvent e) {
        boolean wasInSession = model.isInSession();
        if (reconnecting && (e instanceof NetEvent.ConnectFailed || e instanceof NetEvent.Rejected)) {
            Log.info("reconnect attempt failed: %s", e);
            return;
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
                if (!spectating) settings.saveToken(host, w.welcome().token());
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

    private final EarlyTrackMessages early = new EarlyTrackMessages();

    private void routeMessage(NetEvent.Message m) {
        if (m.channel() == Connection.CH_SESSION) {
            early.onSessionMessage(m.type());
            switch (m.type()) {
                case MsgType.STANDINGS -> setScreenWithFade(new StandingsScreen(this));
                case MsgType.PART_START -> {
                    GameScreen gs = new GameScreen(this);
                    // model.apply already ran, so model.part is the new part; events that beat PART_START go in first
                    early.drainFor(model.part.code, msg -> gs.onGameMessage(msg.type(), ByteBuffer.wrap(msg.body())));
                    setScreenWithFade(gs);
                }
                case MsgType.PART_END -> setScreenWithFade(new ClassificationScreen(this));
                case MsgType.SESSION_END -> setScreenWithFade(new FinalScreen(this));
                case MsgType.PLAYER_STATUS -> playerStatusToast(m.body());
                default -> { }
            }
        } else if (targetScreen() instanceof GameScreen gs) {
            gs.onGameMessage(m.type(), ByteBuffer.wrap(m.body()));
        } else {
            early.offer(m);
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

    public void requestScreenshot() { screenshotRequested = true; }

    private void screenshot() {
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        byte[] pixels = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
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
        Object ex = null;
        csv.row((System.nanoTime() - csvStartNs) / 1_000_000L, csvTick++,
                model.part != null && model.phase == ClientModel.Phase.ON_TRACK ? model.part.name() : "",
                preset.name(), s.tcp() ? "tcp" : "udp", "delta",
                extra != null ? extra[7] : ex,
                round1(s.rttMs()), round1(s.rttVarMs()), round1(s.jitterMs()), round1(s.lossOutPct()), round1(s.lossInPct()),
                Math.round(s.bytesInPerSec()), Math.round(s.bytesOutPerSec()),
                Math.round(s.pktsInPerSec()), Math.round(s.pktsOutPerSec()),
                s.resends(), s.dupes(), s.outOfOrder(),
                extra != null ? extra[6] : ex,
                extra != null ? extra[0] : ex, extra != null ? extra[1] : ex, extra != null ? extra[2] : ex,
                extra != null ? extra[3] : ex, extra != null ? extra[4] : ex, extra != null ? extra[5] : ex,
                debug.predictionOff ? "off" : "on");
    }

    private static float round1(float v) {
        return Math.round(v * 10) / 10f;
    }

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

    public static Path outputPath(String relative) {
        File cwd = new File("").getAbsoluteFile();
        File root = cwd.getName().equals("assets") && cwd.getParentFile() != null ? cwd.getParentFile() : cwd;
        if (!root.canWrite()) root = new File(System.getProperty("user.home"), "EvogenRacing");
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
