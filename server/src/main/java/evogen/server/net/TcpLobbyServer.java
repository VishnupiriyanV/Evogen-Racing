package evogen.server.net;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.DataOutputStream;
import evogen.common.net.MsgType;
import evogen.common.net.RendezvousCodec;
import evogen.common.net.TcpFrames;
import evogen.common.util.Log;

public final class TcpLobbyServer implements AutoCloseable {
    private static final int RELAY_CONNECT_MS = 5000;
    private static final int RELAY_FRAME = 8;

    private final ServerSocket serverSocket;
    private final Queue<LobbyEvent> events;
    private final Map<Integer, LobbyHandler> handlers = new ConcurrentHashMap<>();
    private final AtomicInteger nextConnId = new AtomicInteger(1);
    private final Thread acceptThread;

    public TcpLobbyServer(int port, Queue<LobbyEvent> events) throws IOException {
        this.events = events;
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(dualStack(port));
        acceptThread = new Thread(this::acceptLoop, "tcp-accept");
        acceptThread.setDaemon(true);
    }

    /** E-NET-11: bind {@code ::} (dual-stack) when the host has IPv6, else 0.0.0.0. */
    private static InetSocketAddress dualStack(int port) {
        try {
            return new InetSocketAddress(InetAddress.getByName("::"), port);
        } catch (UnknownHostException e) {
            return new InetSocketAddress(port);
        }
    }

    public void start() {
        acceptThread.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                adopt(serverSocket.accept());
            } catch (IOException e) {
                if (!serverSocket.isClosed()) Log.warn("accept failed: %s", e.getMessage());
            }
        }
    }

    /** More open lobby connections than this are refused, so a flood of sockets cannot exhaust threads. */
    static final int MAX_CONNECTIONS = 64;

    private void adopt(Socket s) throws IOException {
        if (handlers.size() >= MAX_CONNECTIONS) {
            Log.warn("lobby full (%d connections): refusing %s", handlers.size(), s.getRemoteSocketAddress());
            s.close();
            return;
        }
        int id = nextConnId.getAndIncrement();
        LobbyHandler h = new LobbyHandler(s, id, events);
        handlers.put(id, h);
        Thread t = new Thread(() -> {
            h.run();
            handlers.remove(id);
        }, "lobby-" + id);
        t.setDaemon(true);
        t.start();
    }

    /**
     * E-NET-12: the joiner behind a NAT cannot reach our TCP port, so we dial out to the rendezvous
     * relay with the ticket; once it splices us to the joiner this socket is an ordinary lobby connection.
     */
    public void connectRelay(InetSocketAddress relay, long ticket) {
        Thread t = new Thread(() -> {
            try {
                Socket s = new Socket();
                s.setTcpNoDelay(true);
                s.connect(relay, RELAY_CONNECT_MS);
                java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(RELAY_FRAME);
                RendezvousCodec.encodeRelay(b, new RendezvousCodec.Relay(ticket, RendezvousCodec.ROLE_HOST));
                TcpFrames.write(new DataOutputStream(s.getOutputStream()), MsgType.RV_RELAY, b.array(), b.position());
                adopt(s);
            } catch (IOException e) {
                Log.warn("relay to %s failed: %s", relay, e.getMessage());
            }
        }, "lobby-relay");
        t.setDaemon(true);
        t.start();
    }

    public void send(int connId, int type, byte[] body, int len) {
        LobbyHandler h = handlers.get(connId);
        if (h != null) h.send(type, body, len);
    }

    public void close(int connId) {
        LobbyHandler h = handlers.get(connId);
        if (h != null) h.closeAfterFlush();
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (LobbyHandler h : handlers.values()) h.close();
    }
}
