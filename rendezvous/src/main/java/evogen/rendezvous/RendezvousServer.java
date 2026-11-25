package evogen.rendezvous;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import evogen.common.net.MsgType;
import evogen.common.net.RendezvousCodec;
import evogen.common.net.TcpFrames;
import evogen.common.util.Log;

/**
 * E-NET-12 rendezvous helper (RFC 5128 §3.3). Hosts REGISTER a room from their game UDP socket, so
 * the address we see is their NAT's public mapping. A joiner's LOOKUP (from its game UDP socket) gets
 * the host's public address and a ticket; the host at the same moment gets the joiner's public
 * address (the PUNCH notice). Both then send PUNCH datagrams to each other, which opens both NATs.
 * The TCP lobby cannot be punched as simply, so the joiner and the host each open an outbound TCP
 * connection here with the ticket and we splice them: lobby frames are relayed, game UDP is direct.
 */
public final class RendezvousServer implements AutoCloseable {
    public static final long ROOM_TTL_NS = 60_000_000_000L;
    public static final long TICKET_TTL_NS = 15_000_000_000L;
    /*
     * This runs as a public service, so everything an anonymous peer can make us hold is capped:
     *  - MAX_TICKETS: pending LOOKUP tickets (answered ROLE_NOT_FOUND when full, none created).
     *  - MAX_TCP_SOCKETS: accepted TCP sockets at once, each of which may own up to 3 threads.
     *  - expire() sweeps at most once per POLL_MS, not once per datagram.
     *  - A registered room keeps its host address until it expires; another address cannot take it over.
     */
    public static final int MAX_TICKETS = 4096;
    public static final int MAX_TCP_SOCKETS = 64;
    private static final int POLL_MS = 500;
    private static final int PIPE_BUFFER = 4096;

    private record Room(InetSocketAddress host, long seenNs) {}

    private final DatagramSocket udp;
    private final ServerSocket tcp;
    private final Map<Long, Room> rooms = new ConcurrentHashMap<>();
    private final Map<Long, Socket> waiting = new ConcurrentHashMap<>();
    private final Map<Long, Long> ticketBorn = new ConcurrentHashMap<>();
    private final Semaphore tcpPermits = new Semaphore(MAX_TCP_SOCKETS);
    /** Sockets that hold a permit; releasing is idempotent because removal from this set is. */
    private final Set<Socket> permitted = ConcurrentHashMap.newKeySet();
    /** Package-private so a test can reach the cap without sending thousands of datagrams. */
    volatile int maxTickets = MAX_TICKETS;
    private long lastExpireNs = Long.MIN_VALUE;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean running = true;

    public volatile long registers, lookups, relays, refused;

    /** Binds TCP and UDP on the same port number (0 = pick one that is free for both). */
    public RendezvousServer(int port) throws IOException {
        IOException last = null;
        ServerSocket boundTcp = null;
        DatagramSocket boundUdp = null;
        for (int attempt = 0; attempt < 5 && boundUdp == null; attempt++) {
            ServerSocket t = new ServerSocket();
            t.setReuseAddress(true);
            t.bind(new InetSocketAddress(port));
            try {
                boundUdp = new DatagramSocket(t.getLocalPort());
                boundUdp.setSoTimeout(POLL_MS);
                boundTcp = t;
            } catch (IOException e) {
                t.close();
                last = e;
                if (port != 0) break;
            }
        }
        if (boundUdp == null) throw last;
        tcp = boundTcp;
        udp = boundUdp;
    }

    public int port() { return udp.getLocalPort(); }

    public void start() {
        Thread u = new Thread(this::udpLoop, "rv-udp");
        u.setDaemon(true);
        u.start();
        Thread t = new Thread(this::acceptLoop, "rv-tcp");
        t.setDaemon(true);
        t.start();
        Log.info("rendezvous on UDP/TCP %d", port());
    }

