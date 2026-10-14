package party.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Disposable;
import java.util.EnumMap;
import java.util.Map;
import party.common.util.Log;

/** Sound effects and music. Missing files are silent. */
public final class Audio implements Disposable {
    private static final float FADE_SECONDS = 0.5f;

    private final Settings settings;
    private final Map<Sfx, Sound> sounds = new EnumMap<>(Sfx.class);
    private final Map<Sfx, Boolean> missing = new EnumMap<>(Sfx.class);
    private Music music, fadingOut;
    private String musicPath;
    private float fade = 1f;

    public Audio(Settings settings) {
        this.settings = settings;
    }

    public void play(Sfx s) {
        play(s, 1f, MathUtils.random(0.95f, 1.05f));
    }

    public void play(Sfx s, float volume, float pitch) {
        Sound sound = sound(s);
        if (sound != null) sound.play(volume * settings.sfxVolume() * settings.masterVolume(), pitch, 0);
    }

    private Sound sound(Sfx s) {
        if (missing.containsKey(s)) return null;
        Sound sound = sounds.get(s);
        if (sound != null) return sound;
        if (!Gdx.files.internal(s.path).exists()) {
            missing.put(s, true);
            Log.info("[Assets] missing: %s (silent)", s.path);
            return null;
        }
        try {
            sound = Gdx.audio.newSound(Gdx.files.internal(s.path));
        } catch (RuntimeException e) {
            Log.warn("cannot load %s: %s", s.path, e.getMessage());
            missing.put(s, true);
            return null;
        }
        sounds.put(s, sound);
        return sound;
    }

    /** Crossfades to a looping track; null stops the music. */
    public void music(String path) {
        if (path != null && path.equals(musicPath)) return;
        musicPath = path;
        if (fadingOut != null) fadingOut.dispose();
        fadingOut = music;
        music = null;
        if (path != null && Gdx.files.internal(path).exists()) {
            music = Gdx.audio.newMusic(Gdx.files.internal(path));
            music.setLooping(true);
            music.setVolume(0);
            music.play();
        }
        fade = 0;
    }

    public void update(float delta) {
        if (fade >= 1f) return;
        fade = Math.min(1f, fade + delta / FADE_SECONDS);
        float target = settings.musicVolume() * settings.masterVolume();
        if (music != null) music.setVolume(target * fade);
        if (fadingOut != null) {
            fadingOut.setVolume(target * (1 - fade));
            if (fade >= 1f) {
                fadingOut.dispose();
                fadingOut = null;
            }
        }
    }

    public void refreshVolume() {
        if (music != null) music.setVolume(settings.musicVolume() * settings.masterVolume());
    }

    @Override
    public void dispose() {
        sounds.values().forEach(Sound::dispose);
        if (music != null) music.dispose();
        if (fadingOut != null) fadingOut.dispose();
    }
}
