package party.common.game.roulette;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class RouletteRng {
    private RouletteRng() {}

    public static final int CHAMBERS = 6;
    public static final int SEED_BYTES = 32;
    public static final int NONCE_BYTES = 16;
    public static final int MAX_SEATS = 4;

    public static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] p : parts) md.update(p);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] commitOf(byte[] seed) { return sha256(seed); }

    public static boolean verifyCommit(byte[] commit, byte[] seed) {
        return MessageDigest.isEqual(commit, sha256(seed));
    }

    public static byte[] outcome(byte[] seed, int cylinderNo, byte[][] noncesBySeat) {
        byte[][] parts = new byte[2 + MAX_SEATS][];
        parts[0] = seed;
        parts[1] = new byte[]{(byte) cylinderNo};
        for (int i = 0; i < MAX_SEATS; i++) {
            byte[] n = (noncesBySeat != null && i < noncesBySeat.length) ? noncesBySeat[i] : null;
            parts[2 + i] = (n != null) ? n : new byte[NONCE_BYTES];
        }
        return sha256(parts);
    }

    public static int bulletChamber(byte[] outcome) {
        return uniform(sha256(outcome, new byte[]{'B'}), CHAMBERS);
    }

    public static int firstActorIndex(byte[] outcome, int aliveCount) {
        return uniform(sha256(outcome, new byte[]{'F'}), aliveCount);
    }

    public static int spinChamber(byte[] outcome, int k) {
        return uniform(sha256(outcome, new byte[]{'S', (byte) k}), CHAMBERS);
    }

    static int uniform(byte[] hash, int n) {
        if (n <= 0 || n > 256) throw new IllegalArgumentException("n=" + n);
        int limit = 256 - (256 % n);
        byte[] h = hash;
        while (true) {
            for (byte b : h) {
                int v = b & 0xFF;
                if (v < limit) return v % n;
            }
            h = sha256(h);
        }
    }
}
