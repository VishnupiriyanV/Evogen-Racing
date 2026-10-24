package evogen.netclient;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import evogen.common.game.LobbyCodec;
import evogen.common.net.DiscoveryCodec;
import evogen.common.net.MsgType;
import evogen.common.net.Ports;
import evogen.common.util.Log;

/**
 * E-NET-13: finds Evogen servers on this network. One scan broadcasts DISCOVER to 255.255.255.255,
 * to every interface's broadcast address and to 127.0.0.1 (a server on this machine; loopback has no
 * broadcast), then collects ANNOUNCE replies for a second. {@link #start()} repeats that on its own
 * thread every few seconds; the render thread only reads {@link #games()}.
 */
public final class LanBrowser implements AutoCloseable {
    public static final long WINDOW_MS = 1000;
    public static final long PERIOD_MS = 3000;
    private static final int RECEIVE_POLL_MS = 50;
    private static final long NS_PER_MS = 1_000_000L;

    public record Game(String address, int tcpPort, int players, int maxPlayers, int phase, String hostName, int trackId) {
        /** What to type in the address box. */
        public String target() { return new JoinLink(address, tcpPort).link().substring(JoinLink.SCHEME.length()); }
    }

    private final int port;
    private volatile List<Game> games = List.of();
    private volatile boolean running;
    private Thread thread;

    public LanBrowser(int discoveryPort) {
        this.port = discoveryPort;
    }

    public LanBrowser() {
        this(Ports.DISCOVERY);
    }

    /** The servers seen by the last finished scan (empty until the first one ends). */
    public List<Game> games() { return games; }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(() -> {
            while (running) {
                long t0 = System.nanoTime();
                try {
                    games = scan(port, WINDOW_MS);
                } catch (IOException e) {
                    Log.warn("LAN scan failed: %s", e.getMessage());
                }
                long rest = PERIOD_MS * NS_PER_MS - (System.nanoTime() - t0);
                if (running && rest > 0) LockSupport.parkNanos(rest);
            }
        }, "lan-browser");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void close() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    /** One blocking scan; servers are de-duplicated by host name and TCP port, first reply wins. */
    public static List<Game> scan(int port, long windowMs) throws IOException {
        Map<String, Game> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(RECEIVE_POLL_MS);
            ByteBuffer out = ByteBuffer.allocate(DiscoveryCodec.MAX_DATAGRAM);
            DiscoveryCodec.encodeDiscover(out, new DiscoveryCodec.Discover(LobbyCodec.PROTO_VERSION));
            for (InetAddress target : targets()) {
                try {
                    socket.send(new DatagramPacket(out.array(), out.position(), new InetSocketAddress(target, port)));
                } catch (IOException e) {
                    // an interface that cannot broadcast (no route, permission): the others still work
                }
            }
            byte[] in = new byte[DiscoveryCodec.MAX_DATAGRAM];
            DatagramPacket packet = new DatagramPacket(in, in.length);
            long deadline = System.nanoTime() + windowMs * NS_PER_MS;
            while (System.nanoTime() < deadline) {
                try {
                    packet.setLength(in.length);
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                ByteBuffer b = ByteBuffer.wrap(in, 0, packet.getLength());
                try {
                    if (DiscoveryCodec.readType(b) != MsgType.ANNOUNCE) continue;
                    DiscoveryCodec.Announce a = DiscoveryCodec.decodeAnnounce(b);
                    String address = packet.getAddress().getHostAddress();
                    found.putIfAbsent(a.hostName() + ":" + a.tcpPort(),
                            new Game(address, a.tcpPort(), a.players(), a.maxPlayers(), a.phase(), a.hostName(), a.trackId()));
                } catch (BufferUnderflowException e) {
                    // truncated reply: ignore
                }
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(found.values()));
    }

    private static Set<InetAddress> targets() throws IOException {
        Set<InetAddress> t = new LinkedHashSet<>();
        t.add(InetAddress.getByName("127.0.0.1"));
        t.add(InetAddress.getByName("255.255.255.255"));
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback()) continue;
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (ia.getBroadcast() != null) t.add(ia.getBroadcast());
            }
        }
        return t;
    }
}
