package evogen.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;
import evogen.common.game.GameConstants;
import evogen.common.net.DiscoveryCodec;
import evogen.common.net.Ports;
import evogen.common.net.RendezvousCodec;
import evogen.common.util.Log;
import evogen.server.net.DiscoveryResponder;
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
        private DiscoveryResponder discovery;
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
        /** Test access to the UDP side (NAT emulation, public address). */
        public UdpServer udp() { return udp; }

        /**
         * E-NET-12: register this game as {@code room} with the rendezvous at {@code rv} (UDP and TCP,
         * same port) so joiners behind NATs can find it, punch, and reach the lobby through the relay.
         */
        public void enableRendezvous(InetSocketAddress rv, long room) {
            udp.enableRendezvous(rv, room, ticket -> tcp.connectRelay(rv, ticket));
            Log.info("online game: room %s via rendezvous %s (link evogen://online/%s@%s:%d)", RendezvousCodec.roomCode(room), rv,
                    RendezvousCodec.roomCode(room), rv.getHostString(), rv.getPort());
        }

        /** The LAN discovery port, or -1 when discovery is off. */
        public int discoveryPort() { return discovery == null ? -1 : discovery.port(); }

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
            if (discovery != null) discovery.close();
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
        for (String a : args) {
            if (a.equals(RENDEZVOUS_ONLY) || a.startsWith(RENDEZVOUS_ONLY + "=")) {
                String port = a.length() > RENDEZVOUS_ONLY.length() ? a.substring(RENDEZVOUS_ONLY.length() + 1) : String.valueOf(Ports.RENDEZVOUS);
                evogen.rendezvous.RendezvousMain.main(new String[] {"--port=" + port});
                return;
            }
        }
        int discoveryPort = Ports.DISCOVERY;
        String rendezvous = null;
        long room = -1;
        java.util.List<String> rest = new java.util.ArrayList<>();
        for (String a : args) {
            if (a.startsWith(DISCOVERY_OPTION)) discoveryPort = Integer.parseInt(a.substring(DISCOVERY_OPTION.length()));
            else if (a.startsWith(RENDEZVOUS_OPTION)) rendezvous = a.substring(RENDEZVOUS_OPTION.length());
            else if (a.startsWith(ROOM_OPTION)) room = RendezvousCodec.parseRoom(a.substring(ROOM_OPTION.length()));
            else rest.add(a);
        }
        ServerConfig config = ServerConfig.parse(withDefault(withDefault(rest.toArray(new String[0]), "--replay-dir=", ServerConfig.DEFAULT_REPLAY_DIR),
                "--dashboard-port=", String.valueOf(ServerConfig.DEFAULT_DASHBOARD_PORT)));
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Log.toFile(Path.of(config.logDir(), "server-" + stamp + ".log"));
        if (config.bots() > 0) {
            Log.warn("--bots is not supported by the headless server; start them with :netclient:runBot");
        }
        ServerHandle handle = startInBackground(config, discoveryPort);
        if (rendezvous != null) {
            int colon = rendezvous.lastIndexOf(':');
            boolean hasPort = colon > 0 && rendezvous.indexOf(':') == colon;
            String rvHost = hasPort ? rendezvous.substring(0, colon) : rendezvous;
            int rvPort = hasPort ? Integer.parseInt(rendezvous.substring(colon + 1)) : Ports.RENDEZVOUS;
            if (room < 0) room = new SecureRandom().nextInt() & 0xFFFFFFFFL;
            handle.enableRendezvous(new InetSocketAddress(rvHost, rvPort), room);
        }
        int spectatorPort = SpectatorBridge.portOption(args);
        if (spectatorPort >= 0) handle.startSpectatorBridge(handle.session, config.calendar().size(), spectatorPort);
        Runtime.getRuntime().addShutdownHook(new Thread(handle::stop, "shutdown"));
        handle.join();
    }

    /** {@code --discovery-port=N} (0 = ephemeral, -1 = off); kept out of ServerConfig on purpose. */
    public static final String DISCOVERY_OPTION = "--discovery-port=";
    /** E-NET-12: {@code --rendezvous=host[:47010]} and optional {@code --room=ABCDEFG} (else random). */
    public static final String RENDEZVOUS_OPTION = "--rendezvous=";
    public static final String ROOM_OPTION = "--room=";
    /** Run only the rendezvous helper (packaging/server/evogen-rendezvous.service). */
    public static final String RENDEZVOUS_ONLY = "--rendezvous-only";


    /** args plus {@code prefix + value} unless an argument already starts with prefix. */
    static String[] withDefault(String[] args, String prefix, String value) {
        for (String a : args) if (a.startsWith(prefix)) return args;
        String[] out = java.util.Arrays.copyOf(args, args.length + 1);
        out[args.length] = prefix + value;
        return out;
    }

    /** Tests run on port 0 and must not answer LAN scans on 47002; a real server (or a hosted game) does. */
    public static ServerHandle startInBackground(ServerConfig config) throws IOException {
        return startInBackground(config, config.udpPort() == 0 ? -1 : Ports.DISCOVERY);
    }

    public static ServerHandle startInBackground(ServerConfig config, int discoveryPort) throws IOException {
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
        if (discoveryPort >= 0) {
            String name = DiscoveryResponder.localName();
            int tcpPort = tcp.port();
            try {
                handle.discovery = new DiscoveryResponder(discoveryPort, () -> {
                    Session.LobbyInfo i = session.lobbyInfo();
                    return new DiscoveryCodec.Announce(tcpPort, i.players(), GameConstants.MAX_PLAYERS, i.phase(), name, i.trackId());
                });
                handle.discovery.start();
            } catch (IOException e) {
                Log.warn("LAN discovery off: cannot bind UDP %d (%s)", discoveryPort, e.getMessage());
            }
        }
        return handle;
    }
}
