package party.common.game.hunt;

public final class HuntSnapshot {
    public int serverTick;
    public int baselineTick;
    public int phase;
    public int ticksLeft;
    public int lastProcessed;
    public int role;
    public int hunterId;
    public int scanCooldown;
    public int scanTicks;
    public int aliveMask;
    public final HuntState own = new HuntState();
    public int count;
    public final int[] ids = new int[HuntCodec.MAX_PLAYERS];
    public final int[] qx = new int[HuntCodec.MAX_PLAYERS];
    public final int[] qy = new int[HuntCodec.MAX_PLAYERS];
    public final int[] qh = new int[HuntCodec.MAX_PLAYERS];
    public final int[] flags = new int[HuntCodec.MAX_PLAYERS];

    public int indexOf(int playerId) {
        for (int i = 0; i < count; i++) if (ids[i] == playerId) return i;
        return -1;
    }

    public boolean isAlive(int playerId) {
        return (aliveMask & (1 << playerId)) != 0;
    }

    public int hidersLeft() {
        int n = Integer.bitCount(aliveMask);
        return (aliveMask & (1 << hunterId)) != 0 ? n - 1 : n;
    }
}
