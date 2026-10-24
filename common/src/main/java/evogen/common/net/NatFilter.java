package evogen.common.net;

import java.net.SocketAddress;
import java.util.HashSet;
import java.util.Set;

/**
 * E-NET-12 test aid: the inbound filtering of a port-restricted cone NAT. A datagram from a remote
 * endpoint is let in only after this side has sent to that exact endpoint. With it on at both ends, a
 * direct join fails on localhost exactly as it does between two home routers, and only hole punching
 * makes it work. Off (null) in normal runs.
 */
public final class NatFilter {
    private final Set<SocketAddress> opened = new HashSet<>();
    public long dropped;

    public synchronized void onSend(SocketAddress to) {
        opened.add(to);
    }

    public synchronized boolean allows(SocketAddress from) {
        if (opened.contains(from)) return true;
        dropped++;
        return false;
    }
}
