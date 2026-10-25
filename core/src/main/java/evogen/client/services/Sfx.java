package evogen.client.services;

public enum Sfx {
    HOVER("hover"), SELECT("select"), BACK("back"),
    READY("ready"), COUNTDOWN("countdown"), GO("go"),
    COIN("coin"), THUD("thud"),
    FINISH("finish"), CHECKPOINT("checkpoint"),
    ENGINE("engine"), TYRE("tyre"),
    ENGINE_LOW("engine_low"), ENGINE_MID("engine_mid"), ENGINE_HIGH("engine_high"),
    WIN("win_jingle"), LOSE("lose_jingle"),
    RAIN("rain");

    public final String path;

    Sfx(String name) {
        this.path = AssetPaths.sfx(name);
    }
}
