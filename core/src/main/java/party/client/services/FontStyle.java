package party.client.services;

/** Every text style in the game (docs/05 §4). */
public enum FontStyle {
    TITLE_96(AssetPaths.FONT_TITLE, 96, true),
    TITLE_64(AssetPaths.FONT_TITLE, 64, true),
    TITLE_48(AssetPaths.FONT_TITLE, 48, true),
    TITLE_32(AssetPaths.FONT_TITLE, 32, true),
    BUTTON_24(AssetPaths.FONT_TITLE, 24, false),
    BODY_20(AssetPaths.FONT_BODY, 20, false),
    BODY_16(AssetPaths.FONT_BODY, 16, false),
    RACE_96(AssetPaths.FONT_RACE, 96, true),
    RACE_24(AssetPaths.FONT_RACE, 24, false),
    MONO_14(AssetPaths.FONT_MONO, 14, false);

    public final String file;
    public final int virtualSize;
    public final boolean title;

    FontStyle(String file, int virtualSize, boolean title) {
        this.file = file;
        this.virtualSize = virtualSize;
        this.title = title;
    }
}
