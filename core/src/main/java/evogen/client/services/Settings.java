package evogen.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Preferences;

public final class Settings {
    private static final String NAME = "name", HOST = "host", AVATAR = "avatar";
    private static final String MASTER = "masterVolume", MUSIC = "musicVolume", SFX = "sfxVolume";
    private static final String FULLSCREEN = "fullscreen";
    private static final String TOKEN = "lastToken", TOKEN_HOST = "lastTokenHost";
    private static final String CALENDAR = "hostCalendar", ALL_TRACKS = "1,2,3";
    private static final String TIME = "hostTime", NIGHT = "night";

    private final Preferences prefs = Gdx.app.getPreferences("evogen-racing");

    public String name() { return prefs.getString(NAME, "Player"); }
    public String host() { return prefs.getString(HOST, "127.0.0.1"); }
    public int avatar() { return prefs.getInteger(AVATAR, 0); }
    public float masterVolume() { return prefs.getFloat(MASTER, 1f); }
    public float musicVolume() { return prefs.getFloat(MUSIC, 0.5f); }
    public float sfxVolume() { return prefs.getFloat(SFX, 0.8f); }

    public void setPlayer(String name, String host, int avatar) {
        prefs.putString(NAME, name).putString(HOST, host).putInteger(AVATAR, avatar).flush();
    }

    public String hostCalendar() { return prefs.getString(CALENDAR, ALL_TRACKS); }

    public void setHostCalendar(String csv) { prefs.putString(CALENDAR, csv).flush(); }

    /** The server's --time value for games this client hosts: night, day, dusk or random. */
    public String hostTime() { return prefs.getString(TIME, NIGHT); }

    public void setHostTime(String time) { prefs.putString(TIME, time).flush(); }

    public boolean fullscreen() { return prefs.getBoolean(FULLSCREEN, false); }
    public void setFullscreen(boolean on) { prefs.putBoolean(FULLSCREEN, on).flush(); }

    /** A rebound driving key ({@link evogen.client.input.KeyBindings}); {@code def} when never set. */
    public int key(String control, int def) { return prefs.getInteger("key." + control, def); }
    public void setKey(String control, int key) { prefs.putInteger("key." + control, key).flush(); }

    public void setMasterVolume(float v) { prefs.putFloat(MASTER, v).flush(); }
    public void setMusicVolume(float v) { prefs.putFloat(MUSIC, v).flush(); }
    public void setSfxVolume(float v) { prefs.putFloat(SFX, v).flush(); }

    public void saveToken(String host, long token) {
        prefs.putLong(TOKEN, token).putString(TOKEN_HOST, host).flush();
    }

    public long tokenFor(String host) {
        return host.equals(prefs.getString(TOKEN_HOST, "")) ? prefs.getLong(TOKEN, 0) : 0;
    }
}
