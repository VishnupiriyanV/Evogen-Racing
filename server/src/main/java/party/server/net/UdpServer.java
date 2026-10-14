package party.server.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import party.common.game.GameConstants;
import party.common.net.Conditioner;
import party.common.net.ConditionerProfile;
import party.common.net.Connection;
import party.common.net.Header;
import party.common.net.MsgType;
import party.common.util.Log;

/**
 * The single UDP socket. Maps each client address to a seat and its Connection, and runs every
 * datagram through that peer's conditioners. Loop thread only.
 */
public final class UdpServer implements AutoCloseable {
    /** Implemented by Session. */
    public interface Handler {
        boolean acceptsToken(long token, int playerId);
        void onMessage(int playerId, int channel, int type, ByteBuffer body);
        void onPacketAcked(int playerId, int tag);
        void onTimeout(int playerId);
    }

    /** Where packets go in TCP transport mode: a TUNNEL frame on the player's lobby socket. */
    public interface TunnelSink { void send(int connId, byte[] data, int len); }

    private static final int RECEIVE_SIZE = 1500;
    // header + msgId, then token u32 and playerId u8
    private static final int JOIN_TOKEN_OFFSET = Header.SIZE + 2;
    private static final int JOIN_MIN_LENGTH = JOIN_TOKEN_OFFSET + 5;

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
    private final Peer[] peerBySeat = new Peer[GameConstants.MAX_PLAYERS];
    private final List<Peer> timedOut = new ArrayList<>();
    private ConditionerProfile profile;
    private TunnelSink tunnel;
    private long seed;
    private long lastNowNs;

    public long droppedUnknown;

    public UdpServer(int port, ConditionerProfile profile, long seed) throws IOException {
        this.profile = profile;
        this.seed = seed;
        channel = DatagramChannel.open();
        channel.bind(new InetSocketAddress(port));
        channel.configureBlocking(false);
        selector = Selector.open();
        channel.register(selector, SelectionKey.OP_READ);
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

    /** Blocks up to ms milliseconds or until a datagram arrives. */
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

    /** Reads every waiting datagram and feeds the due ones to their Connection. */
    public void receiveAll(long nowNs) throws IOException {
        lastNowNs = nowNs;
        while (true) {
            receiveBuf.clear();
            SocketAddress from = channel.receive(receiveBuf);
            if (from == null) break;
            receiveBuf.flip();
            int len = receiveBuf.remaining();
            receiveBuf.get(inScratch, 0, len);
            Peer peer = peers.get(from);
            if (peer == null) peer = admit((InetSocketAddress) from, len, nowNs);
            if (peer != null) peer.in.submit(inScratch, len, nowNs);
        }
        // iterate seats, not the map: a handler may drop a peer while we deliver
        for (int i = 0; i < peerBySeat.length; i++) {
            Peer peer = peerBySeat[i];
            if (peer != null) peer.in.pump(nowNs, (data, n) -> peer.connection.onPacket(ByteBuffer.wrap(data, 0, n), nowNs));
        }
    }

    /**
     * A new address only gets a Connection if its datagram is a JOIN_REQ with a valid token
     * (docs/03 §4). If the seat already had another address, that mapping is replaced.
     */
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
        drop(playerId);
        Peer peer = new Peer(from, playerId, nowNs);
        peers.put(from, peer);
        peerBySeat[playerId] = peer;
        Log.info("UDP peer %s bound to seat %d", from, playerId);
        return peer;
    }

    /** Lets every Connection send and pushes due packets out of the outbound conditioners. */
    public void pollAllOutgoing(long nowNs) throws IOException {
        lastNowNs = nowNs;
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

    /**
     * TCP mode: the same packets, inside TUNNEL frames, and the conditioners emulate what a lost
     * segment does to a byte stream (everything behind it waits).
     */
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

    /** Called with the loop's clock before a Connection may send outside pollAllOutgoing. */
    public void setNow(long nowNs) {
        lastNowNs = nowNs;
    }

    @Override
    public void close() throws IOException {
        selector.close();
        channel.close();
    }
}
