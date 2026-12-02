package evogen.netclient;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.concurrent.ConcurrentLinkedQueue;
import evogen.common.game.LobbyCodec;
import evogen.common.game.SessionCodec;
import evogen.common.net.Conditioner;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.net.Header;
import evogen.common.net.MsgType;
import evogen.common.net.NatFilter;
import evogen.common.net.RendezvousCodec;
import evogen.common.net.PacketAuth;
import evogen.common.net.TcpFrames;
import evogen.common.util.Log;
import evogen.netclient.metrics.NetMetrics;
import evogen.netclient.metrics.NetSnapshot;

public final class ClientSession {
    public static final long CONNECT_TIMEOUT_NS = 5_000_000_000L;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final long CLOSE_PUMP_NS = 200_000_000L;
    private static final int SELECT_MS = 2;
    private static final int BUFFER_SIZE = 1500;
    private static final int FRAME_SCRATCH = 64;
    /** A server that keeps re-challenging with new cookies is broken; stop after this many. */
    private static final int MAX_CHALLENGES = 5;

    private final ConcurrentLinkedQueue<NetEvent> inbox = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Runnable> commands = new ConcurrentLinkedQueue<>();
    private final NetMetrics metrics = new NetMetrics();
    private final Conditioner condIn;
    private final Conditioner condOut;

    private Selector selector;
    private DatagramChannel udp;
    private volatile Connection connection;
    private final ByteBuffer receiveBuf = ByteBuffer.allocateDirect(BUFFER_SIZE);
    private final ByteBuffer sendBuf = ByteBuffer.allocateDirect(BUFFER_SIZE);
    private final byte[] scratch = new byte[BUFFER_SIZE];
    private final ByteBuffer inputBuf = ByteBuffer.allocate(Connection.MAX_PAYLOAD);
    private long now;
    private long connectStartNs;
    private long closeDeadlineNs;
    private LobbyCodec.Welcome welcome;
    private long cookieHi, cookieLo;
    private int challenges;

    private volatile Socket tcp;
    private volatile DataOutputStream tcpOut;
    private volatile boolean running;
    private volatile boolean joined;
    private volatile boolean closing;
    private volatile boolean tcpMode;
    private volatile int playerId = -1;
    private volatile long token;
    private volatile String host;

    public ClientSession(long seed) {
        condIn = new Conditioner(seed);
        condOut = new Conditioner(seed + 1);
    }

    public ClientSession() {
        this(System.nanoTime());
    }

    private boolean spectator;

    /** Joins as a spectator: no seat, no inputs, every car in the snapshots. */
    public void connectAsSpectator(String host, int tcpPort, String name, int avatarIdx, long prevToken) {
        spectator = true;
        connect(host, tcpPort, name, avatarIdx, false, prevToken);
    }

    public void connect(String host, int tcpPort, String name, int avatarIdx, boolean isBot, long prevToken) {
        if (running) throw new IllegalStateException("already connected");
        this.host = host;
        running = true;
        Thread net = new Thread(() -> netThread(host, tcpPort, name, avatarIdx, isBot, prevToken), "client-net");
        net.setDaemon(true);
        net.start();
    }

    public NetEvent pollEvent() { return inbox.poll(); }

    public void sendReliable(int channel, int type, byte[] body) {
        byte[] copy = body.clone();
        commands.add(() -> { if (connection != null) connection.sendReliable(channel, type, copy); });
    }

    public void sendInput(byte[] body) {
        byte[] copy = body.clone();
        commands.add(() -> {
            if (connection == null) return;
            inputBuf.clear();
            inputBuf.put(copy).flip();
            connection.sendUnreliable(MsgType.INPUT_CMD, inputBuf, -1, now);
        });
    }

    public void setReady(boolean ready) {
        commands.add(() -> sendLobby(MsgType.SET_READY, b -> LobbyCodec.encodeSetReady(b, ready)));
    }

