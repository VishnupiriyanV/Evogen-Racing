package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;

public final class Connection {
    public static final int MAX_PACKET = 1200;
    /** Room is always kept for the E-NET-8 auth trailer, so a message fits whether auth is on or off. */
    public static final int MAX_PAYLOAD = MAX_PACKET - Header.SIZE - PacketAuth.TAG_BYTES;
    public static final int MAX_RELIABLE_BODY = MAX_PAYLOAD - 2;

    public static final int CH_CONTROL = 0;
    public static final int CH_SESSION = 1;
    public static final int CH_TURN = 2;
    public static final int CH_REALTIME = 3;
    public static final int CHANNELS = 4;

    public static final int RING = 256;
    public static final int MAX_IN_FLIGHT = 64;
    public static final int SPAN = 256;
    public static final int BACKOFF_CAP = 2;          // resend interval = RTO * 2^min(n-1, 2), max 1 s
    public static final long HEARTBEAT_NS = 100_000_000L;
    public static final long TIMEOUT_NS = 5_000_000_000L;
    public static final int ACK_EAGER_THRESHOLD = 16;
    public static final int TYPE_HEARTBEAT = 0x04;
    /** A packet is declared lost once one sent this many later has been acked (RFC 8985-style reordering slack). */
    public static final int LOSS_REORDER_PACKETS = 3;
    private static final long MAX_RTO_NS = RttEstimator.MAX_RTO_US * 1000L;

    public static boolean isReliable(int ch) { return ch != CH_REALTIME; }
    public static boolean isOrdered(int ch) { return ch == CH_CONTROL || ch == CH_SESSION; }

    public interface PacketSink { void send(ByteBuffer packet); }

    public interface Listener {
        void onMessage(int channel, int type, ByteBuffer body);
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

    private final int[] ringSeq = new int[RING];
    private final boolean[] ringValid = new boolean[RING];
    private final boolean[] ringAcked = new boolean[RING];
    private final boolean[] ringRetrans = new boolean[RING];
    private final long[] ringSentNs = new long[RING];
    private final int[] ringChannel = new int[RING];
    private final int[] ringMsgId = new int[RING];
    private final int[] ringTag = new int[RING];
    private final boolean[] ringLost = new boolean[RING];
    private int nextSeq = 0;
    private boolean anyAcked;
    private int highestAcked;
    private int lossScanSeq;
    private final RateController rate = new RateController();
    private PacketAuth auth;

    private final int[] nextMsgId = new int[CHANNELS];
    private final ArrayDeque<Pending>[] outQueue;
    private final Pending[][] pendingById = new Pending[CHANNELS][1024];

    private final int[] nextExpected = new int[CHANNELS];
    private final byte[][][] oooBody = new byte[CHANNELS][256][];
    private final int[][] oooType = new int[CHANNELS][256];
    private final int[][] oooId = new int[CHANNELS][256];
    private final boolean[][] seen = new boolean[CHANNELS][];

    private long lastSendNs;
    private long lastReceiveNs;
    private int receivedSinceSend;

    public long packetsSent, packetsReceived, bytesSent, bytesReceived;
    public long resends, duplicates, outOfOrder, badPackets, acksReceived;
    /** Packets declared lost (acked later = spurious, subtracted again). Feeds {@link RateController}. */
    public long packetsLost, spuriousLosses;
    /** Packets dropped because their AUTH tag was missing or wrong (E-NET-8). */
    public long authFailures;

    @SuppressWarnings("unchecked")
    public Connection(PacketSink sink, Listener listener, long nowNs) {
        this.sink = sink;
        this.listener = listener;
        this.lastReceiveNs = nowNs;
        this.lastSendNs = nowNs - HEARTBEAT_NS;
        this.outQueue = new ArrayDeque[CHANNELS];
        for (int ch = 0; ch < CHANNELS; ch++) {
            outQueue[ch] = new ArrayDeque<>();
            if (isReliable(ch) && !isOrdered(ch)) seen[ch] = new boolean[65536];
        }
    }

    /** E-NET-8: sign every outgoing packet and drop every incoming one without a valid tag. */
    public void setAuth(PacketAuth auth) { this.auth = auth; }
    public PacketAuth auth() { return auth; }

