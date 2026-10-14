package party.server.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Queue;
import party.common.game.LobbyCodec;
import party.common.net.MsgType;
import party.common.net.TcpFrames;
import party.common.util.Log;

/** One TCP lobby socket. Its thread reads frames and queues events; send() may be called from the loop. */
public final class LobbyHandler implements Runnable {
    private final Socket socket;
    private final int connId;
    private final Queue<LobbyEvent> events;
    private final DataInputStream in;
    private final DataOutputStream out;
    private volatile boolean closed;

    public LobbyHandler(Socket socket, int connId, Queue<LobbyEvent> events) throws IOException {
        this.socket = socket;
        this.connId = connId;
        this.events = events;
        socket.setTcpNoDelay(true);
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

    /** Returns false when the client said BYE. */
    private boolean handle(TcpFrames.Frame f) {
        ByteBuffer b = ByteBuffer.wrap(f.payload());
        try {
            switch (f.type()) {
                case MsgType.HELLO -> events.add(new LobbyEvent.Hello(connId, LobbyCodec.decodeHello(b)));
                case MsgType.SET_READY -> events.add(new LobbyEvent.SetReady(connId, LobbyCodec.decodeSetReady(b)));
                case MsgType.SET_AVATAR -> events.add(new LobbyEvent.SetAvatar(connId, LobbyCodec.decodeSetAvatar(b)));
                case MsgType.SET_TRANSPORT -> events.add(new LobbyEvent.SetTransport(connId, LobbyCodec.decodeSetTransport(b)));
                case MsgType.TUNNEL -> events.add(new LobbyEvent.Tunnel(connId, f.payload()));
                case MsgType.BYE -> { return false; }
                default -> Log.warn("lobby %d: ignoring frame %s", connId, MsgType.name(f.type()));
            }
        } catch (BufferUnderflowException e) {
            Log.warn("lobby %d: short %s frame", connId, MsgType.name(f.type()));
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
            // already gone
        }
    }
}
