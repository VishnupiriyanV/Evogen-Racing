package evogen.client.games.race;

import evogen.client.services.Audio;
import evogen.client.services.Sfx;

/**
 * The player's engine note. Three recorded RPM layers (low / mid / high) play together and are
 * crossfaded by speed, so no single loop has to be pitched far enough to sound chipmunked. When any
 * layer file is missing it falls back to the single {@code engine.ogg} pitched across the whole range.
 */
final class EngineSound {
    static final int LOW = 0, MID = 1, HIGH = 2;
    private static final Sfx[] LAYERS = {Sfx.ENGINE_LOW, Sfx.ENGINE_MID, Sfx.ENGINE_HIGH};
    /** Speed band (fraction of CarSim.MAX_SPEED) each layer covers; neighbours overlap by 10 %. */
    private static final float[] BAND_FROM = {0f, 0.30f, 0.70f};
    private static final float[] BAND_TO = {0.40f, 0.80f, 1.30f};
    private static final float LAYER_PITCH_MIN = 0.8f, LAYER_PITCH_MAX = 1.3f;
    private static final float SINGLE_IDLE_PITCH = 0.6f, SINGLE_PITCH_RANGE = 1.25f;
    private static final float HALF_PI = (float) (Math.PI / 2);

    private final Audio audio;
    private final long[] ids = {-1, -1, -1};
    private long singleId = -1;
    private boolean started, layered;
    private float smoothSpeed;

    EngineSound(Audio audio) {
        this.audio = audio;
    }

    /** speed 0..1.5 of MAX_SPEED; volume 0..1 before settings; k = smoothing factor for this frame. */
    void update(float speed, float volume, float k) {
        if (!started) start();
        smoothSpeed += (speed - smoothSpeed) * k;
        if (layered) {
            for (int i = 0; i < LAYERS.length; i++) {
                audio.shapeLoop(LAYERS[i], ids[i], volume * weight(i, smoothSpeed), pitch(i, smoothSpeed));
            }
        } else {
            audio.shapeLoop(Sfx.ENGINE, singleId, volume, SINGLE_IDLE_PITCH + SINGLE_PITCH_RANGE * smoothSpeed);
        }
    }

    private void start() {
        started = true;
        layered = true;
        for (int i = 0; i < LAYERS.length; i++) {
            ids[i] = audio.loop(LAYERS[i]);
            if (ids[i] < 0) layered = false;
        }
        if (layered) return;
        for (int i = 0; i < LAYERS.length; i++) {
            audio.stopLoop(LAYERS[i], ids[i]);
            ids[i] = -1;
        }
        singleId = audio.loop(Sfx.ENGINE);
    }

    /**
     * Equal-power crossfade: in each 10 % overlap one layer rises on a sine while the other falls on a
     * cosine, so the summed loudness stays constant and the hand-over is not heard as a dip.
     */
    static float weight(int layer, float speed) {
        float w = 1f;
        if (layer > LOW) w = Math.min(w, rise(speed, BAND_FROM[layer], BAND_TO[layer - 1]));
        if (layer < HIGH) w = Math.min(w, fall(speed, BAND_FROM[layer + 1], BAND_TO[layer]));
        return w;
    }

    /** Each layer sweeps 0.8–1.3 across its own band, never further. */
    static float pitch(int layer, float speed) {
        float t = clamp01((speed - BAND_FROM[layer]) / (BAND_TO[layer] - BAND_FROM[layer]));
        return LAYER_PITCH_MIN + (LAYER_PITCH_MAX - LAYER_PITCH_MIN) * t;
    }

    private static float rise(float s, float from, float to) {
        return (float) Math.sin(clamp01((s - from) / (to - from)) * HALF_PI);
    }

    private static float fall(float s, float from, float to) {
        return (float) Math.cos(clamp01((s - from) / (to - from)) * HALF_PI);
    }

    private static float clamp01(float v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    void stop() {
        for (int i = 0; i < LAYERS.length; i++) audio.stopLoop(LAYERS[i], ids[i]);
        audio.stopLoop(Sfx.ENGINE, singleId);
    }
}
