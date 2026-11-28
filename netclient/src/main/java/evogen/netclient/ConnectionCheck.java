package evogen.netclient;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import evogen.common.net.Ports;

/**
 * Finds out why a join fails, step by step: is the address valid, does the lobby answer on TCP, and do game
 * packets get through on UDP. The UDP step is a short spectator visit through a real {@link ClientSession}, because
 * the server only answers UDP from a client the lobby has admitted. Blocking: run it off the render thread.
 */
public final class ConnectionCheck {
    public enum Outcome { OK, FAILED, NOT_TESTED }

    public record Line(String label, Outcome outcome, String detail) {}

    /** The steps in order, a one-line verdict and what to do about it. */
    public record Report(List<Line> lines, boolean ok, String verdict, String fix) {}

    static final int TCP_TIMEOUT_MS = 3000;
    /** A little longer than the session's own join timeout, so its verdict arrives first. */
    static final long UDP_WAIT_NS = ClientSession.CONNECT_TIMEOUT_NS + 1_500_000_000L;
    private static final long POLL_MS = 50;
    static final String CHECK_NAME = "Connection check";

    static final String FIX_FIREWALL_TCP = "On the host, allow TCP " + Ports.TCP + " and UDP " + Ports.UDP
            + " through the firewall (Windows: tick Private and Public in the firewall prompt, or see the README). "
            + "If the firewall is open, the network may keep devices apart (campus or guest Wi-Fi): try a phone "
            + "hotspot or Tailscale.";
    static final String FIX_FIREWALL_UDP = "The lobby answered, but game packets are blocked. On the host, allow UDP "
            + Ports.UDP + " through the firewall (Windows: tick Private and Public in the firewall prompt, or see the "
            + "README).";

    private ConnectionCheck() {}

    public static Report run(String target, int defaultTcpPort) {
        List<Line> lines = new ArrayList<>();
        JoinLink link;
        try {
            link = JoinLink.parse(target, defaultTcpPort);
        } catch (IllegalArgumentException e) {
            lines.add(new Line("Address", Outcome.FAILED, e.getMessage()));
            return finish(lines, "That is not an address or invite code.", "Paste the host's invite code or IP address.");
        }
        if (link.isOnline()) {
            lines.add(new Line("Address", Outcome.OK, "online invite"));
            lines.add(new Line("Lobby (TCP)", Outcome.NOT_TESTED, "through the rendezvous"));
            return udpStep(lines, link.host(), link.port());
        }

        String reached = null;
        String tcpProblem = null, tcpFix = null;
        for (String host : link.hosts()) {
            InetAddress address;
            try {
                address = InetAddress.getByName(host);
            } catch (UnknownHostException e) {
                tcpProblem = "The address " + host + " cannot be found.";
                tcpFix = "Check the spelling, or paste the host's invite code instead.";
                continue;
            }
            String why = tcpProbe(address, link.port());
            if (why == null) {
                reached = host;
                break;
            }
            tcpProblem = why;
            tcpFix = why.startsWith("Nothing answers")
                    ? "Make sure the host has clicked HOST GAME (or started the server) and that the port is right."
                    : FIX_FIREWALL_TCP;
        }
        if (reached == null) {
            boolean unresolved = tcpProblem != null && tcpProblem.contains("cannot be found");
            lines.add(new Line("Address", unresolved ? Outcome.FAILED : Outcome.OK, String.join(" or ", link.hosts())));
            if (!unresolved) lines.add(new Line("Lobby (TCP " + link.port() + ")", Outcome.FAILED, tcpProblem));
            lines.add(new Line("Game (UDP)", Outcome.NOT_TESTED, "needs the lobby first"));
            return finish(lines, tcpProblem, tcpFix);
        }
        lines.add(new Line("Address", Outcome.OK, reached));
        lines.add(new Line("Lobby (TCP " + link.port() + ")", Outcome.OK, "answers"));
        return udpStep(lines, reached, link.port());
    }

    /** Null when a TCP connection opens; otherwise a sentence saying what happened. */
    static String tcpProbe(InetAddress address, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(address, port), TCP_TIMEOUT_MS);
            return null;
        } catch (ConnectException e) {
            return "Nothing answers on TCP " + port + " at " + address.getHostAddress() + ".";
        } catch (SocketTimeoutException e) {
            return "No reply from " + address.getHostAddress() + " on TCP " + port + " within "
                    + TCP_TIMEOUT_MS / 1000 + " s: a firewall, or a network that keeps devices apart.";
        } catch (NoRouteToHostException e) {
            return "Cannot reach " + address.getHostAddress() + ": it is not on this network, or the address is wrong.";
        } catch (IOException e) {
            return "Cannot reach " + address.getHostAddress() + ": " + e.getMessage();
        }
    }

    private static Report udpStep(List<Line> lines, String host, int tcpPort) {
        ClientSession session = new ClientSession();
        boolean welcomed = false;
        int udpPort = Ports.UDP;
        String failure = null;
        try {
            session.connectAsSpectator(host, tcpPort, CHECK_NAME, 0, 0);
            long deadline = System.nanoTime() + UDP_WAIT_NS;
            while (System.nanoTime() < deadline) {
                NetEvent e = session.pollEvent();
                if (e == null) {
                    sleep();
                    continue;
                }
                if (e instanceof NetEvent.Welcome w) {
                    welcomed = true;
                    udpPort = w.welcome().udpPort();
                } else if (e instanceof NetEvent.Joined) {
                    lines.add(new Line("Game (UDP " + udpPort + ")", Outcome.OK, "packets get through"));
                    return finish(lines, "The host is reachable: joining should work.",
                            "If joining still fails, the lobby may be full or running another version.");
                } else if (e instanceof NetEvent.Rejected r) {
                    lines.add(new Line("Game (UDP " + udpPort + ")", Outcome.NOT_TESTED, "the lobby said no"));
                    return finish(lines, "The host answered but refused: " + r.reason() + ".",
                            "Ask the host to make room or check that you both run the same version.");
                } else if (e instanceof NetEvent.ConnectFailed f) {
                    failure = f.reason();
                    break;
                } else if (e instanceof NetEvent.Disconnected d) {
                    failure = d.reason();
                    break;
                }
            }
        } finally {
            session.close();
        }
        if (!welcomed) {
            lines.add(new Line("Game (UDP)", Outcome.NOT_TESTED, "the lobby did not finish the handshake"));
            return finish(lines, "The lobby port answered, but not like an Evogen Racing host"
                    + (failure != null ? " (" + failure + ")." : "."),
                    "Check that the address points at the host and that you both run the same version.");
        }
        lines.add(new Line("Game (UDP " + udpPort + ")", Outcome.FAILED, "no reply to game packets"));
        return finish(lines, "Game packets (UDP " + udpPort + ") get no reply.", FIX_FIREWALL_UDP);
    }

    private static Report finish(List<Line> lines, String verdict, String fix) {
        boolean ok = lines.stream().noneMatch(l -> l.outcome() == Outcome.FAILED)
                && lines.stream().anyMatch(l -> l.label().startsWith("Game") && l.outcome() == Outcome.OK);
        return new Report(List.copyOf(lines), ok, verdict, fix);
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
