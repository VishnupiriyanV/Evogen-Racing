package evogen.server.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Queue;
import evogen.common.game.LobbyCodec;
import evogen.common.net.MsgType;
import evogen.common.net.TcpFrames;
import evogen.common.util.Log;

public final class LobbyHandler implements Runnable {
    private final Socket socket;
    private final int connId;
    private final Queue<LobbyEvent> events;
    private final DataInputStream in;
    private final DataOutputStream out;
    private volatile boolean closed;
    /** A connection that has not sent HELLO by then is dropped, so idle sockets cannot hold a thread forever. */
    static final int HANDSHAKE_TIMEOUT_MS = 10_000;

    public LobbyHandler(Socket socket, int connId, Queue<LobbyEvent> events) throws IOException {
        this.socket = socket;
        this.connId = connId;
        this.events = events;
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    public int connId() { return connId; }

    @Override
    public void run() {
        try {
            while (!closed) {
                TcpFrames.Frame f = TcpFrames.read(in);
                if (!handle(f)) break;
            }
        } catch (IOException e) {
            if (!closed) Log.info("lobby connection %d closed: %s", connId, e.getMessage());
        } finally {
            close();
            events.add(new LobbyEvent.Closed(connId));
        }
    }

    private boolean handle(TcpFrames.Frame f) {
        ByteBuffer b = ByteBuffer.wrap(f.payload());
        try {
            switch (f.type()) {
                case MsgType.HELLO -> {
                    events.add(new LobbyEvent.Hello(connId, LobbyCodec.decodeHello(b)));
                    socket.setSoTimeout(0); // joined: a lobby may sit quiet for as long as it likes
                }
                case MsgType.SET_READY -> events.add(new LobbyEvent.SetReady(connId, LobbyCodec.decodeSetReady(b)));
                case MsgType.SET_AVATAR -> events.add(new LobbyEvent.SetAvatar(connId, LobbyCodec.decodeSetAvatar(b)));
                case MsgType.SET_TEAM -> events.add(new LobbyEvent.SetTeam(connId, LobbyCodec.decodeSetTeam(b)));
                case MsgType.SET_TRANSPORT -> events.add(new LobbyEvent.SetTransport(connId, LobbyCodec.decodeSetTransport(b)));
                case MsgType.TUNNEL -> events.add(new LobbyEvent.Tunnel(connId, f.payload()));
                case MsgType.BYE -> { return false; }
                default -> Log.warn("lobby %d: ignoring frame %s", connId, MsgType.name(f.type()));
            }
        } catch (BufferUnderflowException e) {
            Log.warn("lobby %d: short %s frame", connId, MsgType.name(f.type()));
        } catch (IOException e) {
            Log.info("lobby %d: %s", connId, e.getMessage());
            return false;
        }
        return true;
    }

    public void send(int type, byte[] body, int len) {
        if (closed) return;
        try {
            TcpFrames.write(out, type, body, len);
        } catch (IOException e) {
            Log.info("lobby %d write failed: %s", connId, e.getMessage());
            close();
        }
    }

    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