    public void setAvatar(int avatarIdx) {
        commands.add(() -> sendLobby(MsgType.SET_AVATAR, b -> LobbyCodec.encodeSetAvatar(b, avatarIdx)));
    }

    /** Host only: the race length for this session (LobbyCodec.LENGTH_*); the server echoes it in LOBBY_STATE. */
    public void setLength(int length) {
        commands.add(() -> sendLobby(MsgType.SET_LENGTH, b -> LobbyCodec.encodeSetLength(b, length)));
    }

    /** Host only: the damage rule on or off; the server echoes it in LOBBY_STATE. */
    public void setDamage(boolean on) {
        commands.add(() -> sendLobby(MsgType.SET_DAMAGE, b -> LobbyCodec.encodeSetDamage(b, on)));
    }

    public void setTeam(int team) {
        commands.add(() -> sendLobby(MsgType.SET_TEAM, b -> LobbyCodec.encodeSetTeam(b, team)));
    }

    public void setPreset(ConditionerProfile p) {
        condIn.setProfile(p);
        condOut.setProfile(p);
        metrics.setPresetLabel(p.label());
    }

    public ConditionerProfile preset() { return condOut.profile(); }

    public void setTransportTcp(boolean on) {
        commands.add(() -> {
            tcpMode = on;
            condIn.setTcpEmulation(on);
            condOut.setTcpEmulation(on);
            metrics.setTcp(on);
            sendLobby(MsgType.SET_TRANSPORT, b -> LobbyCodec.encodeSetTransport(b, on ? LobbyCodec.TRANSPORT_TCP : LobbyCodec.TRANSPORT_UDP));
            Log.info("transport: %s", on ? "TCP" : "UDP");
        });
    }

    public boolean isTcpMode() { return tcpMode; }

    public NetSnapshot metrics() { return metrics.snapshot(); }
    /** {reliable messages queued, reliable messages delivered} on the current connection, or null (diagnostics). */
    public long[] reliableCounters() {
        Connection c = connection;
        return c == null ? null : new long[] {c.reliableQueued, c.reliableDelivered};
    }
    public int playerId() { return playerId; }
    public long token() { return token; }
    public String host() { return host; }
    public boolean isJoined() { return joined; }
    public boolean isRunning() { return running; }

    public void close() {
        if (!running) return;
        commands.add(this::beginClose);
    }

    public void abort() {
        running = false;
        if (selector != null) selector.wakeup();
    }

