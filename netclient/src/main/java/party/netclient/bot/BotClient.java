package party.netclient.bot;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.net.Connection;
import party.common.util.Log;
import party.netclient.ClientModel;
import party.netclient.ClientSession;
import party.netclient.NetEvent;

/**
 * A headless player: one ClientSession plus a 30 Hz thread that readies up in the lobby and hands
 * game messages to the brain for the running game. Uses the same protocol code as the real client.
 */
public final class BotClient {
    private static final long READY_MIN_NS = 500_000_000L;
    private static final long READY_MAX_NS = 1_500_000_000L;

    private final String host;
    private final int tcpPort;
    private final String name;
    private final SplittableRandom random;
    private final Map<MinigameId, Supplier<BotBrain>> brains = new EnumMap<>(MinigameId.class);
    private final Actions actions = new Actions();

    private volatile ClientSession session;
    private volatile ClientModel model = new ClientModel();
    private volatile boolean running;
    private volatile int sessionsCompleted;
    private volatile ClientModel.Phase phase = ClientModel.Phase.CONNECTING;
    private Thread thread;
    private BotBrain brain;
    private MinigameId brainGame;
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

    public void registerBrain(MinigameId id, Supplier<BotBrain> factory) {
        brains.put(id, factory);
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
    public void setTransportTcp(boolean on) { session.setTransportTcp(on); }
    public boolean isJoined() { return session.isJoined(); }
    public ClientModel.Phase phase() { return phase; }
    public String name() { return name; }

    /**
     * Pretend the network died: drop both sockets without a goodbye, wait, then come back with
     * the old token (the server should give us the same seat).
     */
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
            // start the brain right away: the game's first messages can arrive in this same batch
            if (model.phase == ClientModel.Phase.GAME && lastPhase != ClientModel.Phase.GAME) onPhase(now);
            if (e instanceof NetEvent.Message m) routeToBrain(m);
            if (e instanceof NetEvent.Rejected r) Log.warn("%s rejected: %s", name, r.reason());
            if (e instanceof NetEvent.ConnectFailed f) Log.warn("%s: %s", name, f.reason());
        }
        onPhase(now);
        if (brain != null && model.phase == ClientModel.Phase.GAME) brain.onTick(actions);
    }

    private void onPhase(long now) {
        ClientModel.Phase p = model.phase;
        if (p != lastPhase) {
            if (p == ClientModel.Phase.LOBBY && lastPhase == ClientModel.Phase.FINAL) sessionsCompleted++;
            if (p == ClientModel.Phase.GAME) startBrain();
            if (p != ClientModel.Phase.GAME) brain = null;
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
            readyAtNs = Long.MAX_VALUE; // wait for the lobby state to confirm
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
        brainGame = model.currentGame;
        Supplier<BotBrain> f = brainGame == null ? null : brains.get(brainGame);
        brain = f != null ? f.get() : new StubBotBrain();
        brain.begin(model, model.myId, model.seatPlayerIds, model.phaseDurationTicks);
    }

    private void routeToBrain(NetEvent.Message m) {
        if (brain == null || brainGame == null) return;
        if (m.channel() != Connection.CH_TURN && m.channel() != Connection.CH_REALTIME) return;
        ByteBuffer b = ByteBuffer.wrap(m.body());
        if (!b.hasRemaining() || (b.get() & 0xFF) != brainGame.code) return;
        brain.onMessage(m.type(), b, actions);
    }

    private final class Actions implements BotActions {
        @Override
        public void sendReliable(int channel, int type, byte[] body, int len) {
            session.sendReliable(channel, type, Arrays.copyOf(body, len));
        }

        @Override
        public void sendInput(byte[] body, int len) {
            session.sendInput(Arrays.copyOf(body, len));
        }

        @Override public SplittableRandom random() { return random; }
        @Override public long nowNanos() { return System.nanoTime(); }
    }

}
