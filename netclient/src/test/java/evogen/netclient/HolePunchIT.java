package evogen.netclient;

import java.net.InetSocketAddress;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import evogen.common.net.NatFilter;
import evogen.rendezvous.RendezvousServer;
import evogen.server.ServerConfig;
import evogen.server.ServerMain;
import static org.junit.jupiter.api.Assertions.*;

/**
 * E-NET-12 on localhost: host and joiner each sit behind a fake port-restricted cone NAT (inbound
 * datagrams only from endpoints they sent to). A direct join fails; through the rendezvous it works.
 */
@Tag("slow")
class HolePunchIT {
    private static final long ROOM = 0x12345678L;

    private static ServerMain.ServerHandle natHost() throws Exception {
        ServerMain.ServerHandle h = ServerMain.startInBackground(ServerConfig.parse(new String[] {
                "--udp-port=0", "--tcp-port=0", "--calendar=neon", "--seed=5", "--log-dir=build/test-logs"}));
        h.udp().setNatEmulation(new NatFilter());
        return h;
    }

    /** Waits for Joined or a failure; true = joined. */
    private static boolean joins(ClientSession s, int seconds) {
        long deadline = System.nanoTime() + seconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            for (NetEvent e; (e = s.pollEvent()) != null; ) {
                if (e instanceof NetEvent.Joined) return true;
                if (e instanceof NetEvent.ConnectFailed || e instanceof NetEvent.Rejected) return false;
            }
            LockSupport.parkNanos(20_000_000L);
        }
        return false;
    }

    @Test void behindTwoNatsADirectJoinFails() throws Exception {
        ServerMain.ServerHandle host = natHost();
        ClientSession joiner = new ClientSession(1);
        joiner.setNatEmulation(new NatFilter());
        try {
            joiner.connect("127.0.0.1", host.tcpPort(), "Direct", 0, true, 0);
            assertFalse(joins(joiner, 8), "the host's NAT drops the JOIN_REQ: it never sent to the joiner");
            assertEquals(0, host.udp().punchesSent);
        } finally {
            joiner.abort();
            host.stop();
        }
    }

    @Test void behindTwoNatsTheRendezvousLetsThemJoin() throws Exception {
        try (RendezvousServer rv = new RendezvousServer(0)) {
            rv.start();
            ServerMain.ServerHandle host = natHost();
            ClientSession joiner = new ClientSession(2);
            joiner.setNatEmulation(new NatFilter());
            try {
                InetSocketAddress rvAddr = new InetSocketAddress("127.0.0.1", rv.port());
                host.enableRendezvous(rvAddr, ROOM);
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (host.udp().publicAddress() == null && System.nanoTime() < deadline) LockSupport.parkNanos(10_000_000L);
                assertNotNull(host.udp().publicAddress(), "host registered and learned its public address");

                JoinLink link = JoinLink.online("127.0.0.1", rv.port(), ROOM);
                JoinLink parsed = JoinLink.parse(link.code(), 1);
                long t0 = System.nanoTime();
                joiner.connect(parsed.host(), parsed.port(), "Punched", 0, true, 0);
                assertTrue(joins(joiner, 10), "joined through two fake NATs");
                System.out.printf("  online join via rendezvous: %d ms, host punches %d, relays %d%n",
                        (System.nanoTime() - t0) / 1_000_000, host.udp().punchesSent, rv.relays);
                assertEquals(1, rv.relays, "lobby went through the TCP relay");
                assertTrue(host.udp().punchesSent >= 3);
            } finally {
                joiner.abort();
                host.stop();
            }
        }
    }

    @Test void anUnknownRoomFailsFast() throws Exception {
        try (RendezvousServer rv = new RendezvousServer(0)) {
            rv.start();
            ClientSession joiner = new ClientSession(3);
            try {
                JoinLink link = JoinLink.online("127.0.0.1", rv.port(), 99);
                joiner.connect(link.host(), link.port(), "Lost", 0, true, 0);
                long t0 = System.nanoTime();
                assertFalse(joins(joiner, 5));
                assertTrue(System.nanoTime() - t0 < 2_000_000_000L, "NOT_FOUND answers at once");
            } finally {
                joiner.abort();
            }
        }
    }
}
