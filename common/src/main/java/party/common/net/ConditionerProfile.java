package party.common.net;

/**
 * Network impairment preset (docs/03 §7). Loss and duplication are in permille so common stays
 * free of floating point: 10 permille = 1 %.
 */
public record ConditionerProfile(String name, String label, int oneWayDelayMs, int jitterMs,
                                 int lossPermille, int dupPermille, boolean reorder) {
    public static final ConditionerProfile PERFECT = new ConditionerProfile("perfect", "perfect", 0, 0, 0, 0, false);
    public static final ConditionerProfile LAN = new ConditionerProfile("lan", "50 ms / 1 %", 25, 5, 10, 0, false);
    public static final ConditionerProfile WIFI = new ConditionerProfile("wifi", "150 ms / 5 %", 75, 15, 50, 5, false);
    public static final ConditionerProfile BAD = new ConditionerProfile("bad", "250 ms / 10 % + reorder", 125, 40, 100, 10, true);

    public static final ConditionerProfile[] ALL = {PERFECT, LAN, WIFI, BAD};

    public boolean isPerfect() {
        return oneWayDelayMs == 0 && jitterMs == 0 && lossPermille == 0 && dupPermille == 0;
    }

    /** The preset after this one, wrapping around (F5 cycles through them). */
    public ConditionerProfile next() {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].equals(this)) return ALL[(i + 1) % ALL.length];
        }
        return PERFECT;
    }

    /** Looks a preset up by name ("perfect", "lan", "wifi", "bad"), case-insensitive. */
    public static ConditionerProfile byName(String name) {
        for (ConditionerProfile p : ALL) {
            if (p.name.equalsIgnoreCase(name)) return p;
        }
        throw new IllegalArgumentException("unknown conditioner preset: " + name);
    }
}
