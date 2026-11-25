package evogen.server.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import evogen.common.util.Log;

/**
 * Browser spectators (E-PLAT-4): a tiny HTTP server on its own port that serves the spectator page at
 * {@code /} and upgrades {@code /ws} to a WebSocket (RFC 6455, written by hand on {@link ServerSocket}).
 * The server loop thread only calls {@link #publishTrack} / {@link #publishState} with finished JSON;
 * a sender thread pushes the newest state to every browser, so a slow phone never stalls the 30 Hz loop.
 * Spectators are read-only: incoming frames other than ping/close are ignored.
 */
public final class SpectatorBridge implements AutoCloseable {
    public static final String OPTION = "--spectator-port";
    public static final int MAX_CLIENTS = 32;
    private static final int HANDSHAKE_TIMEOUT_MS = 5000;
    private static final int MAX_REQUEST_BYTES = 8192;
    /** "\r\n\r\n" as the last four bytes read. */
    private static final int END_OF_HEADERS = 0x0D0A0D0A;
    private static final String PAGE = "/spectator/index.html";

    private final ServerSocket server;
    private final List<Client> clients = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> track = new AtomicReference<>();
    private final AtomicReference<String> state = new AtomicReference<>();
    private volatile boolean running = true;
    private volatile long published;
    private final Thread acceptThread, senderThread;

    private static final class Client {
        final Socket socket;
        final OutputStream out;
        String sentTrack;

        Client(Socket socket, OutputStream out) {
            this.socket = socket;
            this.out = out;
        }

        synchronized void send(byte[] frame) throws IOException {
            out.write(frame);
            out.flush();
        }
    }

