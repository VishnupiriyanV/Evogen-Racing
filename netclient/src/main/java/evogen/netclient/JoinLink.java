package party.netclient;

import java.util.List;
import java.util.Locale;

public record JoinLink(String host, int port, String alt) {
    public static final String SCHEME = "miniparty://";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int CODE_CHARS = 10;
    private static final int ALT_CHARS = 7;

    public JoinLink(String host, int port) {
        this(host, port, null);
    }

    public List<String> hosts() {
        return alt == null ? List.of(host) : List.of(host, alt);
    }

    public String link() {
        return SCHEME + host + (alt != null ? "," + alt : "") + ":" + port;
    }

    public String code() {
        long ip = ipv4(host);
        if (ip < 0) return null;
        String s = base32((ip << 16) | (port & 0xFFFF), CODE_CHARS);
        String code = s.substring(0, 5) + "-" + s.substring(5);
        if (alt == null) return code;
        long second = ipv4(alt);
        return second < 0 ? null : code + "-" + base32(second, ALT_CHARS);
    }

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
            if (c == 'O') c = '0';
            if (c == 'I' || c == 'L') c = '1';
            int d = ALPHABET.indexOf(c);
            if (d < 0) throw new IllegalArgumentException("Not an invite code: " + code);
            v = (v << 5) | d;
        }
        return v;
    }
}
