package evogen.server;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;
import evogen.common.game.GameConstants;
import evogen.common.net.DiscoveryCodec;
import evogen.common.net.Ports;
import evogen.common.util.Log;
import evogen.server.net.DiscoveryResponder;
import evogen.server.net.TcpLobbyServer;
import evogen.server.net.UdpServer;
import evogen.server.session.NetOutbox;
import evogen.server.session.ServerLoop;
import evogen.server.session.Session;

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

        ServerHandle(int udpPort, int tcpPort, ServerLoop loop, Thread thread, UdpServer udp, TcpLobbyServer tcp) {
            this.udpPort = udpPort;
            this.tcpPort = tcpPort;
            this.loop = loop;
            this.thread = thread;
            this.udp = udp;
            this.tcp = tcp;
        }

        public int udpPort() { return udpPort; }
        public int tcpPort() { return tcpPort; }
        /** The LAN discovery port, or -1 when discovery is off. */
        public int discoveryPort() { return discovery == null ? -1 : discovery.port(); }

        public void join() throws InterruptedException {
            thread.join();
        }

        public void stop() {
            loop.stop();
            if (discovery != null) discovery.close();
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
        int discoveryPort = Ports.DISCOVERY;
        java.util.List<String> rest = new java.util.ArrayList<>();
        for (String a : args) {
            if (a.startsWith(DISCOVERY_OPTION)) discoveryPort = Integer.parseInt(a.substring(DISCOVERY_OPTION.length()));
            else rest.add(a);
        }
        ServerConfig config = ServerConfig.parse(rest.toArray(new String[0]));
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Log.toFile(Path.of(config.logDir(), "server-" + stamp + ".log"));
        if (config.bots() > 0) {
            Log.warn("--bots is not supported by the headless server; start them with :netclient:runBot");
        }
        ServerHandle handle = startInBackground(config, discoveryPort);
        Runtime.getRuntime().addShutdownHook(new Thread(handle::stop, "shutdown"));
        handle.join();
    }

    /** {@code --discovery-port=N} (0 = ephemeral, -1 = off); kept out of ServerConfig on purpose. */
    public static final String DISCOVERY_OPTION = "--discovery-port=";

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
        Thread thread = new Thread(loop, "server-loop");
        thread.start();
        Log.info("UDP %d / TCP %d listening", udp.port(), tcp.port());
        ServerHandle handle = new ServerHandle(udp.port(), tcp.port(), loop, thread, udp, tcp);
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
