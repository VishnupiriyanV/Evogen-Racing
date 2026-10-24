package evogen.server.net;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.function.Supplier;
import evogen.common.game.LobbyCodec;
import evogen.common.net.DiscoveryCodec;
import evogen.common.net.MsgType;
import evogen.common.util.Log;

/**
 * E-NET-13: answers LAN DISCOVER broadcasts with an ANNOUNCE on its own small socket and thread (not
 * the game Connection). At most 10 replies per second, so a broadcast storm or a spoofed-source flood
 * cannot turn the server into an amplifier. Lobby facts come from a supplier the loop thread keeps
 * current; this thread never touches Session.
 */
public final class DiscoveryResponder implements AutoCloseable {
    public static final int MAX_REPLIES_PER_S = 10;
    private static final long NS_PER_S = 1_000_000_000L;
    private static final int POLL_MS = 500;
    private static final String FALLBACK_NAME = "Evogen server";

    private final DatagramSocket socket;
    private final Supplier<DiscoveryCodec.Announce> info;
    private final Thread thread;
    private volatile boolean running = true;
    private long windowStartNs = Long.MIN_VALUE / 2;
    private int repliesInWindow;

    public long replies, rateLimited, ignored;

    public DiscoveryResponder(int port, Supplier<DiscoveryCodec.Announce> info) throws IOException {
        this.info = info;
        socket = new DatagramSocket(null);
        socket.setReuseAddress(true);   // several servers on one machine all hear the broadcast
        socket.setBroadcast(true);
        socket.bind(new InetSocketAddress(port));
        socket.setSoTimeout(POLL_MS);
        thread = new Thread(this::run, "lan-discovery");
        thread.setDaemon(true);
    }

    public void start() {
        thread.start();
        Log.info("LAN discovery on UDP %d", port());
    }

    public int port() {
        return socket.getLocalPort();
    }

    /** The name other players see: this machine's host name. */
    public static String localName() {
        try {
            String n = InetAddress.getLocalHost().getHostName();
            return n == null || n.isBlank() ? FALLBACK_NAME : n;
        } catch (IOException e) {
            return FALLBACK_NAME;
        }
    }

    private void run() {
        byte[] in = new byte[DiscoveryCodec.MAX_DATAGRAM];
        ByteBuffer out = ByteBuffer.allocate(DiscoveryCodec.MAX_DATAGRAM);
        DatagramPacket packet = new DatagramPacket(in, in.length);
        while (running) {
            try {
                packet.setLength(in.length);
                socket.receive(packet);
                ByteBuffer b = ByteBuffer.wrap(in, 0, packet.getLength());
                if (DiscoveryCodec.readType(b) != MsgType.DISCOVER
                        || DiscoveryCodec.decodeDiscover(b).proto() != LobbyCodec.PROTO_VERSION) {
                    ignored++;
                    continue;
                }
                if (!allowReply(System.nanoTime())) {
                    rateLimited++;
                    continue;
                }
                out.clear();
                DiscoveryCodec.encodeAnnounce(out, info.get());
                socket.send(new DatagramPacket(out.array(), out.position(), packet.getSocketAddress()));
                replies++;
            } catch (SocketTimeoutException e) {
                // poll running
            } catch (BufferUnderflowException e) {
                ignored++;
            } catch (IOException e) {
                if (running) Log.warn("discovery: %s", e.getMessage());
            }
        }
    }

    private boolean allowReply(long nowNs) {
        if (nowNs - windowStartNs >= NS_PER_S) {
            windowStartNs = nowNs;
            repliesInWindow = 0;
        }
        return repliesInWindow++ < MAX_REPLIES_PER_S;
    }

    @Override
    public void close() {
        running = false;
        socket.close();
    }
}
