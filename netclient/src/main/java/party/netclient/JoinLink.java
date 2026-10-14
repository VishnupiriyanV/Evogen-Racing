package party.netclient;

import java.util.List;
import java.util.Locale;

/**
 * Where to join a game, written the ways people share it: an IP ("192.168.1.23"), an address with
 * a port ("192.168.1.23:47001"), a link ("miniparty://192.168.1.23:47001") or a short invite code
 * ("7K3MQ-2PAXB": the IPv4 address and TCP port in Crockford base32, easy to read out loud).
 *
 * An invite may carry a second address, alt: the host's Tailscale (VPN) address, so the same code
 * works for friends on the same Wi-Fi and for friends elsewhere. Joiners try host first, then alt.
 * The link lists both ("miniparty://192.168.1.23,100.101.102.103:47001"); the code grows by seven
 * characters ("7K3MQ-2PAXB-34ZQ0V3").
 */
public record JoinLink(String host, int port, String alt) {
    public static final String SCHEME = "miniparty://";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int CODE_CHARS = 10; // 48 bits (4 address bytes + 2 port bytes), 5 bits per char
    private static final int ALT_CHARS = 7;   // 32 bits of the second address in 35

    public JoinLink(String host, int port) {
        this(host, port, null);
    }

    /** The addresses to try, in order. */
    public List<String> hosts() {
        return alt == null ? List.of(host) : List.of(host, alt);
    }

    public String link() {
        return SCHEME + host + (alt != null ? "," + alt : "") + ":" + port;
    }

    /** The invite code, or null if an address is not IPv4. */
    public String code() {
        long ip = ipv4(host);
        if (ip < 0) return null;
        String s = base32((ip << 16) | (port & 0xFFFF), CODE_CHARS);
        String code = s.substring(0, 5) + "-" + s.substring(5);
        if (alt == null) return code;
        long second = ipv4(alt);
        return second < 0 ? null : code + "-" + base32(second, ALT_CHARS);
    }

    /** True for Tailscale's addresses, 100.64.0.0/10 (the carrier-grade NAT range it borrows). */
    public static boolean isTailscale(String ip) {
        long v = ipv4(ip);
        return v >= 0 && (v >>> 22) == ((100L << 2) | 1);
    }

    private static long ipv4(String text) {
        String[] parts = text.split("\\.");
        if (parts.length != 4) return -1;
        long v = 0;
        for (String p : parts) {
            int b;
            try {
                b = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (b < 0 || b > 255) return -1;
            v = (v << 8) | b;
        }
        return v;
    }

    private static String base32(long v, int chars) {
        char[] out = new char[chars];
        for (int i = chars - 1; i >= 0; i--) {
            out[i] = ALPHABET.charAt((int) (v & 31));
            v >>>= 5;
        }
        return new String(out);
    }

    /** Reads any of the four forms. Throws IllegalArgumentException with a readable message. */
    public static JoinLink parse(String text, int defaultPort) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("Type an address or an invite code");
        if (t.toLowerCase(Locale.ROOT).startsWith(SCHEME)) t = t.substring(SCHEME.length());
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        String compact = t.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        boolean plain = !t.contains(".") && !t.contains(":");
        if (plain && compact.length() == CODE_CHARS) return decodeCode(compact);
        if (plain && compact.length() == CODE_CHARS + ALT_CHARS) {
            JoinLink first = decodeCode(compact.substring(0, CODE_CHARS));
            return new JoinLink(first.host, first.port, dotted(decode(compact.substring(CODE_CHARS))));
        }
        int colon = t.lastIndexOf(':');
        if (colon > 0 && t.indexOf(':') == colon) {
            try {
                int port = Integer.parseInt(t.substring(colon + 1));
                if (port < 1 || port > 65535) throw new IllegalArgumentException("Port out of range: " + port);
                return withHosts(t.substring(0, colon), port);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Not a port: " + t.substring(colon + 1));
            }
        }
        return withHosts(t, defaultPort);
    }

    /** "a" or "a,b" (a link with a second address). */
    private static JoinLink withHosts(String hosts, int port) {
        int comma = hosts.indexOf(',');
        if (comma < 0) return new JoinLink(hosts, port);
        String first = hosts.substring(0, comma).trim(), second = hosts.substring(comma + 1).trim();
        if (first.isEmpty() || second.isEmpty()) throw new IllegalArgumentException("Not an address: " + hosts);
        return new JoinLink(first, port, second);
    }

    private static JoinLink decodeCode(String code) {
        long v = decode(code);
        int port = (int) (v & 0xFFFF);
        return new JoinLink(dotted(v >>> 16), port);
    }

    private static String dotted(long ip) {
        return ((ip >> 24) & 255) + "." + ((ip >> 16) & 255) + "." + ((ip >> 8) & 255) + "." + (ip & 255);
    }

    private static long decode(String code) {
        long v = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            // Crockford: O reads as 0, I and L read as 1
            if (c == 'O') c = '0';
            if (c == 'I' || c == 'L') c = '1';
            int d = ALPHABET.indexOf(c);
            if (d < 0) throw new IllegalArgumentException("Not an invite code: " + code);
            v = (v << 5) | d;
        }
        return v;
    }
}
