package evogen.server.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import evogen.common.net.Conditioner;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.common.net.NatFilter;
import evogen.common.net.RendezvousCodec;
import evogen.common.net.PacketAuth;
import evogen.common.util.Log;

public final class UdpServer implements AutoCloseable {
    public interface Handler {
        boolean acceptsToken(long token, int playerId);
        void onMessage(int playerId, int channel, int type, ByteBuffer body);
        void onPacketAcked(int playerId, int tag);
        void onTimeout(int playerId);
        /** E-NET-8: the seat's 16-byte session key, or null to run that seat without packet tags. */
        default byte[] sessionKey(int playerId) { return null; }
    }

    public interface TunnelSink { void send(int connId, byte[] data, int len); }

    private static final int RECEIVE_SIZE = 1500;
    private static final int JOIN_TOKEN_OFFSET = Header.SIZE + 2;
    private static final int JOIN_COOKIE_OFFSET = JOIN_TOKEN_OFFSET + 5;
    private static final int JOIN_MIN_LENGTH = JOIN_COOKIE_OFFSET + PacketAuth.COOKIE_BYTES;
    private static final int SECRET_BYTES = 32;
    private static final int NO_ACK = 0xFFFF;

    private final class Peer {
        final InetSocketAddress address;
        final int playerId;
        final Conditioner in;
        final Conditioner out;
        final Connection connection;
        boolean tcp;
        int tunnelConnId = -1;

        Peer(InetSocketAddress address, int playerId, long nowNs) {
            this.address = address;
            this.playerId = playerId;
            this.in = new Conditioner(seed++);
            this.out = new Conditioner(seed++);
            in.setProfile(profile);
            out.setProfile(profile);
            this.connection = new Connection(this::queueOut, new Connection.Listener() {
                @Override public void onMessage(int channel, int type, ByteBuffer body) {
                    handler.onMessage(playerId, channel, type, body);
                }
                @Override public void onPacketAcked(int seq, int tag) {
                    handler.onPacketAcked(playerId, tag);
                }
            }, nowNs);
        }

        private void queueOut(ByteBuffer packet) {
            int len = packet.remaining();
            packet.get(outScratch, 0, len);
            out.submit(outScratch, len, lastNowNs);
        }
    }

    private final DatagramChannel channel;
    private final Selector selector;
    private Handler handler;
    private final ByteBuffer receiveBuf = ByteBuffer.allocateDirect(RECEIVE_SIZE);
    private final ByteBuffer sendBuf = ByteBuffer.allocateDirect(RECEIVE_SIZE);
    private final byte[] inScratch = new byte[RECEIVE_SIZE];
    private final byte[] outScratch = new byte[RECEIVE_SIZE];
    private final Map<SocketAddress, Peer> peers = new HashMap<>();
    /** Indexed by player id: seats 0..15 and spectators 100..107 (ids are u8 on the wire). */
    private static final int PEER_IDS = 256;
    private final Peer[] peerBySeat = new Peer[PEER_IDS];
    private final List<Peer> timedOut = new ArrayList<>();
    private ConditionerProfile profile;
    private TunnelSink tunnel;
    private long seed;
    private long lastNowNs;

    private final PacketAuth.Cookies cookies;
    private final byte[] challengeScratch = new byte[Header.SIZE + PacketAuth.COOKIE_BYTES];

    public long droppedUnknown, challengesSent, authFailures;

    // E-NET-12: hole punching through a rendezvous helper; all set once before or by the loop thread
    public static final long REGISTER_EVERY_NS = 20_000_000_000L;
    public static final int PUNCHES = 3;
    private volatile InetSocketAddress rendezvous;
    private volatile long room;
    private volatile java.util.function.LongConsumer onPunchTicket;
    private volatile InetSocketAddress publicAddress;
    private volatile NatFilter nat;
    private long lastRegisterNs = Long.MIN_VALUE / 2;
    private final ByteBuffer rvBuf = ByteBuffer.allocate(RendezvousCodec.MAX_DATAGRAM);
    public long punchesSent;

    public UdpServer(int port, ConditionerProfile profile, long seed) throws IOException {
        this.profile = profile;
        this.seed = seed;
        byte[] secret = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(secret);
        cookies = new PacketAuth.Cookies(secret);
        channel = openDualStack();
        channel.bind(new InetSocketAddress(port));
        channel.configureBlocking(false);
        selector = Selector.open();
        channel.register(selector, SelectionKey.OP_READ);
    }

    /**
     * E-NET-11: an INET6 socket bound to the wildcard is dual-stack ({@code ::}, IPv4 arrives as
     * mapped addresses); a host without IPv6 falls back to plain IPv4.
     */
    private static DatagramChannel openDualStack() throws IOException {
        try {
            return DatagramChannel.open(StandardProtocolFamily.INET6);
        } catch (UnsupportedOperationException | IOException e) {
            Log.warn("no IPv6 (%s), UDP is IPv4 only", e.getMessage());
            return DatagramChannel.open(StandardProtocolFamily.INET);
        }
    }

