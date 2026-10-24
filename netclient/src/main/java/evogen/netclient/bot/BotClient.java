package evogen.netclient.bot;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.locks.LockSupport;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.net.Connection;
import evogen.common.util.Log;
import evogen.netclient.ClientModel;
import evogen.netclient.ClientSession;
import evogen.netclient.NetEvent;

public final class BotClient {
    private static final long READY_MIN_NS = 500_000_000L;
    private static final long READY_MAX_NS = 1_500_000_000L;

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

    public void dropAndReconnect(long afterNs) {
        Log.info("%s: dropping connection for %d ms", name, afterNs / 1_000_000);
        session.abort();
        reconnectAtNs = System.nanoTime() + afterNs;
    }

    private void connect(long prevToken) {
        ClientSession s = new ClientSession(random.nextLong());
        session = s;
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
            next += GameConstants.TICK_NS;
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
        if (brain != null && model.phase == ClientModel.Phase.ON_TRACK) brain.onTick(actions);
    }

    private void onPhase(long now) {
        ClientModel.Phase p = model.phase;
        if (p != lastPhase) {
            if (p == ClientModel.Phase.LOBBY && lastPhase == ClientModel.Phase.FINAL) sessionsCompleted++;
            if (p == ClientModel.Phase.ON_TRACK) startBrain();
            if (p != ClientModel.Phase.ON_TRACK && brain != null) {
                Log.info("%s part %d: %s", name, brainPart, brain.summary());
                undecodableBefore += brain.undecodable;
                earlyMessages.clear();
                brain = null;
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
        brain.begin(model.myId, model.grid);
        // snapshots and the TRACK event can overtake PART_START on a lossy, reordering network
        for (NetEvent.Message early; (early = earlyMessages.poll()) != null; ) routeToBrain(early);
    }

    /** Game messages received before this part's brain exists (bounded; E-TOOL-3 found these lost). */
    private static final int EARLY_MAX = 64;
    private final java.util.ArrayDeque<NetEvent.Message> earlyMessages = new java.util.ArrayDeque<>();

    private void routeToBrain(NetEvent.Message m) {
        if (m.channel() != Connection.CH_TURN && m.channel() != Connection.CH_REALTIME) return;
        if (brain == null || brainPart < 0) {
            if (earlyMessages.size() == EARLY_MAX) earlyMessages.poll();
            earlyMessages.add(m);
            return;
        }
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
