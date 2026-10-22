package evogen.client.services;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Disposable;
import java.util.EnumMap;
import java.util.Map;
import evogen.common.util.Log;

public final class Audio implements Disposable {
    private static final float FADE_SECONDS = 0.5f;

    private final Settings settings;
    private final Map<Sfx, Sound> sounds = new EnumMap<>(Sfx.class);
    private final Map<Sfx, Boolean> missing = new EnumMap<>(Sfx.class);
    private Music music, fadingOut;
    private String musicPath;
    private float fade = 1f;
    private float duck = 1f;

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

    /** Starts a looping sound at zero volume and returns its handle, or -1 when the file is missing. */
    public long loop(Sfx s) {
        Sound sound = sound(s);
        return sound == null ? -1 : sound.loop(0f);
    }

    /** volume 0..1 before the player's settings; pitch 0.5..2 (libGDX's range). */
    public void shapeLoop(Sfx s, long id, float volume, float pitch) {
        Sound sound = id < 0 ? null : sounds.get(s);
        if (sound == null) return;
        sound.setVolume(id, volume * settings.sfxVolume() * settings.masterVolume());
        sound.setPitch(id, MathUtils.clamp(pitch, 0.5f, 2f));
    }

    public void stopLoop(Sfx s, long id) {
        Sound sound = id < 0 ? null : sounds.get(s);
        if (sound != null) sound.stop(id);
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
        float target = musicTarget();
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
        if (music != null) music.setVolume(musicTarget() * fade);
    }

    /** Lowers the music under the engine while on track (1 = full volume). */
    public void duckMusic(float level) {
        duck = level;
        refreshVolume();
    }

    private float musicTarget() {
        return settings.musicVolume() * settings.masterVolume() * duck;
    }

    @Override
    public void dispose() {
        sounds.values().forEach(Sound::dispose);
        if (music != null) music.dispose();
        if (fadingOut != null) fadingOut.dispose();
    }
}
