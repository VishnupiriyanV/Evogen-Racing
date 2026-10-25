package evogen.netclient.bot;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.locks.LockSupport;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.net.ConditionerProfile;
import evogen.common.net.Connection;
import evogen.common.util.Log;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.NetEvent;
import evogen.netclient.metrics.NetSnapshot;

public final class BotClient {
    private static final long READY_MIN_NS = 500_000_000L;
    private static final long READY_MAX_NS = 1_500_000_000L;
    /**
     * Channel-2/3 messages that beat PART_START (another channel) under loss; replayed when the brain starts.
     * Snapshots matter too: the transport acked them, so the server may already use them as delta baselines.
     */
    private static final int EARLY_CAPACITY = 128;

    private final String host;
    private final int tcpPort;
    private final String name;
    private final SplittableRandom random;
    private final Actions actions = new Actions();

    private volatile ClientSession session;
    private volatile ClientModel model = new ClientModel();
    private volatile boolean running;
    private volatile int sessionsCompleted;
    private volatile ClientModel.Phase phase = ClientModel.Phase.CONNECTING;
    private Thread thread;
    private volatile RaceBotBrain brain;
    private volatile long undecodableBefore;
    private int brainPart = -1;
    private long readyAtNs = -1;
    private boolean avatarChosen;
    private ClientModel.Phase lastPhase = ClientModel.Phase.CONNECTING;
    private long reconnectAtNs = -1;
    private volatile ConditionerProfile preset = ConditionerProfile.PERFECT;
    private volatile String trackPart = "";
    private volatile Object[] csvExtras;
    private volatile boolean adaptiveDelay;
    private volatile boolean contactPrediction = true;
    private volatile boolean timeDilation = true;
    private volatile int inputRedundancy = evogen.common.game.race.RaceCodec.DEFAULT_INPUT_REDUNDANCY;
    private final java.util.ArrayDeque<NetEvent.Message> early = new java.util.ArrayDeque<>();

    public BotClient(String host, int tcpPort, String name, long seed) {
        this.host = host;
        this.tcpPort = tcpPort;
        this.name = name;
        this.random = new SplittableRandom(seed);
    }

    public void start() {
        running = true;
        connect(0);
        thread = new Thread(this::run, "bot-" + name);
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        session.close();
    }

    public int sessionsCompleted() { return sessionsCompleted; }
    /** Undecodable snapshots over the bot's whole life (E-TOOL-3). */
    public long undecodable() {
        RaceBotBrain b = brain;
        return undecodableBefore + (b != null ? b.undecodable : 0);
    }
    /** The current client session (diagnostics: reliable message counters). */
    public ClientSession session() { return session; }
    public void setTransportTcp(boolean on) { session.setTransportTcp(on); }
    public boolean isJoined() { return session.isJoined(); }
    public ClientModel.Phase phase() { return phase; }
    public String name() { return name; }
    public NetSnapshot metrics() { return session.metrics(); }

    /** Impairs both directions of this bot's link, like F5 on the client; kept across reconnects. */
    public void setPreset(ConditionerProfile p) {
        preset = p;
        ClientSession s = session;
        if (s != null) s.setPreset(p);
    }

    /** INPUT_CMD redundancy for every brain this bot starts (E-NET-3). */
    public void setInputRedundancy(int n) { inputRedundancy = n; }

    /** Time dilation for every brain this bot starts (E-NET-5, on by default). */
    public void setTimeDilation(boolean on) { timeDilation = on; }

    /** Contact prediction for every brain this bot starts (E-NET-6, on by default). */
    public void setContactPrediction(boolean on) { contactPrediction = on; }

    /** Adaptive interpolation delay for every brain this bot starts (E-NET-4). */
    public void setAdaptiveDelay(boolean on) { adaptiveDelay = on; }

    /** The weekend part this bot is driving ("QUALIFYING" / "RACE"), or "" when not on track. */
    public String onTrackPart() { return trackPart; }

    /** RaceBotBrain.csvExtras() as of the bot's last tick (published by the bot thread), or null off track. */
    public Object[] csvExtras() { return csvExtras; }

    public void dropAndReconnect(long afterNs) {
        Log.info("%s: dropping connection for %d ms", name, afterNs / 1_000_000);
        session.abort();
        reconnectAtNs = System.nanoTime() + afterNs;
    }

    private void connect(long prevToken) {
        ClientSession s = new ClientSession(random.nextLong());
        session = s;
        s.setPreset(preset);
        avatarChosen = prevToken != 0;
        s.connect(host, tcpPort, name, random.nextInt(GameConstants.AVATAR_COUNT), true, prevToken);
    }

