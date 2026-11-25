package evogen.client.games.race;

import java.util.ArrayDeque;
import java.util.function.Consumer;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.netclient.NetEvent;

/**
 * Reliable race events (EV_TRACK above all) can overtake PART_START: they travel on another channel,
 * so a lost and resent PART_START lets them arrive first. They are held here until the race view
 * exists. Only CH_TURN is kept (early snapshots are stale and useless), the queue is bounded, and it
 * is emptied when the part or session ends so nothing leaks into the next part.
 */
public final class EarlyTrackMessages {
    /** Plenty for one part's worth of events; the oldest is dropped beyond this. */
    public static final int MAX_PENDING = 512;

    private final ArrayDeque<NetEvent.Message> pending = new ArrayDeque<>();

    /** Holds a message that arrived while no race view could take it. */
    public void offer(NetEvent.Message m) {
        if (m.channel() != Connection.CH_TURN) return;
        if (pending.size() == MAX_PENDING) pending.poll();
        pending.add(m);
    }

    /** The split-screen seat's own feed to its view: every channel, same bound (snapshots must reach the view once it exists). */
    public void offerAny(NetEvent.Message m) {
        if (pending.size() == MAX_PENDING) pending.poll();
        pending.add(m);
    }

    /** Called for every CH_SESSION message. PART_START deliberately does not clear: it is what the held events wait for. */
    public void onSessionMessage(int type) {
        if (type == MsgType.PART_END || type == MsgType.SESSION_END) pending.clear();
    }

    /** Hands over, in order, the held messages of this part (first body byte) and drops everything else. */
    public void drainFor(int partCode, Consumer<NetEvent.Message> sink) {
        for (NetEvent.Message m; (m = pending.poll()) != null; ) {
            if (m.body().length > 0 && (m.body()[0] & 0xFF) == partCode) sink.accept(m);
        }
    }

    /** The next held message, or null (the split-screen seat filters by part itself). */
    public NetEvent.Message poll() { return pending.poll(); }

    public int size() { return pending.size(); }
}
