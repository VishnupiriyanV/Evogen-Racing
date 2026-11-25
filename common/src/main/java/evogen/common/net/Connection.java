package evogen.common.net;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;

public final class Connection {
    public static final int MAX_PACKET = 1200;
    /** Room is always kept for the E-NET-8 auth trailer, so a message fits whether auth is on or off. */
    public static final int MAX_PAYLOAD = MAX_PACKET - Header.SIZE - PacketAuth.TAG_BYTES;
    public static final int MAX_RELIABLE_BODY = MAX_PAYLOAD - 2;
    /** E-NET-10: a fragment's body starts with {@code group u16, index u8, count u8}. */
    public static final int FRAG_PREFIX = 4;
    public static final int FRAG_CHUNK = MAX_RELIABLE_BODY - FRAG_PREFIX;
    public static final int MAX_FRAGMENTS = 255;
    public static final int MAX_MESSAGE = FRAG_CHUNK * MAX_FRAGMENTS;
    /**
     * At most this many half-built messages per channel; beyond it the stalest is evicted. An honest
     * sender cannot exceed it (2+ msgIds per group, all within SPAN = 256), so this bounds memory
     * without the 2 s timer of docs/03 §9, which loses reliable data under heavy loss (see Decisions).
     */
    public static final int MAX_ASSEMBLIES = 128;