    public SpectatorBridge(int port) throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port));
        acceptThread = new Thread(this::acceptLoop, "spectator-accept");
        acceptThread.setDaemon(true);
        senderThread = new Thread(this::sendLoop, "spectator-send");
        senderThread.setDaemon(true);
        acceptThread.start();
        senderThread.start();
        Log.info("spectator page on http://<host>:%d/ (WebSocket /ws)", port());
    }

    /** {@code --spectator-port=N} in the server's arguments, or -1 when the bridge is off. */
    public static int portOption(String[] args) {
        for (String a : args) if (a.startsWith(OPTION + "=")) return Integer.parseInt(a.substring(OPTION.length() + 1));
        return -1;
    }

    public int port() { return server.getLocalPort(); }
    public int clientCount() { return clients.size(); }

    /** Server loop thread: the circuit outline, sent to each browser once per track. */
    public void publishTrack(String json) {
        track.set(json);
    }

    /** Server loop thread: the latest cars / timing; browsers only ever get the newest one. */
    public void publishState(String json) {
        state.set(json);
        published++;
        LockSupport.unpark(senderThread);
    }

    private void sendLoop() {
        long sent = 0;
        while (running) {
            LockSupport.park(this);
            if (published == sent) continue;
            sent = published;
            String t = track.get(), s = state.get();
            byte[] stateFrame = s == null ? null : WebSocketCodec.text(s);
            byte[] trackFrame = t == null ? null : WebSocketCodec.text(t);
            for (Client c : clients) {
                try {
                    if (t != null && !t.equals(c.sentTrack)) {
                        c.send(trackFrame);
                        c.sentTrack = t;
                    }
                    if (stateFrame != null) c.send(stateFrame);
                } catch (IOException e) {
                    drop(c);
                }
            }
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = server.accept();
                Thread t = new Thread(() -> handle(s), "spectator-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) Log.warn("spectator accept: %s", e.getMessage());
            }
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            InputStream in = new java.io.BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            Request req = readRequest(in);
            if (req == null) {
                respond(out, "400 Bad Request", "text/plain", "bad request".getBytes(StandardCharsets.US_ASCII));
                socket.close();
                return;
            }
            if (req.path.equals("/ws")) {
                upgrade(socket, in, out, req);
                return;
            }
            if (req.path.equals("/") || req.path.equals("/index.html")) {
                respond(out, "200 OK", "text/html; charset=utf-8", page());
            } else {
                respond(out, "404 Not Found", "text/plain", "not found".getBytes(StandardCharsets.US_ASCII));
            }
            socket.close();
        } catch (IOException e) {
            closeQuietly(socket);
        }
    }

    private void upgrade(Socket socket, InputStream in, OutputStream out, Request req) throws IOException {
        String key = req.headers.get("sec-websocket-key");
        boolean upgrade = req.headers.getOrDefault("upgrade", "").equalsIgnoreCase("websocket")
                && req.headers.getOrDefault("connection", "").toLowerCase(Locale.ROOT).contains("upgrade");
        if (key == null || !upgrade || !"13".equals(req.headers.get("sec-websocket-version"))) {
            respond(out, "400 Bad Request", "text/plain", "websocket upgrade required".getBytes(StandardCharsets.US_ASCII));
            socket.close();
            return;
        }
        String response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + WebSocketCodec.acceptKey(key) + "\r\n\r\n";
        Client c = null;
        synchronized (clients) { // check and add as one step so concurrent upgrades cannot overshoot MAX_CLIENTS
            if (clients.size() < MAX_CLIENTS) {
                // the handshake goes out before the client is listed, or a broadcast frame could overtake it
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                c = new Client(socket, out);
                clients.add(c);
            }
        }
        if (c == null) {
            respond(out, "503 Service Unavailable", "text/plain", "too many spectators".getBytes(StandardCharsets.US_ASCII));
            socket.close();
            return;
        }
        socket.setSoTimeout(0);
        Log.info("spectator joined from %s (%d watching)", socket.getRemoteSocketAddress(), clients.size());
        readFrames(c, in);
    }

    /** Spectators are read-only: answer ping and close, ignore everything else. */
    private void readFrames(Client c, InputStream in) {
        try {
            while (running) {
                WebSocketCodec.Frame f = WebSocketCodec.read(in);
                if (f.opcode() == WebSocketCodec.OP_CLOSE) {
                    c.send(WebSocketCodec.encode(WebSocketCodec.OP_CLOSE, f.payload().length >= 2
                            ? new byte[] {f.payload()[0], f.payload()[1]} : new byte[0]));
                    break;
                }
                if (f.opcode() == WebSocketCodec.OP_PING) c.send(WebSocketCodec.encode(WebSocketCodec.OP_PONG, f.payload()));
            }
        } catch (IOException e) {
            // browser went away
        }
        drop(c);
    }

    private void drop(Client c) {
        if (clients.remove(c)) Log.info("spectator left (%d watching)", clients.size());
        closeQuietly(c.socket);
    }

    private record Request(String path, Map<String, String> headers) {}

    private static Request readRequest(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int last4 = 0;
        try {
            while (last4 != END_OF_HEADERS) {
                int b = in.read();
                if (b < 0 || buf.size() >= MAX_REQUEST_BYTES) return null;
                buf.write(b);
                last4 = (last4 << 8) | b;
            }
        } catch (SocketTimeoutException e) {
            return null;
        }
        String[] lines = buf.toString(StandardCharsets.ISO_8859_1).split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length < 3 || !first[0].equals("GET")) return null;
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        String path = first[1];
        int q = path.indexOf('?');
        return new Request(q >= 0 ? path.substring(0, q) : path, headers);
    }

    private static byte[] page() throws IOException {
        try (InputStream in = SpectatorBridge.class.getResourceAsStream(PAGE)) {
            if (in == null) return "<!doctype html><title>Evogen spectator</title><p>spectator page missing from the build".getBytes(StandardCharsets.UTF_8);
            return in.readAllBytes();
        }
    }

    private static void respond(OutputStream out, String status, String type, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // already closed
        }
    }

    @Override
    public void close() {
        running = false;
        LockSupport.unpark(senderThread);
        try {
            server.close();
        } catch (IOException ignored) {
            // shutting down
        }
        for (Client c : clients) closeQuietly(c.socket);
        clients.clear();
    }
}
