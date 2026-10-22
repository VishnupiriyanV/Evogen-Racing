package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * One end of a reliable-UDP conversation with ONE remote peer. Transport-agnostic:
 * it never touches a socket. Bytes go out through a {@link PacketSink}; bytes come in via
 * {@link #onPacket}. That is why it can be unit-tested with a fake lossy wire.
 *
 * Responsibilities:
 *  - stamps every outgoing packet with seq + piggybacked ack/ackBits (33 acks per packet)
 *  - remembers the last 256 sent packets (ring) to match incoming acks and sample RTT
 *  - reliable channels (0,1,2): resend un-acked messages after RTO, under a NEW seq,
 *    carrying the SAME 16-bit message id; exponential backoff on repeated resends (Karn)
 *  - ordered channels (0,1): deliver strictly in message-id order, buffering gaps
 *  - unordered reliable channel (2): deliver immediately, exactly once
 *  - realtime channel (3): fire-and-forget; never resent (a newer snapshot supersedes it)
 *  - heartbeat (type 0x04 PING, empty) every 100 ms when idle, or sooner when many packets
 *    arrived since we last sent (so the peer gets its acks quickly)
 *
 * NOT thread-safe. Exactly one thread (the network/loop thread) may call it.
 * One message per packet: payload = [msgId u16 if RELIABLE] + message body.
 */
public final class Connection {
    public static final int MAX_PACKET = 1200;                       // 1500 MTU - 20 IP - 8 UDP, with headroom
    public static final int MAX_PAYLOAD = MAX_PACKET - Header.SIZE;  // 1188
    public static final int MAX_RELIABLE_BODY = MAX_PAYLOAD - 2;     // 1186 (msgId prefix)

    public static final int CH_CONTROL = 0;
    public static final int CH_SESSION = 1;
    public static final int CH_TURN = 2;
    public static final int CH_REALTIME = 3;
    public static final int CHANNELS = 4;

    public static final int RING = 256;               // sent-packet history, power of two
    public static final int MAX_IN_FLIGHT = 64;       // un-acked reliable messages in flight, per channel
    public static final int SPAN = 256;               // max msgId distance from the oldest un-acked message
    public static final int BACKOFF_CAP = 2;          // resend interval = RTO * 2^min(n-1, 2), max 1 s
    public static final long HEARTBEAT_NS = 100_000_000L;
    public static final long TIMEOUT_NS = 5_000_000_000L;
    public static final int ACK_EAGER_THRESHOLD = 16;
    public static final int TYPE_HEARTBEAT = 0x04;    // MsgType.PING
    private static final long MAX_RTO_NS = RttEstimator.MAX_RTO_US * 1000L;

    public static boolean isReliable(int ch) { return ch != CH_REALTIME; }
    public static boolean isOrdered(int ch) { return ch == CH_CONTROL || ch == CH_SESSION; }

    /** Receives a ready-to-send packet: position = 0, limit = length. Must copy/send synchronously. */
    public interface PacketSink { void send(ByteBuffer packet); }

    public interface Listener {
        /** body is positioned at the message body and is only valid during this call. */
        void onMessage(int channel, int type, ByteBuffer body);
        /** Called once per packet the peer acknowledged. tag = value passed to sendUnreliable, or -1. */
        default void onPacketAcked(int seq, int tag) {}
    }

    private static final class Pending {
        int msgId;
        int type;
        byte[] body;
        long lastSentNs;
        int sendCount;
        boolean acked;
    }

    private final PacketSink sink;
    private final Listener listener;
    private final ByteBuffer out = ByteBuffer.allocateDirect(MAX_PACKET);
    private final Header tx = new Header();
    private final Header rx = new Header();
    private final AckTracker acks = new AckTracker();
    private final RttEstimator rtt = new RttEstimator();
    private final int[] ackScratch = new int[33];

    // ---- sent-packet ring (indexed by seq & (RING-1)) ----
    private final int[] ringSeq = new int[RING];
    private final boolean[] ringValid = new boolean[RING];
    private final boolean[] ringAcked = new boolean[RING];
    private final boolean[] ringRetrans = new boolean[RING];
    private final long[] ringSentNs = new long[RING];
    private final int[] ringChannel = new int[RING];
    private final int[] ringMsgId = new int[RING];
    private final int[] ringTag = new int[RING];
    private int nextSeq = 0;

    // ---- reliable outgoing ----
    private final int[] nextMsgId = new int[CHANNELS];
    private final ArrayDeque<Pending>[] outQueue;
    private final Pending[][] pendingById = new Pending[CHANNELS][1024];

    // ---- reliable incoming ----
    private final int[] nextExpected = new int[CHANNELS];
    private final byte[][][] oooBody = new byte[CHANNELS][256][];
    private final int[][] oooType = new int[CHANNELS][256];
    private final int[][] oooId = new int[CHANNELS][256];
    private final boolean[][] seen = new boolean[CHANNELS][];

    private long lastSendNs;
    private long lastReceiveNs;
    private int receivedSinceSend;

    // ---- counters (read by NetStats / netgraph; plain longs, single-threaded) ----
    public long packetsSent, packetsReceived, bytesSent, bytesReceived;
    public long resends, duplicates, outOfOrder, badPackets, acksReceived;

    @SuppressWarnings("unchecked")
    public Connection(PacketSink sink, Listener listener, long nowNs) {
        this.sink = sink;
        this.listener = listener;
        this.lastReceiveNs = nowNs;
        this.lastSendNs = nowNs - HEARTBEAT_NS; // send a heartbeat on the first poll
        this.outQueue = new ArrayDeque[CHANNELS];
        for (int ch = 0; ch < CHANNELS; ch++) {
            outQueue[ch] = new ArrayDeque<>();
            if (isReliable(ch) && !isOrdered(ch)) seen[ch] = new boolean[65536];
        }
    }

    // =====================================================================================
    // Sending
    // =====================================================================================

    /** Queue a reliable message. It is transmitted on the next {@link #pollOutgoing} call. */
    public void sendReliable(int channel, int type, byte[] body, int off, int len) {
        if (!isReliable(channel)) throw new IllegalArgumentException("channel " + channel + " is not reliable");
        if (len > MAX_RELIABLE_BODY) throw new IllegalArgumentException("message too large: " + len + " (fragmentation not implemented)");
        Pending p = new Pending();
        p.msgId = nextMsgId[channel];
        nextMsgId[channel] = (nextMsgId[channel] + 1) & Seq.MASK;
        p.type = type;
        p.body = new byte[len];
        System.arraycopy(body, off, p.body, 0, len);
        outQueue[channel].addLast(p);
    }

    public void sendReliable(int channel, int type, byte[] body) {
        sendReliable(channel, type, body, 0, body.length);
    }

    /**
     * Send an unreliable message on the realtime channel immediately.
     * @param body bytes between position and limit are sent; position is advanced
     * @param tag  remembered for this packet; reported back via Listener.onPacketAcked (use the
     *             snapshot tick for delta-baseline tracking), or -1
     * @return the sequence number used
     */
    public int sendUnreliable(int type, ByteBuffer body, int tag, long nowNs) {
        if (body.remaining() > MAX_PAYLOAD) throw new IllegalArgumentException("unreliable message too large: " + body.remaining());
        int seq = beginPacket(0, type, CH_REALTIME);
        out.put(body);
        finishPacket(seq, nowNs, CH_REALTIME, -1, false, tag);
        return seq;
    }

    /**
     * Call often (every loop iteration, at least every tick). Sends first transmissions and
     * due resends of reliable messages, plus a heartbeat when idle.
     */
    public void pollOutgoing(long nowNs) {
        long rtoNs = rtt.rtoUs() * 1000L;
        for (int ch = 0; ch < CH_REALTIME; ch++) {
            ArrayDeque<Pending> q = outQueue[ch];
            while (!q.isEmpty() && q.peekFirst().acked) {
                Pending done = q.pollFirst();
                int slot = done.msgId & 1023;
                if (pendingById[ch][slot] == done) pendingById[ch][slot] = null;
            }
            if (q.isEmpty()) continue;
            int headId = q.peekFirst().msgId;
            int unacked = 0;
            for (Pending p : q) {
                if (Seq.diff(p.msgId, headId) >= SPAN) break;   // receiver buffers at most SPAN ids ahead
                if (p.acked) continue;                          // acked-but-not-head: does NOT block the window
                if (p.sendCount == 0) {
                    if (unacked >= MAX_IN_FLIGHT) break;        // flow control: un-acked messages in flight
                    pendingById[ch][p.msgId & 1023] = p;
                    transmitReliable(ch, p, nowNs);
                } else {
                    long interval = Math.min(MAX_RTO_NS, rtoNs << Math.min(p.sendCount - 1, BACKOFF_CAP));
                    if (nowNs - p.lastSentNs >= interval) transmitReliable(ch, p, nowNs);
                }
                unacked++;
            }
        }
        if (nowNs - lastSendNs >= HEARTBEAT_NS || receivedSinceSend >= ACK_EAGER_THRESHOLD) {
            int seq = beginPacket(0, TYPE_HEARTBEAT, CH_REALTIME);
            finishPacket(seq, nowNs, CH_REALTIME, -1, false, -1);
        }
    }

    private void transmitReliable(int ch, Pending p, long nowNs) {
        boolean retrans = p.sendCount > 0;
        int flags = Header.F_RELIABLE | (isOrdered(ch) ? Header.F_ORDERED : 0);
        int seq = beginPacket(flags, p.type, ch);
        out.putShort((short) p.msgId);
        out.put(p.body);
        finishPacket(seq, nowNs, ch, p.msgId, retrans, -1);
        p.sendCount++;
        p.lastSentNs = nowNs;
        if (retrans) resends++;
    }

    private int beginPacket(int flags, int type, int channel) {
        int seq = nextSeq;
        nextSeq = Seq.next(nextSeq);
        out.clear();
        tx.flags = flags;
        tx.type = type;
        tx.channel = channel;
        tx.seq = seq;
        tx.ack = acks.ack();
        tx.ackBits = acks.ackBits();
        tx.write(out);
        return seq;
    }

    private void finishPacket(int seq, long nowNs, int ch, int msgId, boolean retrans, int tag) {
        out.flip();
        int idx = seq & (RING - 1);
        ringSeq[idx] = seq;
        ringValid[idx] = true;
        ringAcked[idx] = false;
        ringRetrans[idx] = retrans;
        ringSentNs[idx] = nowNs;
        ringChannel[idx] = ch;
        ringMsgId[idx] = msgId;
        ringTag[idx] = tag;
        packetsSent++;
        bytesSent += out.remaining();
        lastSendNs = nowNs;
        receivedSinceSend = 0;
        sink.send(out);
    }

    // =====================================================================================
    // Receiving
    // =====================================================================================

    /** Feed one received datagram (position..limit). Delivers messages to the Listener. */
    public void onPacket(ByteBuffer pkt, long nowNs) {
        int len = pkt.remaining();
        if (!rx.read(pkt)) { badPackets++; return; }
        int status = acks.onReceive(rx.seq);
        if (status == AckTracker.DUPLICATE) { duplicates++; return; }
        if (status == AckTracker.NEW_OUT_OF_ORDER) outOfOrder++;
        packetsReceived++;
        bytesReceived += len;
        lastReceiveNs = nowNs;
        receivedSinceSend++;

        processAcks(rx.ack, rx.ackBits, nowNs);

        int ch = rx.channel;
        if (ch >= CHANNELS) { badPackets++; return; }
        if ((rx.flags & Header.F_RELIABLE) != 0) {
            if (!isReliable(ch) || pkt.remaining() < 2) { badPackets++; return; }
            int msgId = pkt.getShort() & Seq.MASK;
            if (isOrdered(ch)) receiveOrdered(ch, msgId, rx.type, pkt);
            else receiveUnordered(ch, msgId, rx.type, pkt);
        } else {
            if (rx.type == TYPE_HEARTBEAT) return;      // its only job was to carry acks
            listener.onMessage(ch, rx.type, pkt);
        }
    }

    private void processAcks(int ack, int ackBits, long nowNs) {
        int n = AckTracker.decode(ack, ackBits, ackScratch);
        for (int k = 0; k < n; k++) {
            int s = ackScratch[k];
            int idx = s & (RING - 1);
            if (!ringValid[idx] || ringSeq[idx] != s || ringAcked[idx]) continue;
            ringAcked[idx] = true;
            acksReceived++;
            if (!ringRetrans[idx]) rtt.addSample((nowNs - ringSentNs[idx]) / 1000L); // Karn's rule
            int msgId = ringMsgId[idx];
            if (msgId >= 0) {
                Pending p = pendingById[ringChannel[idx]][msgId & 1023];
                if (p != null && p.msgId == msgId) p.acked = true;
            }
            listener.onPacketAcked(s, ringTag[idx]);
        }
    }

    private void receiveOrdered(int ch, int msgId, int type, ByteBuffer body) {
        int d = Seq.diff(msgId, nextExpected[ch]);
        if (d < 0) { duplicates++; return; }       // already delivered
        if (d >= 256) return;                       // too far ahead; sender will resend later
        if (d == 0) {
            listener.onMessage(ch, type, body);
            nextExpected[ch] = Seq.next(nextExpected[ch]);
            while (true) {
                int slot = nextExpected[ch] & 255;
                byte[] b = oooBody[ch][slot];
                if (b == null || oooId[ch][slot] != nextExpected[ch]) break;
                oooBody[ch][slot] = null;
                listener.onMessage(ch, oooType[ch][slot], ByteBuffer.wrap(b));
                nextExpected[ch] = Seq.next(nextExpected[ch]);
            }
        } else {
            int slot = msgId & 255;
            if (oooBody[ch][slot] != null) { duplicates++; return; }
            byte[] copy = new byte[body.remaining()];
            body.get(copy);
            oooBody[ch][slot] = copy;
            oooId[ch][slot] = msgId;
            oooType[ch][slot] = type;
        }
    }

    private void receiveUnordered(int ch, int msgId, int type, ByteBuffer body) {
        boolean[] s = seen[ch];
        if (s[msgId]) { duplicates++; return; }
        s[msgId] = true;
        s[(msgId + 32768) & Seq.MASK] = false;      // forget ids from half a cycle ago (wraparound)
        listener.onMessage(ch, type, body);
    }

    // =====================================================================================
    // Queries
    // =====================================================================================

    public RttEstimator rtt() { return rtt; }
    public boolean isTimedOut(long nowNs) { return nowNs - lastReceiveNs > TIMEOUT_NS; }
    public long lastReceiveNs() { return lastReceiveNs; }

    /** Newest sequence number received from the peer (0xFFFF before any). Used for inbound-loss estimates. */
    public int remoteSeq() { return acks.ack(); }

    /** Reliable messages queued or in flight on a channel (0 = everything delivered). */
    public int pendingReliable(int channel) {
        int n = 0;
        for (Pending p : outQueue[channel]) if (!p.acked) n++;
        return n;
    }
}
