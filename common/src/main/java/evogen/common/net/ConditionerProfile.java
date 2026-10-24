package evogen.common.net;

/**
 * One direction's impairments. {@code limitKbps} (0 = unlimited) models a bottleneck link: packets
 * are serialised at that rate behind a drop-tail queue, so an over-full link shows queueing delay
 * first and loss second, as a real home uplink does (E-NET-7 experiment).
 */
public record ConditionerProfile(String name, String label, int oneWayDelayMs, int jitterMs,
                                 int lossPermille, int dupPermille, boolean reorder, int limitKbps) {
    public static final ConditionerProfile PERFECT = new ConditionerProfile("perfect", "perfect", 0, 0, 0, 0, false);
    public static final ConditionerProfile LAN = new ConditionerProfile("lan", "50 ms / 1 %", 25, 5, 10, 0, false);
    public static final ConditionerProfile WIFI = new ConditionerProfile("wifi", "150 ms / 5 %", 75, 15, 50, 5, false);
    public static final ConditionerProfile BAD = new ConditionerProfile("bad", "250 ms / 10 % + reorder", 125, 40, 100, 10, true);

    public static final ConditionerProfile[] ALL = {PERFECT, LAN, WIFI, BAD};

    public ConditionerProfile(String name, String label, int oneWayDelayMs, int jitterMs,
                              int lossPermille, int dupPermille, boolean reorder) {
        this(name, label, oneWayDelayMs, jitterMs, lossPermille, dupPermille, reorder, 0);
    }

    public ConditionerProfile withLimitKbps(int kbps) {
        return new ConditionerProfile(name, label + " @ " + kbps + " kbps", oneWayDelayMs, jitterMs,
                lossPermille, dupPermille, reorder, kbps);
    }

    public boolean isPerfect() {
        return oneWayDelayMs == 0 && jitterMs == 0 && lossPermille == 0 && dupPermille == 0 && limitKbps == 0;
    }

    public ConditionerProfile next() {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].equals(this)) return ALL[(i + 1) % ALL.length];
        }
        return PERFECT;
    }

    /** A preset name, optionally with a bottleneck: {@code lan@48} = the LAN preset limited to 48 kbps. */
    public static ConditionerProfile byName(String name) {
        int at = name.indexOf('@');
        if (at > 0) return byName(name.substring(0, at)).withLimitKbps(Integer.parseInt(name.substring(at + 1)));
        for (ConditionerProfile p : ALL) {
            if (p.name.equalsIgnoreCase(name)) return p;
        }
        throw new IllegalArgumentException("unknown conditioner preset: " + name);
    }
}