    public void setHandler(Handler handler) {
        this.handler = handler;
    }

    public int port() {
        try {
            return ((InetSocketAddress) channel.getLocalAddress()).getPort();
        } catch (IOException e) {
            return -1;
        }
    }

    public void select(long ms) throws IOException {
        selector.select(ms);
        selector.selectedKeys().clear();
    }

    public boolean hasPending() throws IOException {
        int ready = selector.selectNow();
        selector.selectedKeys().clear();
        return ready > 0;
    }

    public void wakeup() {
        selector.wakeup();
    }

    public void receiveAll(long nowNs) throws IOException {
        lastNowNs = nowNs;
        while (true) {
            receiveBuf.clear();
            SocketAddress from = channel.receive(receiveBuf);
            if (from == null) break;
            receiveBuf.flip();
            int len = receiveBuf.remaining();
            receiveBuf.get(inScratch, 0, len);
            NatFilter n = nat;
            if (n != null && !n.allows(from)) continue;
            if (rendezvous != null && from.equals(rendezvous)) {
                onRendezvous(len);
                continue;
            }
            Peer peer = peers.get(from);
            if (peer == null) peer = admit((InetSocketAddress) from, len, nowNs);
            if (peer != null) peer.in.submit(inScratch, len, nowNs);
        }
        for (int i = 0; i < peerBySeat.length; i++) {
            Peer peer = peerBySeat[i];
            if (peer != null) peer.in.pump(nowNs, (data, n) -> peer.connection.onPacket(ByteBuffer.wrap(data, 0, n), nowNs));
        }
    }

    private Peer admit(InetSocketAddress from, int len, long nowNs) {
        ByteBuffer b = ByteBuffer.wrap(inScratch, 0, len);
        boolean isJoin = len >= JOIN_MIN_LENGTH
                && (b.get(0) & 0xFF) == Header.PROTO
                && (b.get(2) & 0xFF) == MsgType.JOIN_REQ
                && (b.get(3) & 0xFF) == Connection.CH_CONTROL;
        if (!isJoin) {
            droppedUnknown++;
            return null;
        }
        long token = b.getInt(JOIN_TOKEN_OFFSET) & 0xFFFFFFFFL;
        int playerId = b.get(JOIN_TOKEN_OFFSET + 4) & 0xFF;
        if (!handler.acceptsToken(token, playerId)) {
            droppedUnknown++;
            return null;
        }
        byte[] key = handler.sessionKey(playerId);
        PacketAuth auth = key == null ? null : new PacketAuth(key);
        if (auth != null && ((b.get(1) & Header.F_AUTH) == 0 || !auth.verify(b, 0, len))) {
            authFailures++;
            return null;
        }
        byte[] ip = from.getAddress().getAddress();
        if (!cookies.check(ip, from.getPort(), token, nowNs, inScratch, JOIN_COOKIE_OFFSET)) {
            sendChallenge(from, ip, token, nowNs);
            return null;
        }
        drop(playerId);
        Peer peer = new Peer(from, playerId, nowNs);
        peer.connection.setAuth(auth);
        peers.put(from, peer);
        peerBySeat[playerId] = peer;
        Log.info("UDP peer %s bound to seat %d", from, playerId);
        return peer;
    }

    /**
     * Stateless reply to a JOIN_REQ without a valid cookie: the server keeps nothing, so a spoofed or
     * replayed JOIN_REQ costs it one HMAC and one 28-byte datagram (smaller than the request: no amplification).
     */
    private void sendChallenge(InetSocketAddress to, byte[] ip, long token, long nowNs) {
        ByteBuffer c = ByteBuffer.wrap(challengeScratch);
        c.put((byte) Header.PROTO).put((byte) 0).put((byte) MsgType.CHALLENGE).put((byte) Connection.CH_CONTROL)
                .putShort((short) 0).putShort((short) NO_ACK).putInt(0);
        cookies.cookie(ip, to.getPort(), token, nowNs, challengeScratch, Header.SIZE);
        sendRaw(to, challengeScratch, challengeScratch.length);
        challengesSent++;
    }

    /**
     * E-NET-12: register {@code room} with the rendezvous from this game socket (so it sees our NAT's
     * public mapping) and keep it registered; on each PUNCH notice send PUNCHES datagrams towards the
     * joiner and hand the ticket to {@code onPunchTicket} (the lobby relay).
     */
    public void enableRendezvous(InetSocketAddress rv, long room, java.util.function.LongConsumer onPunchTicket) {
        this.room = room;
        this.onPunchTicket = onPunchTicket;
        this.rendezvous = rv;
        selector.wakeup();
    }

