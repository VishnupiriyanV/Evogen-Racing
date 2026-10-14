package party.netclient;

import java.util.Locale;

/**
 * Where to join a game, written the ways people share it: an IP ("192.168.1.23"), an address with
 * a port ("192.168.1.23:47001"), a link ("miniparty://192.168.1.23:47001") or a short invite code
 * ("7K3MQ-2PAXB": the IPv4 address and TCP port in Crockford base32, easy to read out loud).
 */
public record JoinLink(String host, int port) {
    public static final String SCHEME = "miniparty://";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int CODE_CHARS = 10; // 48 bits (4 address bytes + 2 port bytes), 5 bits per char

    public String link() {
        return SCHEME + host + ":" + port;
    }

    /** The invite code, or null if the host is not an IPv4 address. */
    public String code() {
        String[] parts = host.split("\\.");
        if (parts.length != 4) return null;
        long v = 0;
        for (String p : parts) {
            int b;
            try {
                b = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return null;
            }
            if (b < 0 || b > 255) return null;
            v = (v << 8) | b;
        }
        v = (v << 16) | (port & 0xFFFF);
        char[] out = new char[CODE_CHARS];
        for (int i = CODE_CHARS - 1; i >= 0; i--) {
            out[i] = ALPHABET.charAt((int) (v & 31));
            v >>>= 5;
        }
        String s = new String(out);
        return s.substring(0, 5) + "-" + s.substring(5);
    }

    /** Reads any of the four forms. Throws IllegalArgumentException with a readable message. */
    public static JoinLink parse(String text, int defaultPort) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("Type an address or an invite code");
        if (t.toLowerCase(Locale.ROOT).startsWith(SCHEME)) t = t.substring(SCHEME.length());
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        String compact = t.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        if (compact.length() == CODE_CHARS && !t.contains(".") && !t.contains(":")) return decodeCode(compact);
        int colon = t.lastIndexOf(':');
        if (colon > 0 && t.indexOf(':') == colon) {
            try {
                int port = Integer.parseInt(t.substring(colon + 1));
                if (port < 1 || port > 65535) throw new IllegalArgumentException("Port out of range: " + port);
                return new JoinLink(t.substring(0, colon), port);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Not a port: " + t.substring(colon + 1));
            }
        }
        return new JoinLink(t, defaultPort);
    }

    private static JoinLink decodeCode(String code) {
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
        int port = (int) (v & 0xFFFF);
        long ip = v >>> 16;
        String host = ((ip >> 24) & 255) + "." + ((ip >> 16) & 255) + "." + ((ip >> 8) & 255) + "." + (ip & 255);
        return new JoinLink(host, port);
    }
}