    /** Start this connection's SEQ space at {@code seq} (before the first send), so stale packets of a replaced connection look old. */
    public void startAtSeq(int seq) {
        if (packetsSent != 0) throw new IllegalStateException("already sending");
        nextSeq = seq & Seq.MASK;
    }

    public int nextSeq() { return nextSeq; }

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

    public int sendUnreliable(int type, ByteBuffer body, int tag, long nowNs) {
        if (body.remaining() > MAX_PAYLOAD) throw new IllegalArgumentException("unreliable message too large: " + body.remaining());
        int seq = beginPacket(0, type, CH_REALTIME);
        out.put(body);
        finishPacket(seq, nowNs, CH_REALTIME, -1, false, tag);
        return seq;
    }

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
                if (Seq.diff(p.msgId, headId) >= SPAN) break;
                if (p.acked) continue;
                if (p.sendCount == 0) {
                    if (unacked >= MAX_IN_FLIGHT) break;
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
        rate.update(nowNs, acksReceived, packetsLost, rtt.srttUs());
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
        if (auth != null) {
            out.put(1, (byte) (tx.flags | Header.F_AUTH));
            auth.sign(out);
        }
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
        ringLost[idx] = false;
        packetsSent++;
        bytesSent += out.remaining();
        rate.onSent(out.remaining(), nowNs);
        lastSendNs = nowNs;
        receivedSinceSend = 0;
        sink.send(out);
    }

    public void onPacket(ByteBuffer pkt, long nowNs) {
        int len = pkt.remaining();
        int start = pkt.position();
        boolean tagged = len > 1 && (pkt.get(start + 1) & Header.F_AUTH) != 0;
        if (auth != null && (!tagged || !auth.verify(pkt, start, len))) { authFailures++; return; }
        if (tagged) {
            if (len < Header.SIZE + PacketAuth.TAG_BYTES) { badPackets++; return; }
            pkt.limit(start + len - PacketAuth.TAG_BYTES);
        }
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
            if (rx.type == TYPE_HEARTBEAT) return;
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
            if (ringLost[idx]) { ringLost[idx] = false; packetsLost--; spuriousLosses++; }
            if (!anyAcked || Seq.isMoreRecent(s, highestAcked)) { highestAcked = s; anyAcked = true; }
            if (!ringRetrans[idx]) rtt.addSample((nowNs - ringSentNs[idx]) / 1000L);
            int msgId = ringMsgId[idx];
            if (msgId >= 0) {
                Pending p = pendingById[ringChannel[idx]][msgId & 1023];
                if (p != null && p.msgId == msgId) p.acked = true;
            }
            listener.onPacketAcked(s, ringTag[idx]);
        }
        if (anyAcked) detectLosses();
    }

    private void detectLosses() {
        if (Seq.diff(highestAcked, lossScanSeq) > RING) lossScanSeq = (highestAcked - RING) & Seq.MASK;
        while (Seq.diff(highestAcked, lossScanSeq) >= LOSS_REORDER_PACKETS) {
            int idx = lossScanSeq & (RING - 1);
            if (ringValid[idx] && ringSeq[idx] == lossScanSeq && !ringAcked[idx] && !ringLost[idx]) {
                ringLost[idx] = true;
                packetsLost++;
            }
            lossScanSeq = Seq.next(lossScanSeq);
        }
    }

    private void receiveOrdered(int ch, int msgId, int type, ByteBuffer body) {
        int d = Seq.diff(msgId, nextExpected[ch]);
        if (d < 0) { duplicates++; return; }
        if (d >= 256) return;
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
        s[(msgId + 32768) & Seq.MASK] = false;
        listener.onMessage(ch, type, body);
    }

    public RttEstimator rtt() { return rtt; }
    /** The congestion controller's advice for this connection (the server skips snapshots on it). */
    public RateController rate() { return rate; }
    /** Loss over the last controller interval, per mille. */
    public int lossPermille() { return rate.lastLossPermille(); }
    public boolean isTimedOut(long nowNs) { return nowNs - lastReceiveNs > TIMEOUT_NS; }
    public long lastReceiveNs() { return lastReceiveNs; }

    public int remoteSeq() { return acks.ack(); }

    public int pendingReliable(int channel) {
        int n = 0;
        for (Pending p : outQueue[channel]) if (!p.acked) n++;
        return n;
    }
}