    private void udpLoop() {
        byte[] in = new byte[RendezvousCodec.MAX_DATAGRAM];
        ByteBuffer out = ByteBuffer.allocate(RendezvousCodec.MAX_DATAGRAM);
        DatagramPacket p = new DatagramPacket(in, in.length);
        while (running) {
            try {
                p.setLength(in.length);
                udp.receive(p);
                long now = System.nanoTime();
                InetSocketAddress from = (InetSocketAddress) p.getSocketAddress();
                ByteBuffer b = ByteBuffer.wrap(in, 0, p.getLength());
                int type = RendezvousCodec.readType(b);
                if (type == MsgType.RV_REGISTER) {
                    long room = RendezvousCodec.decodeRegister(b).room();
                    Room held = rooms.get(room);
                    if (held != null && now - held.seenNs <= ROOM_TTL_NS && !held.host.equals(from)) {
                        refused++; // someone else owns this room until it expires
                        continue;
                    }
                    rooms.put(room, new Room(from, now));
                    registers++;
                    send(out, new RendezvousCodec.Peer(RendezvousCodec.ROLE_SELF, 0, from), from);
                } else if (type == MsgType.RV_LOOKUP) {
                    lookups++;
                    Room r = rooms.get(RendezvousCodec.decodeLookup(b).room());
                    if (r == null || now - r.seenNs > ROOM_TTL_NS) {
                        send(out, new RendezvousCodec.Peer(RendezvousCodec.ROLE_NOT_FOUND, 0, null), from);
                        continue;
                    }
                    if (ticketBorn.size() >= maxTickets) {
                        refused++;
                        send(out, new RendezvousCodec.Peer(RendezvousCodec.ROLE_NOT_FOUND, 0, null), from);
                        continue;
                    }
                    long ticket = (random.nextInt() & 0xFFFFFFFFL) | 1;
                    ticketBorn.put(ticket, now);
                    send(out, new RendezvousCodec.Peer(RendezvousCodec.ROLE_HOST, ticket, r.host), from);
                    send(out, new RendezvousCodec.Peer(RendezvousCodec.ROLE_JOINER, ticket, from), r.host);
                }
                expire(now);
            } catch (SocketTimeoutException e) {
                expire(System.nanoTime());
            } catch (BufferUnderflowException | IllegalArgumentException e) {
                // malformed datagram: ignore
            } catch (IOException e) {
                if (running) Log.warn("rendezvous udp: %s", e.getMessage());
            }
        }
    }

    private void send(ByteBuffer out, RendezvousCodec.Peer m, InetSocketAddress to) throws IOException {
        out.clear();
        RendezvousCodec.encodePeer(out, m);
        udp.send(new DatagramPacket(out.array(), out.position(), to));
    }

    private void expire(long now) {
        if (lastExpireNs != Long.MIN_VALUE && now - lastExpireNs < POLL_MS * 1_000_000L) return;
        lastExpireNs = now;
        rooms.values().removeIf(r -> now - r.seenNs > ROOM_TTL_NS);
        for (Iterator<Map.Entry<Long, Long>> it = ticketBorn.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Long> e = it.next();
            if (now - e.getValue() <= TICKET_TTL_NS) continue;
            it.remove();
            Socket s = waiting.remove(e.getKey());
            if (s != null) closeQuietly(s);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = tcp.accept();
                if (!tcpPermits.tryAcquire()) {
                    refused++;
                    s.close();
                    continue;
                }
                permitted.add(s);
                Thread t = new Thread(() -> pair(s), "rv-pair");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) Log.warn("rendezvous accept: %s", e.getMessage());
            }
        }
    }

    /** Reads the RELAY frame (unbuffered, so no lobby bytes are swallowed) and splices with the other half. */
    private void pair(Socket s) {
        try {
            s.setTcpNoDelay(true);
            s.setSoTimeout((int) (TICKET_TTL_NS / 1_000_000L));
            TcpFrames.Frame f = TcpFrames.read(new DataInputStream(s.getInputStream()));
            s.setSoTimeout(0);
            if (f.type() != MsgType.RV_RELAY) { closeQuietly(s); return; }
            long ticket = RendezvousCodec.decodeRelay(ByteBuffer.wrap(f.payload())).ticket();
            if (!ticketBorn.containsKey(ticket)) { closeQuietly(s); return; }
            Socket other;
            synchronized (waiting) {
                other = waiting.remove(ticket);
                if (other == null) { waiting.put(ticket, s); return; }
            }
            ticketBorn.remove(ticket);
            relays++;
            pipe(s, other);
            pipe(other, s);
        } catch (IOException | BufferUnderflowException e) {
            closeQuietly(s);
        }
    }

    private void pipe(Socket from, Socket to) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[PIPE_BUFFER];
            try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
                for (int n; (n = in.read(buf)) >= 0; ) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (IOException ignored) {
                // either side closed
            } finally {
                closeQuietly(from);
                closeQuietly(to);
            }
        }, "rv-pipe");
        t.setDaemon(true);
        t.start();
    }

    private void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
        }
        if (permitted.remove(s)) tcpPermits.release();
    }

    @Override
    public void close() throws IOException {
        running = false;
        udp.close();
        tcp.close();
        for (Socket s : waiting.values()) closeQuietly(s);
    }
}
