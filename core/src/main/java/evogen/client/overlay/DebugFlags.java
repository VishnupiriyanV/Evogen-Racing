package evogen.client.overlay;

public final class DebugFlags {
    public boolean netGraph;
    public boolean debug;
    public boolean help;
    /** Draw and follow the server's car instead of the predicted one (experiment 1). */
    public boolean predictionOff;
    /** Inputs repeated in each INPUT_CMD (launch flag --input-redundancy=N, 1..8). */
    /** Start races in the cockpit camera (launch flag --cockpit). */
    public boolean cockpitCamera;
    public int inputRedundancy = evogen.common.game.race.RaceCodec.DEFAULT_INPUT_REDUNDANCY;
}