    private void netThread(String host, int tcpPort, String name, int avatarIdx, boolean isBot, long prevToken) {
        try {
            selector = Selector.open();
            connectStartNs = System.nanoTime();
            if (JoinLink.isOnlineHost(host)) {
                if (!punch(JoinLink.rendezvousHostOf(host), tcpPort, JoinLink.roomOf(host))) return;
            } else {
                openTcp(host, tcpPort);
            }
            sendLobby(MsgType.HELLO, b -> LobbyCodec.encodeHello(b,
                    new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, prevToken, name, avatarIdx, isBot, spectator)));
            loop();
        } catch (IOException e) {
            inbox.add(new NetEvent.ConnectFailed(describe(e)));
        } catch (IllegalArgumentException e) {
            inbox.add(new NetEvent.ConnectFailed(e.getMessage()));   // e.g. a mistyped online room code
        } finally {
            shutdown();
        }
    }

    // Online join: the game UDP socket is opened first, so the rendezvous sees (and the host
    // punches towards) the same NAT mapping that JOIN_REQ will use later.
    private static final long LOOKUP_EVERY_NS = 500_000_000L;
    private static final long LOOKUP_TIMEOUT_NS = 3_000_000_000L;
    private static final int RELAY_FRAME = 8;
    private volatile InetSocketAddress punchedHost;
    private volatile InetSocketAddress udpTarget;
    private volatile NatFilter nat;

    /** Test aid: drop datagrams from endpoints this client never sent to, as a home router would. */
    public void setNatEmulation(NatFilter filter) { nat = filter; }

    private boolean punch(String rvHost, int rvPort, long room) throws IOException {
        InetSocketAddress rv = new InetSocketAddress(rvHost, rvPort);
        udp = DatagramChannel.open();
        udp.configureBlocking(false);
        udp.bind(null);
        udp.register(selector, SelectionKey.OP_READ);
        ByteBuffer b = ByteBuffer.allocate(RendezvousCodec.MAX_DATAGRAM);
        long start = System.nanoTime(), lastLookup = start - LOOKUP_EVERY_NS;
        RendezvousCodec.Peer peer = null;
        while (peer == null && running) {
            long t = System.nanoTime();
            if (t - start > LOOKUP_TIMEOUT_NS) {
                inbox.add(new NetEvent.ConnectFailed("no answer from the rendezvous " + rv + " (UDP blocked?)"));
                return false;
            }
            if (t - lastLookup >= LOOKUP_EVERY_NS) {
                lastLookup = t;
                b.clear();
                RendezvousCodec.encodeLookup(b, new RendezvousCodec.Lookup(room));
                sendTo(b, rv);
            }
            selector.select(SELECT_MS);
            selector.selectedKeys().clear();
            for (SocketAddress from; ; ) {
                b.clear();
                if ((from = udp.receive(b)) == null) break;
                b.flip();
                NatFilter n = nat;
                if ((n != null && !n.allows(from)) || !from.equals(rv) || RendezvousCodec.readType(b) != MsgType.RV_PEER) continue;
                try {
                    RendezvousCodec.Peer p = RendezvousCodec.decodePeer(b);
                    if (p.role() == RendezvousCodec.ROLE_NOT_FOUND) {
                        inbox.add(new NetEvent.ConnectFailed("no online game " + RendezvousCodec.roomCode(room) + " (host gone or code mistyped)"));
                        return false;
                    }
                    if (p.role() == RendezvousCodec.ROLE_HOST) peer = p;
                } catch (BufferUnderflowException | IllegalArgumentException e) {
                    // malformed: keep waiting
                }
            }
        }
        if (peer == null) return false;
        punchedHost = peer.address();
        Log.info("rendezvous: host is at %s, punching", punchedHost);
        b.clear();
        RendezvousCodec.encodePunch(b);
        for (int i = 0; i < 3; i++) sendTo(b.duplicate(), punchedHost);
        openTcp(rvHost, rvPort);
        ByteBuffer relay = ByteBuffer.allocate(RELAY_FRAME);
        RendezvousCodec.encodeRelay(relay, new RendezvousCodec.Relay(peer.ticket(), RendezvousCodec.ROLE_JOINER));
        TcpFrames.write(tcpOut, MsgType.RV_RELAY, relay.array(), relay.position());
        return true;
    }

    private void sendTo(ByteBuffer b, InetSocketAddress to) throws IOException {
        b.flip();
        NatFilter n = nat;
        if (n != null) n.onSend(to);
        udp.send(b, to);
    }

    private void openTcp(String host, int port) throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        tcp = s;
        tcpOut = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
        Thread reader = new Thread(() -> tcpReader(in), "client-tcp");
        reader.setDaemon(true);
        reader.start();
    }

    private void loop() throws IOException {
        while (running) {
            selector.select(SELECT_MS);
            selector.selectedKeys().clear();
            now = System.nanoTime();
            receive();
            for (Runnable r; (r = commands.poll()) != null; ) r.run();
            if (connection != null) {
                connection.pollOutgoing(now);
                condOut.setRttHintNs(connection.rtt().srttUs() * 1000L);
                metrics.sample(connection, now);
                if (!closing && connection.isTimedOut(now)) {
                    inbox.add(new NetEvent.Disconnected("timeout"));
                    return;
                }
            }
            condOut.pump(now, this::sendRaw);
            if (!joined && !closing && now - connectStartNs > CONNECT_TIMEOUT_NS) {
                inbox.add(new NetEvent.ConnectFailed("no answer from the server within 5 s (UDP blocked?)"));
                return;
            }
            if (closing && (now >= closeDeadlineNs || connection == null
                    || connection.pendingReliable(Connection.CH_CONTROL) == 0)) {
                return;
            }
        }
    }

    private void receive() throws IOException {
        if (udp == null) return;
        while (true) {
            receiveBuf.clear();
            SocketAddress from = udp.receive(receiveBuf);
            if (from == null) break;
            NatFilter n = nat;
            if (n != null && !n.allows(from)) continue;
            receiveBuf.flip();
            int len = receiveBuf.remaining();
            receiveBuf.get(scratch, 0, len);
            condIn.submit(scratch, len, now);
        }
        condIn.pump(now, this::deliver);
    }

    private void deliver(byte[] data, int n) {
        if (RendezvousCodec.isPunch(data, n)) return;   // the host opening its NAT towards us
        if (n == Header.SIZE + SessionCodec.CHALLENGE_BYTES && (data[0] & 0xFF) == Header.PROTO
                && (data[2] & 0xFF) == MsgType.CHALLENGE && (data[3] & 0xFF) == Connection.CH_CONTROL) {
            onChallenge(ByteBuffer.wrap(data, Header.SIZE, SessionCodec.CHALLENGE_BYTES));
            return;
        }
        if (connection != null) connection.onPacket(ByteBuffer.wrap(data, 0, n), now);
    }

    /**
     * The server wants proof that we receive at this address. Start a fresh Connection whose
     * SEQs continue the old one's (so its stale JOIN_REQ copies look old to the server) and ask again
     * with the cookie. The same cookie twice (our retransmits crossing) is ignored.
     */
    private void onChallenge(ByteBuffer body) {
        SessionCodec.Challenge c = SessionCodec.decodeChallenge(body);
        if (joined || welcome == null || (c.cookieHi() == cookieHi && c.cookieLo() == cookieLo)) return;
        if (++challenges > MAX_CHALLENGES) return;
        cookieHi = c.cookieHi();
        cookieLo = c.cookieLo();
        int seq = connection == null ? 0 : connection.nextSeq();
        startJoin(seq);
    }

    private void sendRaw(byte[] data, int len) {
        if (tcpMode) {
            DataOutputStream out = tcpOut;
            if (out == null) return;
            try {
                TcpFrames.write(out, MsgType.TUNNEL, data, len);
            } catch (IOException e) {
                Log.warn("tunnel write failed: %s", e.getMessage());
            }
            return;
        }
        if (udp == null) return;
        sendBuf.clear();
        sendBuf.put(data, 0, len).flip();
        NatFilter n = nat;
        if (n != null && udpTarget != null) n.onSend(udpTarget);
        try {
            udp.write(sendBuf);
        } catch (IOException e) {
        }
    }

    private void openUdp(LobbyCodec.Welcome w) {
        try {
            if (punchedHost != null) {
                udpTarget = punchedHost;   // the host's public mapping, already punched
            } else {
                udp = DatagramChannel.open();
                udp.configureBlocking(false);
                udpTarget = new InetSocketAddress(host, w.udpPort());
                udp.register(selector, SelectionKey.OP_READ);
            }
            udp.connect(udpTarget);
            welcome = w;
            startJoin(0);
        } catch (IOException e) {
            inbox.add(new NetEvent.ConnectFailed("cannot open UDP: " + e.getMessage()));
            running = false;
        }
    }

    private void startJoin(int firstSeq) {
        LobbyCodec.Welcome w = welcome;
        connection = new Connection(packet -> {
            int len = packet.remaining();
            packet.get(scratch, 0, len);
            condOut.submit(scratch, len, now);
        }, new Connection.Listener() {
            @Override public void onMessage(int channel, int type, ByteBuffer body) { onUdpMessage(channel, type, body); }
        }, now);
        connection.startAtSeq(firstSeq);
        if (w.keyHi() != 0 || w.keyLo() != 0) connection.setAuth(new PacketAuth(PacketAuth.key(w.keyHi(), w.keyLo())));
        ByteBuffer b = ByteBuffer.allocate(SessionCodec.JOIN_REQ_BYTES);
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(w.token(), w.playerId(), cookieHi, cookieLo));
        connection.sendReliable(Connection.CH_CONTROL, MsgType.JOIN_REQ, b.array(), 0, b.position());
    }

    private void onUdpMessage(int channel, int type, ByteBuffer body) {
        try {
            if (channel == Connection.CH_CONTROL && type == MsgType.JOIN_ACK) {
                SessionCodec.JoinAck ack = SessionCodec.decodeJoinAck(body);
                joined = true;
                inbox.add(new NetEvent.Joined(ack.playerId(), ack.serverTick(), ack.tickHz()));
                return;
            }
            if (channel == Connection.CH_CONTROL && type == MsgType.DISCONNECT) {
                inbox.add(new NetEvent.Disconnected("server closed the connection (" + SessionCodec.decodeDisconnect(body) + ")"));
                running = false;
                return;
            }
            if (type == MsgType.SNAPSHOT && body.remaining() >= 5) {
                metrics.onSnapshotArrival(body.getInt(body.position() + 1), now);
            }
            byte[] copy = new byte[body.remaining()];
            body.get(copy);
            inbox.add(new NetEvent.Message(channel, type, copy));
        } catch (BufferUnderflowException e) {
            Log.warn("short %s message", MsgType.name(type));
        }
    }

    private void beginClose() {
        if (closing) return;
        closing = true;
        closeDeadlineNs = now + CLOSE_PUMP_NS;
        sendLobby(MsgType.BYE, b -> { });
        if (connection != null) {
            ByteBuffer b = ByteBuffer.allocate(1);
            SessionCodec.encodeDisconnect(b, SessionCodec.REASON_QUIT);
            connection.sendReliable(Connection.CH_CONTROL, MsgType.DISCONNECT, b.array(), 0, 1);
        }
    }

    private void shutdown() {
        running = false;
        joined = false;
        try {
            if (tcp != null) tcp.close();
            if (udp != null) udp.close();
            if (selector != null) selector.close();
        } catch (IOException ignored) {
        }
    }

    private interface Encoder { void encode(ByteBuffer b); }

    private void sendLobby(int type, Encoder enc) {
        DataOutputStream out = tcpOut;
        if (out == null) return;
        ByteBuffer b = ByteBuffer.allocate(FRAME_SCRATCH);
        enc.encode(b);
        try {
            TcpFrames.write(out, type, b.array(), b.position());
        } catch (IOException e) {
            Log.warn("lobby write failed: %s", e.getMessage());
        }
    }

    private void tcpReader(DataInputStream in) {
        try {
            while (running) {
                TcpFrames.Frame f = TcpFrames.read(in);
                ByteBuffer b = ByteBuffer.wrap(f.payload());
                switch (f.type()) {
                    case MsgType.WELCOME -> {
                        LobbyCodec.Welcome w = LobbyCodec.decodeWelcome(b);
                        playerId = w.playerId();
                        token = w.token();
                        inbox.add(new NetEvent.Welcome(w));
                        commands.add(() -> openUdp(w));
                    }
                    case MsgType.LOBBY_STATE -> inbox.add(new NetEvent.LobbyState(LobbyCodec.decodeLobbyState(b)));
                    case MsgType.TUNNEL -> {
                        byte[] packet = f.payload();
                        commands.add(() -> condIn.submit(packet, packet.length, now));
                    }
                    case MsgType.REJECT -> {
                        inbox.add(new NetEvent.Rejected(LobbyCodec.decodeReject(b)));
                        running = false;
                    }
                    default -> Log.warn("ignoring lobby frame %s", MsgType.name(f.type()));
                }
            }
        } catch (IOException | BufferUnderflowException e) {
            if (running && !closing && !joined) {
                inbox.add(new NetEvent.ConnectFailed("lobby connection lost: " + e.getMessage()));
                running = false;
            }
        }
    }

    private static String describe(IOException e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return "cannot reach the server: " + msg;
    }
}
