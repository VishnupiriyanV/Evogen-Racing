package evogen.server.net;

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
import evogen.common.net.Conditioner;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.common.util.Log;

public final class UdpServer implements AutoCloseable {
    public interface Handler {
        boolean acceptsToken(long token, int playerId);
        void onMessage(int playerId, int channel, int type, ByteBuffer body);
        void onPacketAcked(int playerId, int tag);
        void onTimeout(int playerId);
    }

    public interface TunnelSink { void send(int connId, byte[] data, int len); }

    private static final int RECEIVE_SIZE = 1500;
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
    /** Indexed by player id: seats 0..15 and spectators 100..107 (ids are u8 on the wire). */
    private static final int PEER_IDS = 256;
    private final Peer[] peerBySeat = new Peer[PEER_IDS];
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
        drop(playerId);
        Peer peer = new Peer(from, playerId, nowNs);
        peers.put(from, peer);
        peerBySeat[playerId] = peer;
        Log.info("UDP peer %s bound to seat %d", from, playerId);
        return peer;
    }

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

    public void setNow(long nowNs) {
        lastNowNs = nowNs;
    }

    @Override
    public void close() throws IOException {
        selector.close();
        channel.close();
    }
}
