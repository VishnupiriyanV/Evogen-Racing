package party.server;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;
import party.common.util.Log;
import party.server.games.MinigameRegistry;
import party.server.net.TcpLobbyServer;
import party.server.net.UdpServer;
import party.server.session.NetOutbox;
import party.server.session.ServerLoop;
import party.server.session.Session;

/** Headless server entry point. Also used in-process by the client's Host button. */
public final class ServerMain {
    private ServerMain() {}

    /** A running server. Ports are the real bound ones (useful when 0 was asked for). */
    public static final class ServerHandle {
        private final int udpPort;
        private final int tcpPort;
        private final ServerLoop loop;
        private final Thread thread;
        private final UdpServer udp;
        private final TcpLobbyServer tcp;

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

        public void join() throws InterruptedException {
            thread.join();
        }

        public void stop() {
            loop.stop();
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
        ServerConfig config = ServerConfig.parse(args);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Log.toFile(Path.of(config.logDir(), "server-" + stamp + ".log"));
        if (config.bots() > 0) {
            Log.warn("--bots is not supported by the headless server; start them with :netclient:runBot");
        }
        ServerHandle handle = startInBackground(config);
        Runtime.getRuntime().addShutdownHook(new Thread(handle::stop, "shutdown"));
        handle.join();
    }

    public static ServerHandle startInBackground(ServerConfig config) throws IOException {
        Log.info("seed %d, conditioner %s, playlist %s", config.seed(), config.conditioner().name(), config.playlist());
        UdpServer udp = new UdpServer(config.udpPort(), config.conditioner(), config.seed());
        NetOutbox outbox = new NetOutbox(udp);
        Session session = new Session(config, outbox, MinigameRegistry.standard(), udp.port(),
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
        return new ServerHandle(udp.port(), tcp.port(), loop, thread, udp, tcp);
    }
}
