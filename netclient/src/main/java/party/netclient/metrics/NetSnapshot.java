package party.netclient.metrics;

/**
 * What the netgraph shows, frozen at one sample. Published by the net thread through a volatile
 * field, so it must stay immutable: the history arrays are private copies, oldest first.
 */
public record NetSnapshot(
        float rttMs, float rttVarMs, float jitterMs,
        float lossInPct, float lossOutPct,
        float bytesInPerSec, float bytesOutPerSec,
        float pktsInPerSec, float pktsOutPerSec,
        long resends, long dupes, long outOfOrder,
        String presetLabel, boolean tcp,
        float[] rttHistory, float[] jitterHistory,
        float[] lossInHistory, float[] lossOutHistory,
        float[] bytesInHistory, float[] bytesOutHistory) {

    public static final NetSnapshot EMPTY = new NetSnapshot(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            "perfect", false, new float[0], new float[0], new float[0], new float[0], new float[0], new float[0]);
}