    private void run() {
        long next = System.nanoTime();
        while (running) {
            long now = System.nanoTime();
            if (reconnectAtNs >= 0 && now >= reconnectAtNs) {
                reconnectAtNs = -1;
                Log.info("%s: reconnecting with token", name);
                connect(model.token);
            }
            if (reconnectAtNs < 0) step(now);
            RaceBotBrain b = brain;
            next += b == null ? GameConstants.TICK_NS : (long) (GameConstants.TICK_NS * b.tickLengthFactor());
            long sleep = next - System.nanoTime();
            if (sleep > 0) LockSupport.parkNanos(sleep);
            else next = System.nanoTime();
        }
    }

    private void step(long now) {
        for (NetEvent e; (e = session.pollEvent()) != null; ) {
            model.apply(e);
            if (model.phase == ClientModel.Phase.ON_TRACK && lastPhase != ClientModel.Phase.ON_TRACK) onPhase(now);
            if (e instanceof NetEvent.Message m) routeToBrain(m);
            if (e instanceof NetEvent.Rejected r) Log.warn("%s rejected: %s", name, r.reason());
            if (e instanceof NetEvent.ConnectFailed f) Log.warn("%s: %s", name, f.reason());
        }
        onPhase(now);
        boolean onTrack = brain != null && model.phase == ClientModel.Phase.ON_TRACK;
        if (onTrack) {
            brain.setTransportLossPct(session.metrics().lossInPct());
            brain.onTick(actions);
        }
        trackPart = onTrack && model.part != null ? model.part.name() : "";
        csvExtras = onTrack ? brain.csvExtras() : null;
    }

    private void onPhase(long now) {
        ClientModel.Phase p = model.phase;
        if (p != lastPhase) {
            if (p == ClientModel.Phase.LOBBY && lastPhase == ClientModel.Phase.FINAL) sessionsCompleted++;
            if (p == ClientModel.Phase.ON_TRACK) startBrain();
            if (p != ClientModel.Phase.ON_TRACK) {
                if (brain != null) {
                    Log.info("%s part %d: %s", name, brainPart, brain.summary());
                    undecodableBefore += brain.undecodable;
                }
                brain = null;
                early.clear();
            }
            lastPhase = p;
            phase = p;
        }
        if (p != ClientModel.Phase.LOBBY) {
            readyAtNs = -1;
            return;
        }
        if (!avatarChosen && model.me() != null) {
            avatarChosen = true;
            session.setAvatar(freeAvatar());
        }
        Boolean ready = model.ready.get(model.myId);
        if (ready == null || ready) return;
        if (readyAtNs < 0) readyAtNs = now + random.nextLong(READY_MIN_NS, READY_MAX_NS);
        else if (now >= readyAtNs) {
            session.setReady(true);
            readyAtNs = Long.MAX_VALUE;
        }
    }

    private int freeAvatar() {
        boolean[] taken = new boolean[GameConstants.AVATAR_COUNT];
        for (PlayerInfo p : model.players.values()) {
            if (p.id() != model.myId && p.avatarIdx() < taken.length) taken[p.avatarIdx()] = true;
        }
        int[] free = new int[taken.length];
        int n = 0;
        for (int i = 0; i < taken.length; i++) if (!taken[i]) free[n++] = i;
        return n == 0 ? random.nextInt(taken.length) : Arrays.copyOf(free, n)[random.nextInt(n)];
    }

    private void startBrain() {
        brainPart = model.part != null ? model.part.code : -1;
        brain = new RaceBotBrain(brainPart);
        brain.setInputRedundancy(inputRedundancy);
        brain.setAdaptiveDelay(adaptiveDelay);
        brain.setContactPrediction(contactPrediction);
        brain.setTimeDilation(timeDilation);
        brain.begin(model.myId, model.grid);
        // snapshots and the TRACK event can overtake PART_START on a lossy, reordering network
        for (NetEvent.Message m; (m = early.poll()) != null; ) routeToBrain(m);
    }

    private void routeToBrain(NetEvent.Message m) {
        if (m.channel() != Connection.CH_TURN && m.channel() != Connection.CH_REALTIME) return;
        if (brain == null) {
            if (early.size() == EARLY_CAPACITY) early.poll();
            early.add(m);
            return;
        }
        if (brainPart < 0) return;
        ByteBuffer b = ByteBuffer.wrap(m.body());
        if (!b.hasRemaining() || (b.get() & 0xFF) != brainPart) return;
        brain.onMessage(m.type(), b, actions);
    }

    private final class Actions implements BotActions {
        @Override
        public void sendInput(byte[] body, int len) {
            session.sendInput(Arrays.copyOf(body, len));
        }

        @Override public SplittableRandom random() { return random; }
    }

}
