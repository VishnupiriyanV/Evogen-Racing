package party.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Preferences;

/** Remembered player settings, in libGDX Preferences "miniparty". */
public final class Settings {
    private static final String NAME = "name", HOST = "host", AVATAR = "avatar";
    private static final String MASTER = "masterVolume", MUSIC = "musicVolume", SFX = "sfxVolume";
    private static final String TOKEN = "lastToken", TOKEN_HOST = "lastTokenHost";

    private final Preferences prefs = Gdx.app.getPreferences("miniparty");

    public String name() { return prefs.getString(NAME, "Player"); }
    public String host() { return prefs.getString(HOST, "127.0.0.1"); }
    public int avatar() { return prefs.getInteger(AVATAR, 0); }
    public float masterVolume() { return prefs.getFloat(MASTER, 1f); }
    public float musicVolume() { return prefs.getFloat(MUSIC, 0.5f); }
    public float sfxVolume() { return prefs.getFloat(SFX, 0.8f); }

    public void setPlayer(String name, String host, int avatar) {
        prefs.putString(NAME, name).putString(HOST, host).putInteger(AVATAR, avatar).flush();
    }

    public void setMasterVolume(float v) { prefs.putFloat(MASTER, v).flush(); }
    public void setMusicVolume(float v) { prefs.putFloat(MUSIC, v).flush(); }
    public void setSfxVolume(float v) { prefs.putFloat(SFX, v).flush(); }

    /** The seat token for reconnecting after a crash or relaunch. */
    public void saveToken(String host, long token) {
        prefs.putLong(TOKEN, token).putString(TOKEN_HOST, host).flush();
    }

    public long tokenFor(String host) {
        return host.equals(prefs.getString(TOKEN_HOST, "")) ? prefs.getLong(TOKEN, 0) : 0;
    }
}
