package party.client.services;

/** Sound effects and their files (docs/05 §10). */
public enum Sfx {
    HOVER("hover"), SELECT("select"), BACK("back"),
    READY("ready"), COUNTDOWN("countdown"), GO("go"),
    TURN("turn"), CLICK("click"), SPIN("spin"), BANG("bang"), VERIFY("verify"),
    TICK("tick"), DIG("dig"), COIN("coin"), THUD("thud"), BOOM("boom"),
    FINISH("finish"), CHECKPOINT("checkpoint"),
    WIN("win_jingle"), LOSE("lose_jingle");

    public final String path;

    Sfx(String name) {
        this.path = AssetPaths.sfx(name);
    }
}
