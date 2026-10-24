package evogen.netclient;

import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import evogen.netclient.bot.BotClient;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;
import static org.junit.jupiter.api.Assertions.*;

@Tag("slow")
class ClientServerIT {
    private static final long POLL_NS = 50_000_000L;

    @Test void twoBotsPlayAFullSessionAndReturnToLobby() throws Exception {
        ServerConfig config = ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--laps=1", "--quali-seconds=15", "--seed=7", "--log-dir=build/test-logs"});
        ServerMain.ServerHandle server = ServerMain.startInBackground(config);
        List<BotClient> bots = List.of(
                (new BotClient("127.0.0.1", server.tcpPort(), "Bot A", 1)),
                (new BotClient("127.0.0.1", server.tcpPort(), "Bot B", 2)));
        try {
            bots.forEach(BotClient::start);
            assertTrue(waitFor(10, () -> bots.stream().allMatch(b -> b.phase() == ClientModel.Phase.STANDINGS)),
                    "both bots should reach the standings within 10 s, phases " + phases(bots));
            assertTrue(waitFor(30, () -> bots.stream().allMatch(b -> b.phase() == ClientModel.Phase.ON_TRACK)),
                    "qualifying should start, phases " + phases(bots));
            assertTrue(waitFor(150, () -> bots.stream().allMatch(b -> b.sessionsCompleted() >= 1)),
                    "both bots should finish a session and get back to the lobby, phases " + phases(bots));
        } finally {
            bots.forEach(BotClient::stop);
            server.stop();
        }
    }

    @Test void aSessionWorksWithOneBotTunnelledOverTcp() throws Exception {
        ServerConfig config = ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--laps=1", "--quali-seconds=0", "--seed=9", "--log-dir=build/test-logs"});
        ServerMain.ServerHandle server = ServerMain.startInBackground(config);
        BotClient tcpBot = (new BotClient("127.0.0.1", server.tcpPort(), "Tcp", 3));
        BotClient udpBot = (new BotClient("127.0.0.1", server.tcpPort(), "Udp", 4));
        try {
            tcpBot.start();
            assertTrue(waitFor(10, tcpBot::isJoined));
            tcpBot.setTransportTcp(true);
            udpBot.start();
            assertTrue(waitFor(150, () -> tcpBot.sessionsCompleted() >= 1 && udpBot.sessionsCompleted() >= 1),
                    "session over a TCP tunnel, phases " + phases(List.of(tcpBot, udpBot)));
        } finally {
            tcpBot.stop();
            udpBot.stop();
            server.stop();
        }
    }

    /** E-NET-11: the server binds :: dual-stack, so bots can join over the IPv6 loopback. */
    @Test void botsJoinOverIpv6Loopback() throws Exception {
        ServerConfig config = ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--laps=1", "--quali-seconds=0", "--seed=11", "--log-dir=build/test-logs"});
        ServerMain.ServerHandle server = ServerMain.startInBackground(config);
        List<BotClient> bots = List.of(
                new BotClient("::1", server.tcpPort(), "Six A", 5),
                new BotClient("::1", server.tcpPort(), "Six B", 6));
        try {
            bots.forEach(BotClient::start);
            assertTrue(waitFor(10, () -> bots.stream().allMatch(BotClient::isJoined)), "UDP join over ::1, phases " + phases(bots));
            assertTrue(waitFor(40, () -> bots.stream().allMatch(b -> b.phase() == ClientModel.Phase.ON_TRACK)),
                    "the race starts over IPv6, phases " + phases(bots));
        } finally {
            bots.forEach(BotClient::stop);
            server.stop();
        }
    }

    private static boolean waitFor(int seconds, BooleanSupplier condition) {
        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return true;
            LockSupport.parkNanos(POLL_NS);
        }
        return condition.getAsBoolean();
    }

    private static String phases(List<BotClient> bots) {
        return bots.stream().map(b -> b.name() + "=" + b.phase()).toList().toString();
    }
}
