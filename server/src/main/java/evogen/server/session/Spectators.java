package evogen.server.session;

import java.util.HashMap;
import java.util.Map;
import evogen.common.game.GameConstants;

/**
 * The spectator list (E-GAME-11): up to {@link GameConstants#MAX_SPECTATORS} viewers with ids
 * 100..107. They never take a seat, never drive and never count for readiness or "nobody left".
 */
final class Spectators {
    static final class Viewer {
        final int id;
        boolean occupied;
        String name = "";
        long token;
        /** E-NET-8 session key (HMAC on every UDP packet), like a driver's. */
        long keyHi, keyLo;
        int connId = -1;
        boolean udpConnected;

        Viewer(int id) { this.id = id; }

        void clear() {
            occupied = false;
            name = "";
            token = 0;
            keyHi = 0;
            keyLo = 0;
            connId = -1;
            udpConnected = false;
        }
    }

    private final Viewer[] viewers = new Viewer[GameConstants.MAX_SPECTATORS];
    private final Map<Integer, Viewer> byConn = new HashMap<>();

    Spectators() {
        for (int i = 0; i < viewers.length; i++) viewers[i] = new Viewer(GameConstants.SPECTATOR_ID_BASE + i);
    }

    Viewer[] all() { return viewers; }

    Viewer byId(int id) {
        return GameConstants.isSpectatorId(id) ? viewers[id - GameConstants.SPECTATOR_ID_BASE] : null;
    }

    Viewer byConn(int connId) { return byConn.get(connId); }

    Viewer byToken(long token) {
        for (Viewer v : viewers) if (v.occupied && v.token == token) return v;
        return null;
    }

    /** A free spectator place bound to this TCP connection, or null when all eight are taken. */
    Viewer admit(int connId, String name, long token, long keyHi, long keyLo) {
        for (Viewer v : viewers) {
            if (v.occupied) continue;
            v.occupied = true;
            v.name = name;
            v.token = token;
            v.keyHi = keyHi;
            v.keyLo = keyLo;
            bind(v, connId);
            return v;
        }
        return null;
    }

    void bind(Viewer v, int connId) {
        if (v.connId >= 0) byConn.remove(v.connId);
        v.connId = connId;
        byConn.put(connId, v);
    }

    /** TCP closed: the viewer leaves for good (a spectator has nothing to keep). */
    Viewer closed(int connId) {
        Viewer v = byConn.remove(connId);
        if (v != null && v.connId == connId) v.clear();
        return v;
    }

    int count() {
        int n = 0;
        for (Viewer v : viewers) if (v.occupied) n++;
        return n;
    }
}