    /** E-NET-9 probe sizes (whole datagram, UDP payload): 1472 = 1500 Ethernet − 20 IP − 8 UDP. */
    public static final int[] PROBE_SIZES = {1200, 1400, 1472};
    public static final int MAX_PROBE = 1472;
    /** A probe not acked within this long has failed; after PROBE_ATTEMPTS failures at a size the search stops. */
    public static final long PROBE_TIMEOUT_NS = 1_000_000_000L;
    public static final int PROBE_ATTEMPTS = 3;
    /** Wait between probes, so a search costs a few packets per second at most. */
    public static final long PROBE_INTERVAL_NS = 250_000_000L;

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
        int fragFlags;
        byte[] body;
        long lastSentNs;
        int sendCount;
        boolean acked;
    }

    private final PacketSink sink;
    private final Listener listener;
    private final ByteBuffer out = ByteBuffer.allocateDirect(MAX_PROBE);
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
    private final int[] ringProbe = new int[RING];

    /** E-NET-9 DPLPMTUD state (RFC 8899, simplified): the largest datagram known to get through. */
    private boolean pmtuDiscovery = true;
    private int pmtu = MAX_PACKET;
    private int probeIndex;
    private int probeFailures;
    private int probeSeq = -1;
    private long probeSentNs;
    private long lastProbeNs = Long.MIN_VALUE / 2;
    private boolean pmtuConfirmed;
    public long probesSent, probesAcked;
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
    private final int[][] oooFlags = new int[CHANNELS][256];

    /** One large message being reassembled; group = msgId of its first fragment. */
    private static final class Assembly {
        int group, count, have, type, bytes;
        byte[][] chunks;
        long lastNs;
    }

    private final ArrayList<Assembly>[] assemblies;

    private long lastSendNs;
    private long lastReceiveNs;
    private int receivedSinceSend;

    public long packetsSent, packetsReceived, bytesSent, bytesReceived;
    /** Whole reliable messages handed to sendReliable / delivered to the listener (E-TOOL-3 soak check). */
    public long reliableQueued, reliableDelivered;
    public long resends, duplicates, outOfOrder, badPackets, acksReceived;
    /** Packets declared lost (acked later = spurious, subtracted again). Feeds {@link RateController}. */
    public long packetsLost, spuriousLosses;
    /** Packets dropped because their AUTH tag was missing or wrong (E-NET-8). */
    public long authFailures;
    /** E-NET-10 fragmentation counters. */
    public long fragmentsReceived, messagesReassembled, fragGroupsDropped;

    @SuppressWarnings("unchecked")
    public Connection(PacketSink sink, Listener listener, long nowNs) {
        this.sink = sink;
        this.listener = listener;
        this.lastReceiveNs = nowNs;
        this.lastSendNs = nowNs - HEARTBEAT_NS;
        this.outQueue = new ArrayDeque[CHANNELS];
        this.assemblies = new ArrayList[CHANNELS];
        for (int ch = 0; ch < CHANNELS; ch++) {
            outQueue[ch] = new ArrayDeque<>();
            assemblies[ch] = new ArrayList<>();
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
        lossScanSeq = nextSeq; // loss detection scans from the first packet we actually send
    }

    public int nextSeq() { return nextSeq; }

    /**
     * Queue a reliable message. Bodies over {@link #MAX_RELIABLE_BODY} are split into up to 255
     * fragments of {@link #FRAG_CHUNK} bytes on consecutive msgIds (FLAGS.FRAG, FRAG_LAST on the last);
     * the receiver hands the listener the whole message once (docs/03 §9).
     */
    public void sendReliable(int channel, int type, byte[] body, int off, int len) {
        if (!isReliable(channel)) throw new IllegalArgumentException("channel " + channel + " is not reliable");
        if (len > MAX_MESSAGE) throw new IllegalArgumentException("message too large: " + len + " > " + MAX_MESSAGE);
        reliableQueued++;
        if (len <= MAX_RELIABLE_BODY) {
            queue(channel, type, 0, body, off, len, null);
            return;
        }
        int count = (len + FRAG_CHUNK - 1) / FRAG_CHUNK;
        int group = nextMsgId[channel];
        byte[] prefix = new byte[FRAG_PREFIX];
        for (int i = 0; i < count; i++) {
            int chunkOff = i * FRAG_CHUNK, chunkLen = Math.min(FRAG_CHUNK, len - chunkOff);
            prefix[0] = (byte) (group >>> 8);
            prefix[1] = (byte) group;
            prefix[2] = (byte) i;
            prefix[3] = (byte) count;
            int flags = Header.F_FRAG | (i == count - 1 ? Header.F_FRAG_LAST : 0);
            queue(channel, type, flags, body, off + chunkOff, chunkLen, prefix);
        }
    }

    private void queue(int channel, int type, int fragFlags, byte[] body, int off, int len, byte[] prefix) {
        int pre = prefix == null ? 0 : prefix.length;
        Pending p = new Pending();
        p.msgId = nextMsgId[channel];
        nextMsgId[channel] = (nextMsgId[channel] + 1) & Seq.MASK;
        p.type = type;
        p.fragFlags = fragFlags;
        p.body = new byte[pre + len];
        if (pre > 0) System.arraycopy(prefix, 0, p.body, 0, pre);
        System.arraycopy(body, off, p.body, pre, len);
        outQueue[channel].addLast(p);
    }

    public void sendReliable(int channel, int type, byte[] body) {
        sendReliable(channel, type, body, 0, body.length);
    }

    public int sendUnreliable(int type, ByteBuffer body, int tag, long nowNs) {
        if (body.remaining() > maxUnreliablePayload()) throw new IllegalArgumentException("unreliable message too large: " + body.remaining());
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
        if (pmtuDiscovery) probe(nowNs);
        rate.update(nowNs, acksReceived, packetsLost, rtt.srttUs());
    }

    /**
     * One probe in flight at a time, only once the peer has acked something: a padded PING of the next
     * size. Acked → that size is the new pmtu and the next size is tried; PROBE_ATTEMPTS timeouts → the
     * search stops at the last good size. Probe losses are not counted as congestion (RFC 8899 §4.4).
     */
    private void probe(long nowNs) {
        if (probeIndex >= PROBE_SIZES.length || !anyAcked) return;
        if (probeSeq >= 0) {
            if (nowNs - probeSentNs < PROBE_TIMEOUT_NS) return;
            probeSeq = -1;
            if (++probeFailures >= PROBE_ATTEMPTS) { probeIndex = PROBE_SIZES.length; return; }
        }
        if (nowNs - lastProbeNs < PROBE_INTERVAL_NS) return;
        int size = PROBE_SIZES[probeIndex];
        int seq = beginPacket(0, TYPE_HEARTBEAT, CH_REALTIME);
        int pad = size - Header.SIZE - (auth != null ? PacketAuth.TAG_BYTES : 0);
        for (int i = 0; i < pad; i++) out.put((byte) 0);
        probeSeq = seq;
        probeSentNs = nowNs;
        lastProbeNs = nowNs;
        probesSent++;
        finishPacket(seq, nowNs, CH_REALTIME, -1, false, -1);
        ringProbe[seq & (RING - 1)] = size;
    }

    private void onProbeAcked(int seq, int size) {
        probesAcked++;
        if (size >= pmtu) {
            pmtu = size;
            pmtuConfirmed = true;
        }
        if (seq == probeSeq) {
            probeSeq = -1;
            probeFailures = 0;
            probeIndex++;
        }
    }

    /** Largest datagram this connection may send: 1200 until a larger probe is acked. */
    public int pmtu() { return pmtu; }
    public boolean pmtuConfirmed() { return pmtuConfirmed; }
    public boolean pmtuSearchDone() { return probeIndex >= PROBE_SIZES.length; }
    public void setPmtuDiscovery(boolean on) { pmtuDiscovery = on; }
    /** Largest unreliable body that fits in one datagram at the current pmtu (tag room kept). */
    public int maxUnreliablePayload() { return pmtu - Header.SIZE - PacketAuth.TAG_BYTES; }

    private void transmitReliable(int ch, Pending p, long nowNs) {
        boolean retrans = p.sendCount > 0;
        int flags = Header.F_RELIABLE | (isOrdered(ch) ? Header.F_ORDERED : 0) | p.fragFlags;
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
        ringProbe[idx] = 0;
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
            int frag = rx.flags & (Header.F_FRAG | Header.F_FRAG_LAST);
            if (isOrdered(ch)) receiveOrdered(ch, msgId, rx.type, frag, pkt, nowNs);
            else receiveUnordered(ch, msgId, rx.type, frag, pkt, nowNs);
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
            if (ringProbe[idx] > 0) onProbeAcked(s, ringProbe[idx]);
            listener.onPacketAcked(s, ringTag[idx]);
        }
        if (anyAcked) detectLosses();
    }

    private void detectLosses() {
        if (Seq.diff(highestAcked, lossScanSeq) > RING) lossScanSeq = (highestAcked - RING) & Seq.MASK;
        while (Seq.diff(highestAcked, lossScanSeq) >= LOSS_REORDER_PACKETS) {
            int idx = lossScanSeq & (RING - 1);
            if (ringValid[idx] && ringSeq[idx] == lossScanSeq && !ringAcked[idx] && !ringLost[idx] && ringProbe[idx] == 0) {
                ringLost[idx] = true;
                packetsLost++;
            }
            lossScanSeq = Seq.next(lossScanSeq);
        }
    }

    private void receiveOrdered(int ch, int msgId, int type, int frag, ByteBuffer body, long nowNs) {
        int d = Seq.diff(msgId, nextExpected[ch]);
        if (d < 0) { duplicates++; return; }
        if (d >= 256) return;
        if (d == 0) {
            deliver(ch, type, frag, body, nowNs);
            nextExpected[ch] = Seq.next(nextExpected[ch]);
            while (true) {
                int slot = nextExpected[ch] & 255;
                byte[] b = oooBody[ch][slot];
                if (b == null || oooId[ch][slot] != nextExpected[ch]) break;
                oooBody[ch][slot] = null;
                deliver(ch, oooType[ch][slot], oooFlags[ch][slot], ByteBuffer.wrap(b), nowNs);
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
            oooFlags[ch][slot] = frag;
        }
    }

    private void receiveUnordered(int ch, int msgId, int type, int frag, ByteBuffer body, long nowNs) {
        boolean[] s = seen[ch];
        if (s[msgId]) { duplicates++; return; }
        s[msgId] = true;
        s[(msgId + 32768) & Seq.MASK] = false;
        deliver(ch, type, frag, body, nowNs);
    }

    private void deliver(int ch, int type, int frag, ByteBuffer body, long nowNs) {
        if (frag == 0) {
            reliableDelivered++;
            listener.onMessage(ch, type, body);
        } else onFragment(ch, type, body, nowNs);
    }

    private void onFragment(int ch, int type, ByteBuffer body, long nowNs) {
        if (body.remaining() < FRAG_PREFIX) { badPackets++; return; }
        int group = body.getShort() & Seq.MASK;
        int index = body.get() & 0xFF, count = body.get() & 0xFF;
        if (count < 2 || index >= count) { badPackets++; return; }
        fragmentsReceived++;
        ArrayList<Assembly> list = assemblies[ch];
        Assembly a = null;
        for (Assembly x : list) if (x.group == group) { a = x; break; }
        if (a == null) {
            if (list.size() >= MAX_ASSEMBLIES) evictStalest(list);
            a = new Assembly();
            a.group = group;
            a.count = count;
            a.type = type;
            a.chunks = new byte[count][];
            list.add(a);
        }
        if (a.count != count || a.type != type) { badPackets++; return; }
        a.lastNs = nowNs;
        if (a.chunks[index] != null) { duplicates++; return; }
        byte[] chunk = new byte[body.remaining()];
        body.get(chunk);
        a.chunks[index] = chunk;
        a.bytes += chunk.length;
        if (++a.have < count) return;
        list.remove(a);
        byte[] whole = new byte[a.bytes];
        int pos = 0;
        for (byte[] c : a.chunks) { System.arraycopy(c, 0, whole, pos, c.length); pos += c.length; }
        messagesReassembled++;
        reliableDelivered++;
        listener.onMessage(ch, a.type, ByteBuffer.wrap(whole));
    }

    private void evictStalest(ArrayList<Assembly> list) {
        Assembly oldest = list.get(0);
        for (Assembly x : list) if (x.lastNs < oldest.lastNs) oldest = x;
        list.remove(oldest);
        fragGroupsDropped++;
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
