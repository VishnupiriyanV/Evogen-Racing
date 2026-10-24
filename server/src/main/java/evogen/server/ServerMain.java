package evogen.server;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;
import evogen.common.util.Log;
import evogen.server.net.TcpLobbyServer;
import evogen.server.net.UdpServer;
import evogen.server.session.NetOutbox;
import evogen.server.session.ServerLoop;
import evogen.server.session.Session;
import evogen.server.web.SpectatorBridge;
import evogen.server.web.SpectatorFeed;

public final class ServerMain {
    private ServerMain() {}

    public static final class ServerHandle {
        private final int udpPort;
        private final int tcpPort;
        private final ServerLoop loop;
        private final Thread thread;
        private final UdpServer udp;
        private final TcpLobbyServer tcp;
        private evogen.server.web.Dashboard dashboard;

        private Session session;

        ServerHandle(int udpPort, int tcpPort, ServerLoop loop, Thread thread, UdpServer udp, TcpLobbyServer tcp) {
            this.udpPort = udpPort;
            this.tcpPort = tcpPort;
            this.loop = loop;
            this.thread = thread;
            this.udp = udp;
            this.tcp = tcp;
        }

        public int udpPort() { return udpPort; }
        /** Diagnostics for tests (loop counters, connections); never touch game state through these. */
        public ServerLoop loop() { return loop; }
        public UdpServer udp() { return udp; }
        public int tcpPort() { return tcpPort; }

        private SpectatorBridge spectators;

        /** Browser spectators on {@code port} (0 = any free port); returns the bound port. */
        public int startSpectatorBridge(Session session, int rounds, int port) throws IOException {
            spectators = new SpectatorBridge(port);
            SpectatorFeed feed = new SpectatorFeed(session, rounds, spectators);
            loop.setAfterTick(feed::afterTick);
            return spectators.port();
        }

        public void join() throws InterruptedException {
            thread.join();
        }

        public void stop() {
            loop.stop();
            if (dashboard != null) dashboard.close();
            if (spectators != null) spectators.close();
            try {
                thread.join(2000);
                tcp.close();
                udp.close();
            } catch (IOException | InterruptedException e) {
                Log.warn("server stop: %s", e);
            }
            Log.info("server stopped");
        }
    }

    public static void main(String[] args) throws Exception {
        ServerConfig config = ServerConfig.parse(withDefault(withDefault(args, "--replay-dir=", ServerConfig.DEFAULT_REPLAY_DIR),
                "--dashboard-port=", String.valueOf(ServerConfig.DEFAULT_DASHBOARD_PORT)));
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Log.toFile(Path.of(config.logDir(), "server-" + stamp + ".log"));
        if (config.bots() > 0) {
            Log.warn("--bots is not supported by the headless server; start them with :netclient:runBot");
        }
        ServerHandle handle = startInBackground(config);
        int spectatorPort = SpectatorBridge.portOption(args);
        if (spectatorPort >= 0) handle.startSpectatorBridge(handle.session, config.calendar().size(), spectatorPort);
        Runtime.getRuntime().addShutdownHook(new Thread(handle::stop, "shutdown"));
        handle.join();
    }

    /** args plus {@code prefix + value} unless an argument already starts with prefix. */
    static String[] withDefault(String[] args, String prefix, String value) {
        for (String a : args) if (a.startsWith(prefix)) return args;
        String[] out = java.util.Arrays.copyOf(args, args.length + 1);
        out[args.length] = prefix + value;
        return out;
    }

    public static ServerHandle startInBackground(ServerConfig config) throws IOException {
        Log.info("seed %d, conditioner %s, calendar %s, quali %d s", config.seed(), config.conditioner().name(), config.calendar(), config.qualiSeconds());
        UdpServer udp = new UdpServer(config.udpPort(), config.conditioner(), config.seed());
        NetOutbox outbox = new NetOutbox(udp);
        Session session = new Session(config, outbox, udp.port(),
                new SecureRandom(), new SplittableRandom(config.seed()));
        udp.setHandler(session);
        TcpLobbyServer tcp;
        try {
            tcp = new TcpLobbyServer(config.tcpPort(), session.lobbyEvents());
        } catch (IOException e) {
            udp.close();
            throw e;
        }
        outbox.setTcp(tcp);
        tcp.start();

        ServerLoop loop = new ServerLoop(udp, session);
        evogen.server.web.Dashboard dashboard = null;
        if (config.dashboardPort() > 0) {
            try {
                dashboard = new evogen.server.web.Dashboard(config.dashboardPort(), config);
                loop.setDashboard(dashboard);
            } catch (IOException e) {
                Log.warn("dashboard off: cannot bind %d (%s)", config.dashboardPort(), e.getMessage());
            }
        }
        Thread thread = new Thread(loop, "server-loop");
        thread.start();
        Log.info("UDP %d / TCP %d listening", udp.port(), tcp.port());
        ServerHandle handle = new ServerHandle(udp.port(), tcp.port(), loop, thread, udp, tcp);
        handle.dashboard = dashboard;
        handle.session = session;
        return handle;
    }
}
