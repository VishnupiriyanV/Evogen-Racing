package evogen.client.overlay;

public final class DebugFlags {
    public boolean netGraph;
    public boolean debug;
    public boolean help;
    /** E-POL-1: draw and follow the server's car instead of the predicted one (experiment 1). */
    public boolean predictionOff;
    /** E-NET-3: inputs repeated in each INPUT_CMD (launch flag --input-redundancy=N, 1..8). */
    public int inputRedundancy = evogen.common.game.race.RaceCodec.DEFAULT_INPUT_REDUNDANCY;
}
