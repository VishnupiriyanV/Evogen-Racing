package party.netclient.bot;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import party.common.net.Ports;
import party.common.util.Log;
import party.netclient.ClientModel;

/** Runs headless bots: BotMain <host> <count> [--reconnect-test] [--tcp-port=N]. */
public final class BotMain {
    private static final long RECONNECT_DROP_NS = 3_000_000_000L;
    private static final long POLL_NS = 100_000_000L;

    private BotMain() {}

    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("usage: BotMain <host> <count> [--reconnect-test] [--tcp-port=N]");
            return;
        }
        String host = args[0];
        int count = Integer.parseInt(args[1]);
        boolean reconnectTest = false;
        int tcpPort = Ports.TCP;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("--reconnect-test")) reconnectTest = true;
            else if (args[i].startsWith("--tcp-port=")) tcpPort = Integer.parseInt(args[i].substring(11));
        }

        List<BotClient> bots = new ArrayList<>();
        long seed = System.nanoTime();
        for (int i = 0; i < count; i++) {
            BotClient bot = BotBrains.registerAll(new BotClient(host, tcpPort, "Bot " + (i + 1), seed + i));
            bot.start();
            bots.add(bot);
        }
        Log.info("%d bots connecting to %s:%d", count, host, tcpPort);
        if (reconnectTest && !bots.isEmpty()) runReconnectTest(bots.get(0));
        while (true) LockSupport.parkNanos(Long.MAX_VALUE);
    }

    /** Waits for the first minigame, then drops the bot's sockets for 3 s. */
    private static void runReconnectTest(BotClient bot) {
        while (bot.phase() != ClientModel.Phase.GAME) LockSupport.parkNanos(POLL_NS);
        bot.dropAndReconnect(RECONNECT_DROP_NS);
    }
}