    public InetSocketAddress publicAddress() { return publicAddress; }

    /** Test aid: behave like a port-restricted cone NAT (drop datagrams from endpoints we never sent to). */
    public void setNatEmulation(NatFilter filter) { nat = filter; }

    private void onRendezvous(int len) {
        ByteBuffer b = ByteBuffer.wrap(inScratch, 0, len);
        try {
            if (RendezvousCodec.readType(b) != MsgType.RV_PEER) return;
            RendezvousCodec.Peer p = RendezvousCodec.decodePeer(b);
            if (p.role() == RendezvousCodec.ROLE_SELF) {
                if (publicAddress == null) Log.info("rendezvous: registered room %s, public address %s", RendezvousCodec.roomCode(room), p.address());
                publicAddress = p.address();
            } else if (p.role() == RendezvousCodec.ROLE_JOINER) {
                Log.info("rendezvous: punching towards %s", p.address());
                rvBuf.clear();
                RendezvousCodec.encodePunch(rvBuf);
                for (int i = 0; i < PUNCHES; i++) sendRaw(p.address(), rvBuf.array(), rvBuf.position());
                punchesSent += PUNCHES;
                java.util.function.LongConsumer c = onPunchTicket;
                if (c != null) c.accept(p.ticket());
            }
        } catch (java.nio.BufferUnderflowException | IllegalArgumentException e) {
            droppedUnknown++;
        }
    }

    private void registerIfDue(long nowNs) {
        InetSocketAddress rv = rendezvous;
        if (rv == null || nowNs - lastRegisterNs < REGISTER_EVERY_NS) return;
        lastRegisterNs = nowNs;
        rvBuf.clear();
        RendezvousCodec.encodeRegister(rvBuf, new RendezvousCodec.Register(room));
        sendRaw(rv, rvBuf.array(), rvBuf.position());
    }

    public void pollAllOutgoing(long nowNs) throws IOException {
        lastNowNs = nowNs;
        registerIfDue(nowNs);
        for (int i = 0; i < peerBySeat.length; i++) {
            Peer peer = peerBySeat[i];
            if (peer == null) continue;
            peer.connection.pollOutgoing(nowNs);
            peer.out.setRttHintNs(peer.connection.rtt().srttUs() * 1000L);
            peer.out.pump(nowNs, (data, n) -> {
                if (peer.tcp && tunnel != null) tunnel.send(peer.tunnelConnId, data, n);
                else sendRaw(peer.address, data, n);
            });
        }
    }

    private void sendRaw(InetSocketAddress to, byte[] data, int len) {
        NatFilter n = nat;
        if (n != null) n.onSend(to);
        sendBuf.clear();
        sendBuf.put(data, 0, len);
        sendBuf.flip();
        try {
            channel.send(sendBuf, to);
        } catch (IOException e) {
            Log.warn("send to %s failed: %s", to, e.getMessage());
        }
    }

    public void checkTimeouts(long nowNs) {
        timedOut.clear();
        for (Peer peer : peerBySeat) {
            if (peer != null && peer.connection.isTimedOut(nowNs)) timedOut.add(peer);
        }
        for (Peer peer : timedOut) {
            drop(peer.playerId);
            handler.onTimeout(peer.playerId);
        }
    }

    public void drop(int playerId) {
        Peer old = peerBySeat[playerId];
        if (old == null) return;
        peers.remove(old.address);
        peerBySeat[playerId] = null;
    }

    public void setTunnelSink(TunnelSink sink) {
        tunnel = sink;
    }

    public void setTransport(int playerId, int connId, boolean tcp) {
        Peer p = peerBySeat[playerId];
        if (p == null) return;
        p.tcp = tcp;
        p.tunnelConnId = connId;
        p.in.setTcpEmulation(tcp);
        p.out.setTcpEmulation(tcp);
        Log.info("seat %d transport: %s", playerId, tcp ? "TCP" : "UDP");
    }

    public void tunnelIn(int playerId, byte[] packet, long nowNs) {
        Peer p = peerBySeat[playerId];
        if (p != null) p.in.submit(packet, packet.length, nowNs);
    }

    /** The address a seat's UDP is bound to, or null. */
    public InetSocketAddress address(int playerId) {
        Peer p = peerBySeat[playerId];
        return p == null ? null : p.address;
    }

    public Connection connection(int playerId) {
        Peer p = peerBySeat[playerId];
        return p == null ? null : p.connection;
    }

    public void setProfile(ConditionerProfile p) {
        profile = p;
        for (Peer peer : peerBySeat) {
            if (peer == null) continue;
            peer.in.setProfile(p);
            peer.out.setProfile(p);
        }
    }

    public void setNow(long nowNs) {
        lastNowNs = nowNs;
    }

    @Override
    public void close() throws IOException {
        selector.close();
        channel.close();
    }
}
