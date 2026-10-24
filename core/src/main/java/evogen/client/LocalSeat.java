package evogen.client;

import java.util.ArrayDeque;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.NetEvent;

/**
 * The second driver on this machine (split-screen, E-PLAT-3): its own {@link ClientSession} and
 * {@link ClientModel}, so the server sees an ordinary second player and writes it its own snapshots.
 * The first driver's session decides which screen is shown; this seat only mirrors the first
 * driver's ready flag and hands its track messages to the right half of {@code GameScreen}.
 */
public final class LocalSeat {
    /** Track messages kept until the right-hand view exists (EV_TRACK must not be lost). */
    private static final int MAX_PENDING = 512;

    public final ClientModel model = new ClientModel();
    private final ClientSession session;
    private final String name;
    private final ArrayDeque<NetEvent.Message> pending = new ArrayDeque<>();
    private Boolean sentReady;
    private String failure;

    LocalSeat(String host, int tcpPort, String name, int avatarIdx) {
        this.name = name;
        session = new ClientSession();
        session.connect(host, tcpPort, name, avatarIdx, false, 0);
    }

    public ClientSession session() { return session; }
    public String name() { return name; }

    /** Set when the seat lost its connection; the owner drops it. */
    String failure() { return failure; }

    /** Render thread, once per frame. */
    void update(ClientModel primary) {
        for (NetEvent e; (e = session.pollEvent()) != null; ) {
            model.apply(e);
            switch (e) {
                case NetEvent.Rejected r -> failure = r.reason();
                case NetEvent.ConnectFailed f -> failure = f.reason();
                case NetEvent.Disconnected d -> failure = d.reason();
                case NetEvent.Message m -> onMessage(m);
                default -> { }
            }
        }
        mirrorReady(primary);
    }

    private void onMessage(NetEvent.Message m) {
        if (m.channel() == Connection.CH_SESSION) {
            if (m.type() == MsgType.PART_START) pending.clear();
            return;
        }
        if (pending.size() == MAX_PENDING) pending.poll();
        pending.add(m);
    }

    /** Next track message for the right-hand view, or null. */
    public NetEvent.Message pollTrackMessage() {
        return pending.poll();
    }

    private void mirrorReady(ClientModel primary) {
        if (!session.isJoined() || model.phase != ClientModel.Phase.LOBBY || !model.ready.containsKey(model.myId)) {
            sentReady = null;
            return;
        }
        Boolean want = primary.ready.get(primary.myId);
        boolean w = want != null && want;
        boolean have = Boolean.TRUE.equals(model.ready.get(model.myId));
        if (w != have && !Boolean.valueOf(w).equals(sentReady)) {
            sentReady = w;
            session.setReady(w);
        } else if (w == have) {
            sentReady = null;
        }
    }

    void close() {
        session.close();
    }
}
