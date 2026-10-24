package evogen.common.net;

public final class Ports {
    public static final int UDP = 47000;
    public static final int TCP = 47001;
    /** E-NET-13 LAN discovery (DISCOVER broadcast / ANNOUNCE reply). */
    public static final int DISCOVERY = 47002;
    /** E-NET-12 rendezvous helper: UDP for register/lookup, TCP (same number) relays the lobby. */
    public static final int RENDEZVOUS = 47010;

    private Ports() {}
}
