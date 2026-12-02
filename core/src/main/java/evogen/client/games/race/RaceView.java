package evogen.client.games.race;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import evogen.client.games.GameRenderContext;
import evogen.client.input.DriverInput;
import evogen.client.input.SteeringRamp;
import evogen.client.input.KeyboardDriver;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.client.services.Sfx;
import evogen.client.three.Scene3D;
import evogen.common.game.GameConstants;
import evogen.common.game.PlayerInfo;
import evogen.common.game.SessionCodec;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarCollisions;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.Header;
import evogen.common.game.race.Paddock;
import evogen.common.net.MsgType;
import evogen.netclient.ClientModel;
import evogen.netclient.ServerClock;
import evogen.netclient.race.RacePredictor;
import evogen.netclient.race.InterpDelayController;
import evogen.netclient.race.SnapshotBuffer;
import evogen.netclient.race.TimeDilation;

public final class RaceView {
    private static final int TRAIL = 18;
    private static final int DEFAULT_DELAY_TICKS = 3, MAX_DELAY_TICKS = 12;
    /** Spectators have no input to feel late, so they buy smoothness with a longer buffer (200 ms). */
    private static final int SPECTATOR_DELAY_TICKS = 6;
    private static final float TICK_SECONDS = 1f / GameConstants.TICK_HZ;
    private static final float MS_PER_TICK = 1000f / GameConstants.TICK_HZ;
    private static final int MAX = GameConstants.MAX_PLAYERS;

    private static final float VIEW_W = 960, VIEW_H = 540;
    private static final float MAP_BOX = 200, MAP_RIGHT = 948, MAP_TOP = 490;
    private static final float CONTACT_PX = 40f, SPARK_COOLDOWN = 0.6f;
    private static final int SPARKS = 4;
    /** The skip-vote line sits low in the middle, clear of toasts at the top and the telemetry bottom right. */
    private static final float SKIP_PROMPT_Y = 36f;
    private static final int LIGHTS = 5;
    private static final float LIGHTS_HOLD = 0.5f;
    private static final float GRID_SHOT_END = 1.0f;
    /** Real scale: 4.8 px a metre, so a px a second is 3.6 / 4.8 km/h (top speed 14.7 px/tick reads 330). */
    private static final float KMH_PER_PX_S = 3.6f * 100f / evogen.common.game.race.Tracks.PX_PER_M_X100;
    private static final int BRAKE_DECEL_QS = 90;
    private static final float BRAKE_LIGHT_HOLD = 0.3f;
    private static final float ENGINE_IDLE_VOLUME = 0.55f, ENGINE_VOLUME = 1f;
    private static final float TYRE_VOLUME = 0.4f, TYRE_MIN_SPEED = 0.7f, TYRE_STEER_LEVEL = 0.25f, TYRE_GRASS_LEVEL = 0.5f,
            TYRE_SLIDE_FROM = 0.25f, TYRE_SLIDE_LEVEL = 0.8f, TYRE_PITCH = 0.8f, TYRE_PITCH_SPEED = 0.12f, SOUND_SMOOTHING = 8f;

    private final GameRenderContext ctx;
    private Track track;
    private TrackRenderer trackRenderer;
    private RaceScene3D scene3d;
    private RaceTiming timing;
    private final BroadcastHud hud;
    private final Vector3 w3 = new Vector3();
    private final Vector2 s2 = new Vector2();
    private final SnapshotBuffer snapshots = new SnapshotBuffer();
    private final ServerClock clock = new ServerClock();
    private final SnapshotBuffer.Pose pose = new SnapshotBuffer.Pose();
    private final ByteBuffer out = ByteBuffer.allocate(RaceCodec.MAX_INPUT_BODY);
    private final int[] seqs = new int[RaceCodec.MAX_INPUTS], buttons = new int[RaceCodec.MAX_INPUTS];
    private final Color tmp = new Color();
    private final float[][] trailX = new float[MAX][TRAIL], trailY = new float[MAX][TRAIL];
    private final int[] trailHead = new int[MAX], trailCount = new int[MAX];
    private final SnapshotBuffer.Mode[] modes = new SnapshotBuffer.Mode[MAX];
    private final float[] remoteX = new float[MAX], remoteY = new float[MAX], remoteH = new float[MAX];
    private final boolean[] remoteFinished = new boolean[MAX];
    private final float[] towXs = new float[MAX], towYs = new float[MAX], towHs = new float[MAX], towSs = new float[MAX];
    private final int[] lastQs = new int[MAX], lastQsTick = new int[MAX];
    private final float[] brakeFrom = new float[MAX], brakeUntil = new float[MAX];
    private final String[] codes = new String[MAX], codeOf = new String[MAX];
    private final StringBuilder cameraHint = new StringBuilder();
    private final int[] bestLap = new int[MAX];
    /** Elimination mode: classified position of each car that is out, 0 while still in. */
    private final int[] outPosition = new int[MAX];
    private final int[] towerOrder = new int[MAX];
    private int towerRows;
    private boolean qualifying;
    private int partCode;
    private int fastestLap = SessionCodec.NO_LAP;
    private boolean chequeredShown;
    private long tyreId = -1;
    private float tyreLevel;
    private final EngineSound engine;

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private RacePredictor predictor;
    private GhostView ghostView;
    private DriverInput input = KeyboardDriver.ALL;
    private boolean built;
    private long rainId = -1;
    private static final int RAIN_DROPS = 160;
    private static final float RAIN_SPEED = 900f, RAIN_LEN = 16f, RAIN_W = 1.2f, RAIN_SLANT = 0.12f, RAIN_VOLUME = 0.45f;
    private static final Color RAIN_COLOR = new Color(0.72f, 0.80f, 0.92f, 0.32f);
    private int[] pendingTrack;
    private float time;
    private int phase = RaceSnapshot.PHASE_COUNTDOWN;
    private int ticksLeft;
    private int lastAppliedTick = Integer.MIN_VALUE;
    private int interpDelay = DEFAULT_DELAY_TICKS;
    /**
     * The server tick the remote cars are drawn at. It runs at real time and is pulled toward
     * clock - interpDelay at most {@link #RENDER_TICK_SLEW} ticks a second: the adaptive delay moves in whole
     * ticks and the clock offset moves on every snapshot, and drawing those steps directly made every other car
     * jump a tick's travel (~6 px at speed) whenever the delay changed. A gap over {@link #RENDER_TICK_SNAP}
     * ticks (a resync, the first snapshot) is taken at once.
     */
    private static final double RENDER_TICK_SLEW = 1.5, RENDER_TICK_GAIN = 4.0, RENDER_TICK_SNAP = 6.0;
    private double renderTick;
    private boolean renderTickSet;
    /** The delay follows snapshot jitter and loss until [ or ] is pressed (manual override). */
    private final InterpDelayController delayController = new InterpDelayController(DEFAULT_DELAY_TICKS);
    private boolean manualDelay;
    private final TimeDilation dilation = new TimeDilation();
    private int undecodable;
    private int lastSnapshotBytes;
    private float countdownTotal = 3f, countdownEnd = -1, raceStart = -1, raceEnd = -1;
    private int lastLit;
    private int lastNextCp = 1;
    private float finishedAt = -1;
    private int myPlace;
    private float dustTimer;
    private float sparkCooldown;
    private int lastButtons;
    /** Keyboard steering builds up over a few ticks; a pad's analog input passes through. */
    private final SteeringRamp steeringRamp = new SteeringRamp();
    private boolean tvCameras;
    /** C cycles chase, close chase, TV. */
    private boolean closeCamera;
    /** Onboard at the driver's eyes; only for my own car (a followed remote car falls back to the chase camera). */
    private boolean cockpitCamera;
    /** --camera=onboard: the cockpit view of whichever car is followed, for spectators too (debug). */
    private boolean onboardDebug;
    private boolean spectator;
    private int followed = -1;
    private float hudDelta;
    /** Camera hint: shown this long after session start or a C press, then faded over the last part. */
    private static final float CAMERA_HINT_HOLD = 1.6f, CAMERA_HINT_FADE = 0.4f;
    private float cameraHintLeft;
    /** Name tags: sit this high above a car, fade out between the two camera distances (world units). */
    private static final float TAG_HEIGHT = 1.2f, TAG_FADE_FROM = 14f, TAG_CUTOFF = 40f, TAG_MARGIN = 24f;
    private final float[] tagX = new float[MAX], tagY = new float[MAX], tagAlpha = new float[MAX];
    /** Pad rumble: a car-to-car bump, and the pulses while on the grass. */
    private static final int BUMP_RUMBLE_MS = 160, GRASS_RUMBLE_MS = 100;
    private static final float BUMP_RUMBLE = 0.7f, GRASS_RUMBLE = 0.25f;
    private final WrongWay wrongWay = new WrongWay();
    private boolean wrongWayShown;
    private String voteLabel = "V";
    private boolean voteWas, lookingBack;

    private final RaceTiming.Listener announcer = new RaceTiming.Listener() {
        @Override public void leaderLap(int lap, boolean finalLap) {
            if (finalLap) hud.lowerThird("FINAL LAP", null, BroadcastHud.liveRed());
            else hud.lowerThird("LAP " + lap, "OF " + track.laps, Palette.NEON_CYAN);
        }

        @Override public void finished(int id, int position) {
            hud.lowerThird(nameOf(id).toUpperCase() + " FINISHES P" + position, null, Palette.GOLD);
        }
    };

    public RaceView(GameRenderContext ctx) {
        this.ctx = ctx;
        this.hud = new BroadcastHud(ctx.fonts, ctx.tex);
        this.engine = new EngineSound(ctx.audio);
        java.util.Arrays.fill(bestLap, SessionCodec.NO_LAP);
    }

    public int partCode() { return partCode; }

    /** Keyboard layout and/or gamepad this view drives with (default: whole keyboard). */
    public void setInput(DriverInput input) { this.input = input; }

    /** Name of this driver's vote key as the prompt shows it (split-screen drivers have different keys). */
    public void setVoteLabel(String label) { voteLabel = label; }
    public boolean qualifying() { return qualifying; }

    /** grid: player ids in starting order (index = grid slot). */
    public void begin(ClientModel model, int myPlayerId, int[] grid, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = grid;
        qualifying = model.part == WeekendPart.QUALIFYING;
        spectator = model.isSpectator();
        if (spectator) {
            interpDelay = SPECTATOR_DELAY_TICKS;
            manualDelay = true;
            tvCameras = true;
        }
        partCode = model.part != null ? model.part.code : WeekendPart.RACE.code;
        countdownTotal = countdownTicks * TICK_SECONDS;
        countdownEnd = countdownTotal;
    }

    private int seatOf(int id) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == id) return i;
        return -1;
    }

    private String nameOf(int id) {
        PlayerInfo p = model.players.get(id);
        return p != null ? p.name() : "P" + (id + 1);
    }

    private int colorOf(int id) {
        PlayerInfo p = model.players.get(id);
        return p != null ? p.colorIdx() : id;
    }

    public void onMessage(int type, ByteBuffer body) {
        if (type == MsgType.EVENT) {
            int ev = body.get();
            if (ev == RaceCodec.EV_TRACK) onTrack(RaceCodec.readTrack(body));
            else if (ev == RaceCodec.EV_LAP) onLap(RaceCodec.readLap(body));
            else if (ev == RaceCodec.EV_START) onStartJudged(RaceCodec.readStart(body));
            else if (ev == RaceCodec.EV_FLAG) onFlag(RaceCodec.readFlag(body));
            else if (ev == RaceCodec.EV_ELIMINATED) onEliminated(RaceCodec.readEliminated(body));
            else if (ev == RaceCodec.EV_SKIP_VOTES) onSkipVotes(RaceCodec.readSkipVotes(body));
            return;
        }
        if (type != MsgType.SNAPSHOT) return;
        lastSnapshotBytes = body.limit() + Header.SIZE;
        RaceSnapshot s = RaceCodec.read(body, snapshots);
        if (s == null) {
            undecodable++;
            return;
        }
        snapshots.add(s.serverTick(), s.remotes());
        long now = System.nanoTime();
        clock.onSnapshot(s.serverTick(), now);
        delayController.onSnapshot(s.serverTick(), now);
        dilation.onReport(s.inputBuffer());
        if (s.serverTick() <= lastAppliedTick) return;
        lastAppliedTick = s.serverTick();
        updateWeather();
        updateBoxCall();
        updateFlags();
        remoteBrakes(s);
        if (s.phase() == RaceSnapshot.PHASE_COUNTDOWN) countdownEnd = time + s.ticksLeft() * TICK_SECONDS;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && s.phase() != RaceSnapshot.PHASE_COUNTDOWN && raceStart < 0) {
            raceStart = time;
            cameraHintLeft = CAMERA_HINT_HOLD + CAMERA_HINT_FADE;
        }
        phase = s.phase();
        ticksLeft = s.ticksLeft();
        if (predictor != null) {
            predictor.drsEligible = s.drsEligible();
            CarState p = predictor.predicted;
            int bx = p.x, by = p.y, bh = p.heading;
            predictor.reconcile(s.own(), s.lastProcessed(), s.serverTick());
            smoothCorrection(bx, by, bh);
        }
    }

    private void onLap(int[] lap) {
        int id = lap[0], lapTicks = lap[2], best = lap[3];
        if (id < 0 || id >= MAX) return;
        bestLap[id] = best;
        int sessionBefore = fastestLap;
        boolean overall = lapTicks < fastestLap;
        if (overall) fastestLap = lapTicks;
        if (id == myId) hud.showLapTime(lapTicks * TICK_SECONDS, LapRating.of(lapTicks, best, sessionBefore).color(), time);
        float seconds = lapTicks * TICK_SECONDS;
        if (!qualifying) {
            // the official lap time from the server, so the banner always agrees with the results
            if (overall) hud.lowerThird("FASTEST LAP", nameOf(id).toUpperCase() + "  " + BroadcastHud.lapTime(seconds), BroadcastHud.fastestLapColor());
            return;
        }
        if (overall) {
            hud.lowerThird(id == myId ? "PROVISIONAL POLE" : nameOf(id).toUpperCase() + " ON PROVISIONAL POLE",
                    BroadcastHud.lapTime(seconds), BroadcastHud.fastestLapColor());
        } else if (id == myId) {
            hud.lowerThird(lapTicks == best ? "PERSONAL BEST" : "LAP TIME", BroadcastHud.lapTime(seconds),
                    lapTicks == best ? Palette.SUCCESS : Palette.TEXT_MUTED);
        }
    }

    /** The server took this car off the track; if it is mine I become a spectator of the rest of the race. */
    private void onEliminated(int[] e) {
        int id = e[0], position = e[2];
        if (id < 0 || id >= MAX || outPosition[id] != 0) return;
        outPosition[id] = Math.max(1, position);
        modes[id] = SnapshotBuffer.Mode.NONE;
        if (id == myId) {
            hud.lowerThird("YOU ARE OUT", "ELIMINATED  ·  P" + position, BroadcastHud.liveRed());
            myPlace = position;
            predictor = null;
            tvCameras = true;
            engine.stop();
            ctx.audio.stopLoop(Sfx.TYRE, tyreId);
            tyreId = -1;
            ctx.audio.play(Sfx.LOSE);
        } else {
            hud.lowerThird(nameOf(id).toUpperCase() + "  OUT", "ELIMINATED  ·  P" + position, BroadcastHud.liveRed());
        }
    }

    private void remoteBrakes(RaceSnapshot s) {
        RemoteCar[] rs = s.remotes();
        for (int id : seats) {
            if (id == myId || id >= rs.length || rs[id] == null || !rs[id].present) continue;
            int ticks = s.serverTick() - lastQsTick[id];
            if (lastQsTick[id] != 0 && ticks > 0 && ticks < GameConstants.TICK_HZ
                    && (lastQs[id] - rs[id].qs) / ticks > BRAKE_DECEL_QS && rs[id].qs > 0) {
                brakeFrom[id] = time + interpDelay * TICK_SECONDS;
                brakeUntil[id] = brakeFrom[id] + BRAKE_LIGHT_HOLD;
            }
            lastQs[id] = rs[id].qs;
            lastQsTick[id] = s.serverTick();
        }
    }

    /** Weather that changes in the race (EVENT 1 TRACK's forecast): the tick it changes on and what it becomes. */
    private int weatherChangeTick = -1, weatherAfter;
    private boolean raining, weatherWarned;
    /** The broadcast warns this many ticks ahead (30 s). */
    private static final int WEATHER_WARNING_TICKS = 30 * GameConstants.TICK_HZ;

    private boolean boxCalled;

    /** The tyre rule: the broadcast confirms the box call once, when the driver makes it. */
    private void updateBoxCall() {
        if (track == null || !track.tyres || predictor == null) return;
        boolean now = (predictor.predicted.pitFlags & CarState.PIT_REQUESTED) != 0;
        if (now && !boxCalled) hud.lowerThird("BOX BOX", "PIT THIS LAP  ·  P AGAIN: PICK TYRES", Palette.NEON_CYAN);
        boxCalled = now;
    }

    /** Marshals: the virtual safety car's window, and the latest yellow flag (place and end tick). */
    private int vscFrom = -1, vscTo = -1, yellowTo = -1, yellowX, yellowY;
    private boolean vscShown, vscEndShown, yellowShown;
    private static final Color FLAG_YELLOW = Color.valueOf("F5D000");
    /** The yellow flag is shown to a driver within this distance (px) of the incident. */
    private static final float YELLOW_NEAR_PX = 1500f;

    private void onFlag(int[] f) {
        if (f[0] == RaceCodec.FLAG_VSC) {
            vscFrom = f[1];
            vscTo = f[2];
            vscShown = vscEndShown = false;
            if (predictor != null) predictor.setSafetyCar(vscFrom, vscTo);
            hud.lowerThird("VIRTUAL SAFETY CAR", "DEPLOYED  ·  SLOW DOWN", FLAG_YELLOW);
        } else if (f[0] == RaceCodec.FLAG_YELLOW) {
            yellowTo = f[2];
            yellowX = f[3];
            yellowY = f[4];
            yellowShown = false;
        }
    }

    /** Per snapshot: the flags' banners for this driver. */
    private void updateFlags() {
        int t = lastAppliedTick;
        if (vscTo >= 0 && !vscEndShown && t >= vscTo - 3 * GameConstants.TICK_HZ && t < vscTo) {
            vscEndShown = true;
            hud.lowerThird("VSC ENDING", "GET READY TO RACE", FLAG_YELLOW);
        }
        if (yellowTo >= 0 && !yellowShown && t < yellowTo && predictor != null) {
            float dx = predictor.predicted.x / 65536f - yellowX, dy = predictor.predicted.y / 65536f - yellowY;
            if (dx * dx + dy * dy < YELLOW_NEAR_PX * YELLOW_NEAR_PX) {
                yellowShown = true;
                hud.lowerThird("YELLOW FLAG", "INCIDENT AHEAD  ·  NO OVERTAKING", FLAG_YELLOW);
            }
        }
    }

    /** The start's verdict: my reaction time, and anyone's jump start. */
    private void onStartJudged(int[] info) {
        int id = info[0], reaction = info[1], penalty = info[2];
        if (reaction == RaceCodec.START_JUMPED) {
            String who = id == myId ? "JUMP START" : nameOf(id).toUpperCase() + " JUMPED THE START";
            hud.lowerThird(who, "+" + penalty / GameConstants.TICK_HZ + " S PENALTY", BroadcastHud.liveRed());
        } else if (id == myId) {
            hud.lowerThird("REACTION", String.format(java.util.Locale.ROOT, "%.2f S", reaction / (float) GameConstants.TICK_HZ), Palette.NEON_CYAN);
        }
    }

    private void updateWeather() {
        if (weatherChangeTick < 0) return;
        boolean wetAfter = weatherAfter == evogen.common.game.race.Track.WET;
        if (!weatherWarned && lastAppliedTick >= weatherChangeTick - WEATHER_WARNING_TICKS && lastAppliedTick < weatherChangeTick) {
            weatherWarned = true;
            hud.lowerThird(wetAfter ? "RAIN IS COMING" : "THE RAIN IS EASING", "IN ABOUT 30 SECONDS", Palette.NEON_CYAN);
        }
        boolean now = lastAppliedTick >= weatherChangeTick ? wetAfter : track.wet();
        if (now == raining) return;
        raining = now;
        hud.lowerThird(raining ? "RAIN" : "DRY TRACK", raining ? "GRIP IS DOWN" : "GRIP IS BACK", Palette.NEON_CYAN);
        if (raining && rainId < 0) {
            rainId = ctx.audio.loop(Sfx.RAIN);
            ctx.audio.shapeLoop(Sfx.RAIN, rainId, RAIN_VOLUME, 1f);
        } else if (!raining && rainId >= 0) {
            ctx.audio.stopLoop(Sfx.RAIN, rainId);
            rainId = -1;
        }
    }

    private void onTrack(int[] info) {
        if (track != null) return;
        Track t = RaceCodec.trackOf(info);
        if (t == null) {
            pendingTrack = info; // custom circuit: its TRACK_DATA is still on the way (channel 1)
            return;
        }
        pendingTrack = null;
        track = t;
        trackRenderer = new TrackRenderer(track);
        Lighting lighting = Lighting.of(ctx.model.timeOfDay, track.wet());
        scene3d = new RaceScene3D(track, ctx.scene, ctx.models, lighting);
        timing = new RaceTiming(track, seats);
        ctx.scene.setMood(lighting.ambient(), lighting.sun());
        ctx.scene.setSunDirection(lighting.sunX(), lighting.sunY(), lighting.sunZ());
        if (track.wet()) {
            // rain: the road gets a wet sheen in RaceScene3D
            rainId = ctx.audio.loop(Sfx.RAIN);
            ctx.audio.shapeLoop(Sfx.RAIN, rainId, RAIN_VOLUME, 1f);
        }
        ctx.scene.enableShadows(50);
        int seat = seatOf(myId);
        if (seat >= 0) predictor = new RacePredictor(track, seat);
        raining = track.wet();
        if (info.length > 4 && info[3] >= 0) {
            weatherChangeTick = info[3];
            weatherAfter = info[4];
            if (predictor != null) predictor.setWeatherChange(weatherChangeTick, track.withWeather(weatherAfter));
        }
        // Predict bumps with the other cars (every part has contact)
        if (predictor != null) predictor.setRemotes(this::remotesAt);
        tvCameras = predictor == null;
        cockpitCamera = false;
        onboardDebug = false;
        String start = ctx.debug.startCamera;
        if (start != null) {
            tvCameras = start.equals("tv");
            closeCamera = start.equals("close");
            cockpitCamera = start.equals("cockpit") && predictor != null;
            // debug: a spectator rides on board whichever car it follows (to check the cockpit view without driving)
            onboardDebug = start.equals("onboard");
            if (onboardDebug) tvCameras = false;
        }
        if (qualifying && seats.length == 1 && predictor != null) ghostView = GhostView.load(track);
        ctx.banner.show(qualifying ? "QUALIFYING" : track.name.toUpperCase(), Palette.NEON_CYAN, 1.0f);
        cameraHintLeft = CAMERA_HINT_HOLD + CAMERA_HINT_FADE;
        updateCameraHint();
    }

    public void fixedTick() {
        if (predictor == null || ctx.session() == null) return;
        boolean allowed = (phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING) && releaseIn() <= 0;
        if (!allowed) steeringRamp.reset();   // a key held on the grid still starts from the first step
        int b = allowed ? steeringRamp.apply(input.buttons()) : input.buttons();
        lastButtons = allowed && !predictor.predicted.finished ? b : 0;
        feedTowCars();
        predictor.predict(b, allowed);
        takePresentRemotes();
        if (ghostView != null) ghostView.tick(predictor.predicted, allowed);
        int n = predictor.recentInputs(seqs, buttons, ctx.debug.inputRedundancy);
        out.clear();
        out.put((byte) partCode);
        RaceCodec.writeInput(out, seqs, buttons, n);
        byte[] bytes = new byte[out.position()];
        System.arraycopy(out.array(), 0, bytes, 0, bytes.length);
        ctx.session().sendInput(bytes);
    }

    /**
     * Slipstream is predicted against the interpolated remotes (what the player sees), dead-reckoned
     * forward by the interpolation delay plus the round trip (pending inputs) to where the server has them.
     */
    private void feedTowCars() {
        int n = 0;
        for (int id : seats) {
            if (id == myId || id >= MAX || !visible(id) || remoteFinished[id]) continue;
            RemoteCar latest = snapshots.latest(id);
            towXs[n] = remoteX[id];
            towYs[n] = remoteY[id];
            towHs[n] = remoteH[id];
            towSs[n++] = latest != null ? latest.qs / 256f : 0f;
        }
        // the remotes are drawn at renderTick, which may still be easing toward clock - interpDelay
        int lag = clock.isSynced() ? (int) Math.round(clock.estimateTick(System.nanoTime()) - renderTick) : interpDelay;
        predictor.setTowCarsPx(towXs, towYs, towHs, towSs, n, lag + predictor.pendingCount());
    }

    /**
     * Qualifying from the garages: seconds until my car may leave (Paddock.releaseTick for my slot, counted from
     * lights out as the server counts it); 0 when free to go or not in a paddock start.
     */
    private float releaseIn() {
        if (!qualifying || track == null || !track.hasPaddock() || predictor == null) return 0;
        float wait = Paddock.releaseTick(Math.max(0, seatOf(myId))) / (float) GameConstants.TICK_HZ;
        if (raceStart < 0) return wait;
        return Math.max(0, wait - (time - raceStart));
    }

    // Qualifying skip vote (V): every connected human driver voting ends the session.
    private boolean myVote;
    private int skipVotes, skipNeeded;
    private String skipText = "";
    private int garageShown = -1;
    private String garageText = "";

    private void toggleSkipVote() {
        if (!qualifying || predictor == null || phase != RaceSnapshot.PHASE_RUNNING || ctx.session() == null) return;
        myVote = !myVote;
        java.nio.ByteBuffer v = java.nio.ByteBuffer.allocate(2);
        v.put((byte) partCode);
        RaceCodec.writeVoteSkip(v, myVote);
        ctx.session().sendReliable(evogen.common.net.Connection.CH_TURN, MsgType.VOTE_SKIP, v.array());
        // the toast is shared by both split-screen halves, so it names the driver
        ctx.toasts.show(nameOf(myId) + (myVote ? " voted to end qualifying" : " took the vote back"), Palette.NEON_CYAN);
        rebuildSkipText();
    }

    /** Edge-detects this driver's vote key / pad button; GameScreen calls it each frame while no menu is open. */
    public void pollVote() {
        boolean held = input.voteHeld();
        if (held && !voteWas) toggleSkipVote();
        voteWas = held;
        // the pad's camera button (D-pad up) cycles the camera like C
        boolean cam = input.cameraHeld();
        if (cam && !cameraWas) cycleCamera();
        cameraWas = cam;
    }

    private boolean cameraWas;

    private void onSkipVotes(int[] v) {
        skipVotes = v[0];
        skipNeeded = v[1];
        rebuildSkipText();
    }

    private void rebuildSkipText() {
        skipText = skipNeeded == 0 ? voteLabel + "  vote to end qualifying"
                : "END QUALIFYING: " + skipVotes + "/" + skipNeeded + " votes  ·  " + voteLabel + (myVote ? " to take back" : " to vote");
    }

    /** C: chase, close chase, cockpit (own car only, so not for spectators), TV. */
    private void cycleCamera() {
        if (tvCameras) {
            tvCameras = false;
        } else if (cockpitCamera) {
            cockpitCamera = false;
            tvCameras = true;
        } else if (closeCamera) {
            closeCamera = false;
            if (predictor != null) cockpitCamera = true;
            else tvCameras = true;
        } else {
            closeCamera = true;
        }
        cameraHintLeft = CAMERA_HINT_HOLD + CAMERA_HINT_FADE;
        updateCameraHint();
    }

    private void updateCameraHint() {
        cameraHint.setLength(0);
        String cam = tvCameras ? "CAM  TV" : cockpitCamera ? "CAM  COCKPIT" : closeCamera ? "CAM  CLOSE" : "CAM  CHASE";
        if (spectator) cameraHint.append("SPECTATOR  ·  ").append(cam).append("   [C]");
        else cameraHint.append(cam).append("   [C] switch");
    }

    /** Spectators keep the label (it says who is watching); drivers get it for a moment after a change. */
    private float cameraHintAlpha() {
        return spectator ? 1f : MathUtils.clamp(cameraHintLeft / CAMERA_HINT_FADE, 0f, 1f);
    }

    public boolean keyDown(int keycode) {
        // V / Enter (vote) is polled in pollVote(): split-screen gives each driver their own key
        if (keycode == Input.Keys.C) {
            cycleCamera();
            return true;
        }
        if (keycode == Input.Keys.LEFT_BRACKET) interpDelay = Math.max(0, interpDelay - 1);
        else if (keycode == Input.Keys.RIGHT_BRACKET) interpDelay = Math.min(MAX_DELAY_TICKS, interpDelay + 1);
        else return false;
        manualDelay = true;
        ctx.toasts.show("Interpolation delay " + Math.round(interpDelay * MS_PER_TICK) + " ms (manual)", Palette.DIAGNOSTIC);
        return true;
    }

    public void update(float delta) {
        time += delta;
        hudDelta = delta;
        if (cameraHintLeft > 0) cameraHintLeft -= delta;
        if (track == null && pendingTrack != null) onTrack(pendingTrack);
        if (track == null) return;
        if (!built) {
            trackRenderer.build(ctx.shapes);
            built = true;
        }
        if (!manualDelay) {
            if (ctx.session() != null) delayController.setTransportLossPct(ctx.session().metrics().lossInPct());
            interpDelay = delayController.update(System.nanoTime());
        }
        startLightSounds();
        advanceRenderTick(delta);
        sampleRemotes();
        if (predictor != null) {
            decayCorrections(delta);
            updateOwn(delta);
            blendPresent(delta);
            contactSparks(delta);
        }
        updateTiming();
        if (hud.tick(delta)) refreshHudText();
    }

    private int litLights() {
        if (phase != RaceSnapshot.PHASE_COUNTDOWN || countdownEnd < 0) return 0;
        float step = Math.max(0.1f, (countdownTotal - LIGHTS_HOLD) / LIGHTS);
        float elapsed = countdownTotal - (countdownEnd - time);
        return MathUtils.clamp((int) (elapsed / step) + 1, 1, LIGHTS);
    }

    private void startLightSounds() {
        if (phase != RaceSnapshot.PHASE_COUNTDOWN) {
            if (lastLit > 0) {
                lastLit = 0;
                ctx.audio.play(Sfx.GO);
            }
            return;
        }
        int lit = litLights();
        if (lit > lastLit) ctx.audio.play(Sfx.COUNTDOWN);
        lastLit = lit;
    }

    private void advanceRenderTick(float delta) {
        if (!clock.isSynced()) {
            renderTickSet = false;
            renderTick = 0;
            return;
        }
        double target = clock.estimateTick(System.nanoTime()) - interpDelay;
        if (!renderTickSet || Math.abs(target - renderTick) > RENDER_TICK_SNAP) {
            renderTick = target;
            renderTickSet = true;
            return;
        }
        renderTick += delta * GameConstants.TICK_HZ;
        double maxStep = RENDER_TICK_SLEW * delta;
        renderTick += Math.max(-maxStep, Math.min(maxStep, (target - renderTick) * RENDER_TICK_GAIN * delta));
    }

    private void sampleRemotes() {
        for (int id : seats) {
            if (id == myId) continue;
            if (outPosition[id] != 0 || !snapshots.sample(id, renderTick, pose)) {
                modes[id] = SnapshotBuffer.Mode.NONE;
                continue;
            }
            remoteX[id] = pose.x;
            remoteY[id] = pose.y;
            remoteH[id] = pose.heading;
            remoteFinished[id] = pose.finished;
            modes[id] = pose.mode;
            pushTrail(id, pose.x, pose.y);
        }
    }

    private boolean visible(int id) {
        return modes[id] != null && modes[id] != SnapshotBuffer.Mode.NONE;
    }

    /** Engine layers crossfade with speed (EngineSound); the tyres squeal when steering hard at speed or sliding off the tarmac. */
    private void updateEngineSound(float delta) {
        if (tyreId < 0) tyreId = ctx.audio.loop(Sfx.TYRE);
        CarState p = predictor.predicted;
        float speed = Math.min(1.5f, Math.abs(p.speed) / (float) CarSim.MAX_SPEED);
        float k = Math.min(1f, delta * SOUND_SMOOTHING);
        boolean steering = Buttons.steer(lastButtons) != 0;
        boolean offTrack = !track.isOnTrack(p.x >> 16, p.y >> 16);
        // a slide (sideways velocity) squeals at any speed, louder the more the car is sideways
        float slide = Math.min(1f, Math.abs(p.lat) / (float) CarSim.MAX_SPEED * 3f);
        // ordinary steering is only a faint hiss; the squeal belongs to a real slide or the grass, and a small
        // slide is ignored (the old mix squealed on every corner, which was shrill and constant)
        float wantTyre = 0;
        if (!p.finished) {
            if (speed > TYRE_MIN_SPEED && steering) wantTyre = TYRE_STEER_LEVEL * speed;
            if (speed > TYRE_MIN_SPEED && offTrack) wantTyre = Math.max(wantTyre, TYRE_GRASS_LEVEL * speed);
            wantTyre = Math.max(wantTyre, Math.max(0f, slide - TYRE_SLIDE_FROM) / (1f - TYRE_SLIDE_FROM) * TYRE_SLIDE_LEVEL);
        }
        tyreLevel += (wantTyre - tyreLevel) * k;
        float engineVolume = ENGINE_IDLE_VOLUME + (ENGINE_VOLUME - ENGINE_IDLE_VOLUME) * Math.min(1f, speed);
        if (p.finished) engineVolume *= 0.4f;
        engine.update(speed, engineVolume, k);
        ctx.audio.shapeLoop(Sfx.TYRE, tyreId, TYRE_VOLUME * tyreLevel, TYRE_PITCH + TYRE_PITCH_SPEED * speed);
    }

    private void updateOwn(float delta) {
        updateEngineSound(delta);
        CarState p = predictor.predicted;
        float x = p.x / 65536f, y = p.y / 65536f;
        pushTrail(myId, x, y);
        if (p.nextCp != lastNextCp) {
            lastNextCp = p.nextCp;
            ctx.audio.play(Sfx.CHECKPOINT);
            { float[] q = fx(x, y); ctx.particles.sparkle(q[0], q[1], 10); }
        }
        dustTimer -= delta;
        if (!track.isOnTrack(p.x >> 16, p.y >> 16) && Math.abs(p.speed) > 1 << 15 && dustTimer <= 0) {
            dustTimer = 0.08f;
            { float[] q = fx(x, y); ctx.particles.dust(q[0], q[1]); }
            input.rumble(GRASS_RUMBLE_MS, GRASS_RUMBLE);
        }
        updateWrongWay(delta);
        if (p.finished && finishedAt < 0 && track != null) {
            finishedAt = time;
            raceEnd = time;
            myPlace = Math.max(1, currentPlace());
            tvCameras = true;
            ctx.audio.play(Sfx.FINISH);
            { float[] q = fx(x, y); ctx.particles.confetti(q[0], q[1], 80); }
            ctx.shake.shake(4, 0.3f);
        }
    }

    /** Not while waiting in the garage, before lights out, or once finished: only real racing counts. */
    private void updateWrongWay(float delta) {
        CarState p = predictor.predicted;
        boolean racing = (phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING)
                && releaseIn() <= 0 && !p.finished;
        boolean against = racing && WrongWay.isAgainst(track, p.x >> 16, p.y >> 16, p.heading, p.speed);
        wrongWayShown = wrongWay.update(delta, against);
    }

    /** Name tags above the other cars: projected after the 3D pass, so the camera is this frame's. */
    private void projectNameTags(float alpha) {
        java.util.Arrays.fill(tagAlpha, 0f);
        for (int id : seats) {
            if (id == myId || id >= MAX || !visible(id)) continue;
            float cx = remoteX[id], cy = remoteY[id];
            if (predictor != null) {
                float[] at = remoteDrawPose(id, alpha);
                cx = at[0];
                cy = at[1];
            }
            Scene3D.toWorld(cx, cy, TAG_HEIGHT + scene3d.groundAtSim(cx, cy), w3);
            float dist = ctx.scene.camera.position.dst(w3);
            if (dist >= TAG_CUTOFF || !ctx.scene.toScreen(w3, s2)) continue;
            if (s2.x < -TAG_MARGIN || s2.x > VIEW_W + TAG_MARGIN || s2.y < -TAG_MARGIN || s2.y > VIEW_H + TAG_MARGIN) continue;
            tagX[id] = s2.x;
            tagY[id] = s2.y;
            tagAlpha[id] = 1f - MathUtils.clamp((dist - TAG_FADE_FROM) / (TAG_CUTOFF - TAG_FADE_FROM), 0f, 1f);
        }
    }

    private void drawNameTags(Batch b) {
        for (int id : seats) {
            if (id == myId || id >= MAX || tagAlpha[id] <= 0f || codes[id] == null) continue;
            hud.drawNameTag(b, tagX[id], tagY[id], codes[id], Palette.player(colorOf(id)), tagAlpha[id]);
        }
    }

    private void updateTiming() {
        if (raceStart >= 0) timing.start(raceStart);
        for (int id : seats) {
            if (id == myId && predictor != null) {
                CarState c = predictor.predicted;
                timing.update(id, c.x / 65536f, c.y / 65536f, c.lap, c.nextCp, c.finished, time, announcer);
                continue;
            }
            RemoteCar r = snapshots.latest(id);
            if (r == null || !visible(id)) continue;
            timing.update(id, remoteX[id], remoteY[id], r.lap, r.nextCp, r.finished(), time, announcer);
        }
        timing.sort(announcer);
    }

    /** Sparks only on a contact my prediction actually had (not merely a car close by), a few of them, at most this often. */
    private long sparkedContacts;

    private void contactSparks(float delta) {
        sparkCooldown -= delta;
        long contacts = predictor.predictedContacts;
        if (contacts == sparkedContacts) return;
        sparkedContacts = contacts;
        if (sparkCooldown > 0) return;
        input.rumble(BUMP_RUMBLE_MS, BUMP_RUMBLE);
        float x = predictor.predicted.x / 65536f, y = predictor.predicted.y / 65536f;
        int nearest = -1;
        double best = CONTACT_PX;
        for (int id : seats) {
            if (id == myId || !visible(id)) continue;
            float[] at = remoteDrawPose(id, 1f);
            double d = Math.hypot(at[0] - x, at[1] - y);
            if (d < best) {
                best = d;
                nearest = id;
            }
        }
        if (nearest < 0) return;
        sparkCooldown = SPARK_COOLDOWN;
        float[] at = remoteDrawPose(nearest, 1f);
        float mx = (at[0] + x) / 2, my = (at[1] + y) / 2;
        { float[] q = fx(mx, my); ctx.particles.burst(q[0], q[1], SPARKS, 40, 140, -120, 0.22f, Palette.GOLD, Color.WHITE); }
        ctx.audio.play(Sfx.THUD, 0.5f, 1.2f);
        ctx.shake.shake(1.5f, 0.1f);
    }

    private final float[] fxOut = new float[2];

    private float[] fx(float simX, float simY) {
        Scene3D.toWorld(simX, simY, 0.4f, w3);
        ctx.scene.toScreen(w3, s2);
        fxOut[0] = s2.x;
        fxOut[1] = s2.y;
        return fxOut;
    }

    private void pushTrail(int id, float x, float y) {
        trailX[id][trailHead[id]] = x;
        trailY[id][trailHead[id]] = y;
        trailHead[id] = (trailHead[id] + 1) % TRAIL;
        if (trailCount[id] < TRAIL) trailCount[id]++;
    }

    private int currentPlace() {
        return timing == null ? 0 : timing.place(myId);
    }

    /** Broadcast sectors: every seated car's drawn position, timed by the view (presentation only). */
    private SectorTimer sectors;

    private void updateSectors() {
        if (track == null || seats == null) return;
        if (sectors == null) sectors = new SectorTimer(track, MAX);
        if (phase != RaceSnapshot.PHASE_RUNNING && phase != RaceSnapshot.PHASE_FINISHING) return;
        for (int id : seats) {
            if (id == myId && predictor != null) {
                sectors.update(id, predictor.predicted.x / 65536f, predictor.predicted.y / 65536f, time);
            } else {
                sectors.update(id, remoteX[id], remoteY[id], time);
            }
        }
    }

    /**
     * A battle: two cars within BATTLE_SECONDS of each other on track get a lower third, at most one every
     * BATTLE_COOLDOWN seconds, like the broadcast's "battle for P3".
     */
    private static final float BATTLE_SECONDS = 0.6f, BATTLE_COOLDOWN = 25f;
    private float lastBattle = -1000f;

    private void spotBattle(int row, float interval) {
        if (row <= 0 || interval > BATTLE_SECONDS || time - lastBattle < BATTLE_COOLDOWN) return;
        if (phase != RaceSnapshot.PHASE_RUNNING) return;
        int ahead = towerOrder[row - 1], behind = towerOrder[row];
        if (timing.finished(ahead) || timing.finished(behind)) return;
        lastBattle = time;
        // the tower's three-letter codes, so the banner names the cars the way the tower does
        String a = codes[ahead] != null ? codes[ahead] : nameOf(ahead).toUpperCase();
        String c = codes[behind] != null ? codes[behind] : nameOf(behind).toUpperCase();
        hud.lowerThird("BATTLE FOR P" + row, a + "  v  " + c, Palette.NEON_CYAN);
    }

    private int followedCar() {
        if (predictor != null && !predictor.predicted.finished) return myId;
        int fallback = predictor != null ? myId : -1;
        for (int id : timing.order) {
            boolean shown = id == myId ? predictor != null : visible(id);
            if (!shown) continue;
            if (fallback < 0) fallback = id;
            if (!timing.finished(id)) return id;
        }
        return fallback;
    }

    public void render3D(GameRenderContext r, float alpha) {
        if (scene3d == null) return;
        float[] own = predictor != null ? ownPose(alpha) : null;
        for (int id : seats) {
            if (id == myId || !visible(id)) continue;
            RemoteCar rc = snapshots.latest(id);
            boolean braking = time >= brakeFrom[id] && time < brakeUntil[id];
            float[] at = predictor != null ? remoteDrawPose(id, alpha) : null;
            if (at != null && presentWeight[id] > 0) keepClearOfOwn(own, at);
            scene3d.setDamaged(id, rc != null && rc.damaged());
            if (at != null) scene3d.placeCar(id, colorOf(id), at[0], at[1], at[2], braking, rc != null && rc.drsOpen());
            else scene3d.placeCar(id, colorOf(id), remoteX[id], remoteY[id], remoteH[id], braking, rc != null && rc.drsOpen());
            if (rc != null && rc.inPitStop()) scene3d.pitCrew(id);
        }
        if (predictor != null) {
            boolean braking = Buttons.brake(lastButtons) != 0;
            float steer = Buttons.steer(lastButtons) / (float) Buttons.STEER_FULL;
            scene3d.setDamaged(myId, predictor.predicted.damage >= RemoteCar.DAMAGED_SHOWN);
            scene3d.setDrive(myId, Math.min(1f, Math.abs(predictor.predicted.speed) / (float) CarSim.MAX_SPEED),
                    Math.min(1f, Math.abs(predictor.predicted.lat) / (float) CarSim.MAX_SPEED * 3f));
            scene3d.placeCar(myId, colorOf(myId), own[0], own[1], own[2], braking, predictor.predicted.drsOpen, steer);
            if (predictor.predicted.pitStop > 0) scene3d.pitCrew(myId);
            if (ghostView != null && ghostView.visible()) {
                float[] g = ghostView.pose(alpha);
                scene3d.placeTimeTrialGhost(g[0], g[1], g[2]);
            }
            if (!predictor.predicted.finished) scene3d.showCheckpoint(predictor.predicted.nextCp, 0.5f + 0.5f * MathUtils.sin(time * 5));
            if (ctx.debug.debug && predictor.hasAuthoritative) {
                CarState g = predictor.lastAuthoritative;
                scene3d.placeGhost(g.x / 65536f, g.y / 65536f, g.heading / 65536f * MathUtils.PI2);
            }
        }
        aimCamera(alpha);
        scene3d.render(0, 0);
        projectNameTags(alpha);
    }

    private void aimCamera(float alpha) {
        float delta = Gdx.graphics.getDeltaTime();
        float left = countdownEnd - time;
        boolean paddockStart = qualifying && track.hasPaddock();
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && left > GRID_SHOT_END && !paddockStart) {
            float len = Math.max(0.1f, countdownTotal - GRID_SHOT_END);
            scene3d.gridShot(1f - (left - GRID_SHOT_END) / len);
            return;
        }
        int was = followed;
        followed = followedCar();
        updateSectors();
        if (followed != was) scene3d.snapCamera();   // a new car: cut, do not swing the old car's heading round
        float x, y, h;
        if (followed < 0) {
            scene3d.overview();
            return;
        } else if (followed == myId && predictor != null) {
            float[] own = ownPose(alpha);
            x = own[0];
            y = own[1];
            h = own[2];
        } else {
            x = remoteX[followed];
            y = remoteY[followed];
            h = remoteH[followed];
        }
        boolean inPaddock = paddockStart && track.inPaddock(Math.round(x), Math.round(y)) && !track.isOnRoad(Math.round(x), Math.round(y));
        if (tvCameras) scene3d.tv(x, y, h, delta);
        else if (inPaddock && !(cockpitCamera && followed == myId) && !onboardDebug) scene3d.followInPaddock(x, y, delta);
        else {
            // look-back: face the camera the other way while the key is held, cutting instead of gliding through the car
            boolean back = followed == myId && predictor != null && input.lookBackHeld();
            if (back != lookingBack) {
                lookingBack = back;
                scene3d.snapCamera();
            }
            if ((cockpitCamera && followed == myId || onboardDebug) && !back) scene3d.cockpit(followed, x, y, h, delta);
            else scene3d.follow(x, y, back ? h + MathUtils.PI : h, delta, closeCamera);
        }
    }

    private final float[] ownPoseOut = new float[3];

    /** With prediction off (P) the inputs still flow, but the driver sees only the server's answer. */
    private boolean showAuthoritative() {
        return ctx.debug.predictionOff && predictor.hasAuthoritative;
    }

    /**
     * A correction (the server saw a bump differently, a lost input) moves my predicted car at once; on screen it
     * is eased out over {@link #CORRECTION_RATE}: the jump goes into an offset the drawn car carries and lets go
     * of. The same for the nearby cars drawn at the present tick, whose copies the reconcile re-runs too. A jump
     * bigger than {@link #CORRECTION_SNAP_PX} (a reset) is shown as it is.
     */
    /** A correction this big snaps instead of easing: scaled with the speeds (a tick of error grows with them). */
    private static final float CORRECTION_RATE = 10f, CORRECTION_SNAP_PX = 40f * evogen.common.game.race.CarSim.SCALE_NUM / evogen.common.game.race.CarSim.SCALE_DEN;
    private float ownOffX, ownOffY, ownOffH;
    private final float[] presOffX = new float[MAX], presOffY = new float[MAX];

    private void smoothCorrection(int bx, int by, int bh) {
        CarState p = predictor.predicted;
        float dx = (bx - p.x) / 65536f, dy = (by - p.y) / 65536f;
        if (Math.hypot(ownOffX + dx, ownOffY + dy) > CORRECTION_SNAP_PX) {
            ownOffX = ownOffY = ownOffH = 0;
        } else {
            ownOffX += dx;
            ownOffY += dy;
            ownOffH += (short) (bh - p.heading) / 65536f * MathUtils.PI2;
        }
        // the remote copies were re-run from the new snapshot: carry the old drawn spot over the same way
        for (int i = 0; i < predictor.remoteCount(); i++) {
            int id = presentIds[i];
            if (!hasPresent[id]) continue;
            CarState r = predictor.remote(i);
            float x = r.x / 65536f, y = r.y / 65536f;
            float ox = presX[id] - x, oy = presY[id] - y;
            if (Math.hypot(presOffX[id] + ox, presOffY[id] + oy) > CORRECTION_SNAP_PX) {
                presOffX[id] = presOffY[id] = 0;
            } else {
                presOffX[id] += ox;
                presOffY[id] += oy;
            }
            prevPresX[id] -= ox;
            prevPresY[id] -= oy;
            presX[id] = x;
            presY[id] = y;
        }
    }

    private void decayCorrections(float delta) {
        float keep = (float) Math.exp(-delta * CORRECTION_RATE);
        ownOffX *= keep;
        ownOffY *= keep;
        ownOffH *= keep;
        for (int id = 0; id < MAX; id++) {
            presOffX[id] *= keep;
            presOffY[id] *= keep;
        }
    }

    private float[] ownPose(float alpha) {
        if (showAuthoritative()) {
            CarState g = predictor.lastAuthoritative;
            ownPoseOut[0] = g.x / 65536f;
            ownPoseOut[1] = g.y / 65536f;
            ownPoseOut[2] = g.heading / 65536f * MathUtils.PI2;
            return ownPoseOut;
        }
        CarState a = predictor.previous, c = predictor.predicted;
        ownPoseOut[0] = MathUtils.lerp(a.x, c.x, alpha) / 65536f;
        ownPoseOut[1] = MathUtils.lerp(a.y, c.y, alpha) / 65536f;
        int dh = (short) (c.heading - a.heading);
        ownPoseOut[2] = (a.heading + dh * alpha) / 65536f * MathUtils.PI2 + ownOffH;
        ownPoseOut[0] += ownOffX;
        ownPoseOut[1] += ownOffY;
        return ownPoseOut;
    }

    static String driverCode(String name) {
        StringBuilder letters = new StringBuilder();
        char digit = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetter(c)) letters.append(Character.toUpperCase(c));
            else if (Character.isDigit(c)) digit = c;
        }
        while (letters.length() < 3) letters.append('X');
        return digit != 0 ? letters.substring(0, 2) + digit : letters.substring(0, 3);
    }

    private String codeFor(int id) {
        String name = nameOf(id);
        if (!name.equals(codeOf[id])) {
            codeOf[id] = name;
            codes[id] = driverCode(name);
        }
        return codes[id];
    }

    private void refreshHudText() {
        if (qualifying) refreshQualifyingTower();
        else refreshRaceTower();
        if (predictor != null) {
            float pxPerS = Math.abs(predictor.predicted.speed) / 65536f * GameConstants.TICK_HZ;
            hud.setSpeed(Math.round(pxPerS * KMH_PER_PX_S));
            if (track.damage) hud.setDamage(predictor.predicted.damage);
        }
        updateCameraHint();
        refreshPosition();
    }

    /** Race only: "P2 / 3" and my own lap; nothing for spectators, eliminated drivers, time trial or qualifying. */
    private void refreshPosition() {
        if (qualifying || predictor == null || seats.length < 2) {
            hud.hidePosition();
            return;
        }
        CarState p = predictor.predicted;
        int place = p.finished ? Math.max(1, myPlace) : Math.max(1, currentPlace());
        int lap = p.finished ? track.laps : Math.min(track.laps, p.lap + 1);
        hud.setPosition(place, seats.length, lap, track.laps);
    }

    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        if (track == null) {
            r.fonts.draw(b, FontStyle.RACE_24, "LOADING TRACK…", VIEW_W / 2, VIEW_H / 2, Palette.NEON_CYAN, Align.center);
            return;
        }
        b.setColor(Color.WHITE);
        if (raining) drawRain(b, r);
        b.draw(r.tex.vignette, 0, 0, VIEW_W, VIEW_H);
        if (scene3d.speedVignette() > 0.01f) {
            b.setColor(1f, 1f, 1f, scene3d.speedVignette());
            b.draw(r.tex.vignette, 0, 0, VIEW_W, VIEW_H);
            b.setColor(Color.WHITE);
        }
        if (track.worldW > VIEW_W || track.worldH > VIEW_H) drawMinimap(b);
        drawTower(b);
        drawNameTags(b);
        hud.drawLive(b, time);
        drawStartLights(b);
        hud.drawPosition(b);
        hud.drawLapTime(b, time);
        if (sectors != null && followed >= 0 && (phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING)) {
            hud.drawSectors(b, sectors.split[followed], sectors.colour[followed]);
        }
        hud.drawLowerThird(b);
        if (predictor != null && wrongWayShown) hud.drawWrongWay(b, time);
        if (predictor != null) {
            hud.drawTelemetry(b, hudDelta, Buttons.throttle(lastButtons) / (float) Buttons.PEDAL_FULL,
                    Buttons.brake(lastButtons) / (float) Buttons.PEDAL_FULL);
            hud.drawDrs(b, drsState());
            if (track.tyres) {
                CarState own = predictor.predicted;
                hud.drawTyres(b, own.compound, evogen.common.game.race.Tyres.wornPct(own.wear),
                        (own.pitFlags & CarState.PIT_REQUESTED) != 0, CarState.pitChoice(own.pitFlags), own.pitStop, time,
                        evogen.common.game.race.Ers.percent(own.battery));
            }
            if (track.damage) hud.drawDamage(b);
            if (ghostView != null && ghostView.hasDelta()) hud.drawGhostDelta(b, ghostView.deltaTicks());
        }
        if (qualifying && predictor != null) drawQualifyingPrompts(b, r);
        if (phase == RaceSnapshot.PHASE_FINISHING && ticksLeft > 0 && (predictor == null || !predictor.predicted.finished)) {
            r.fonts.draw(b, FontStyle.BODY_16, "Finish within " + (ticksLeft / GameConstants.TICK_HZ + 1) + " s!", 480, 500, Palette.GOLD, Align.center);
        }
        drawFinishBanner(b);
    }

    private void refreshRaceTower() {
        hud.setLap(timing.leaderLap(), track.laps);
        float lapPx = timing.lapLength();
        towerRows = Math.min(timing.order.length, MAX);
        int row = 0;
        for (int i = 0; i < towerRows; i++) if (outPosition[timing.order[i]] == 0) towerOrder[row++] = timing.order[i];
        for (int pos = 1, outRow = row; pos <= MAX && outRow < towerRows; pos++) {
            for (int i = 0; i < towerRows; i++) if (outPosition[timing.order[i]] == pos) towerOrder[outRow++] = timing.order[i];
        }
        for (row = 0; row < towerRows; row++) {
            int id = towerOrder[row];
            float gapPx = timing.gapPx(id);
            if (outPosition[id] != 0) hud.setOut(row);
            else hud.setGap(row, row == 0, timing.finished(id), gapPx / RaceTiming.GAP_SPEED_PX_S, (int) (gapPx / lapPx));
            if (row > 0 && outPosition[id] == 0) {
                float interval = (gapPx - timing.gapPx(towerOrder[row - 1])) / RaceTiming.GAP_SPEED_PX_S;
                if (interval >= 0 && (int) (gapPx / lapPx) == 0) spotBattle(row, interval);
            }
            codeFor(id);
        }
    }

    private void refreshQualifyingTower() {
        int left = phase == RaceSnapshot.PHASE_RUNNING ? ticksLeft / GameConstants.TICK_HZ
                : phase == RaceSnapshot.PHASE_COUNTDOWN ? model.partDurationTicks / GameConstants.TICK_HZ : 0;
        hud.setClock("TIME", left);
        towerRows = Math.min(seats.length, MAX);
        for (int i = 0; i < towerRows; i++) towerOrder[i] = seats[i];
        for (int i = 1; i < towerRows; i++) {
            for (int j = i; j > 0 && bestLap[towerOrder[j]] < bestLap[towerOrder[j - 1]]; j--) {
                int t = towerOrder[j];
                towerOrder[j] = towerOrder[j - 1];
                towerOrder[j - 1] = t;
            }
        }
        for (int row = 0; row < towerRows; row++) {
            int id = towerOrder[row];
            hud.setLapTime(row, bestLap[id] == SessionCodec.NO_LAP ? 0 : bestLap[id] * TICK_SECONDS);
            codeFor(id);
        }
        if (phase == RaceSnapshot.PHASE_DONE && !chequeredShown) {
            chequeredShown = true;
            hud.lowerThird("CHEQUERED FLAG", "QUALIFYING IS OVER", Palette.TEXT);
        }
    }

    private void drawTower(Batch b) {
        hud.drawTowerHeader(b);
        int rows = 0;
        for (int row = 0; row < towerRows; row++) {
            int id = towerOrder[row];
            if (codes[id] == null) continue;
            hud.drawTowerRow(b, row, codes[id], Palette.player(colorOf(id)), id == myId, !qualifying && timing.finished(id));
            rows = row + 1;
        }
        hud.drawCameraHint(b, cameraHint, rows, cameraHintAlpha());
        b.setColor(Color.WHITE);
    }

    private void drawStartLights(Batch b) {
        if (phase == RaceSnapshot.PHASE_COUNTDOWN) hud.drawStartLights(b, litLights(), 1f);
        else if (raceStart >= 0) hud.drawStartLights(b, 0, BroadcastHud.lightsFade(time - raceStart));
    }

    private int drsState() {
        if (track.drsFrom.length == 0) return BroadcastHud.DRS_HIDDEN;
        CarState c = predictor.predicted;
        if (c.drsOpen) return BroadcastHud.DRS_OPEN;
        boolean racing = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        if (racing && predictor.drsEligible && !c.finished && track.drsZoneAt(c.x >> 16, c.y >> 16) >= 0) return BroadcastHud.DRS_AVAILABLE;
        return BroadcastHud.DRS_OFF;
    }

    private void drawMinimap(Batch b) {
        float k = Math.min(MAP_BOX / track.worldW, MAP_BOX / track.worldH);
        float mw = track.worldW * k, mh = track.worldH * k;
        float x0 = MAP_RIGHT - mw, y0 = MAP_TOP - mh;
        float sx = mw / track.worldW, sy = mh / track.worldH;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.75f));
        ctx.tex.roundedPatch(8).draw(b, x0 - 6, y0 - 6, mw + 12, mh + 12);
        b.setColor(tmp.set(1, 1, 1, 0.8f));
        if (trackRenderer.region() != null) b.draw(trackRenderer.region(), x0, y0, mw, mh);
        for (int id : seats) {
            float cx, cy;
            if (id == myId && predictor != null) {
                CarState own = showAuthoritative() ? predictor.lastAuthoritative : predictor.predicted;
                cx = own.x / 65536f;
                cy = own.y / 65536f;
            } else if (visible(id)) {
                cx = remoteX[id];
                cy = remoteY[id];
            } else continue;
            float size = id == myId ? 9 : 7;
            if (id == followed) {
                b.setColor(Color.WHITE);
                b.draw(ctx.tex.ring, x0 + cx * sx - 8, y0 + cy * sy - 8, 16, 16);
            }
            b.setColor(Palette.player(colorOf(id)));
            b.draw(ctx.tex.circle, x0 + cx * sx - size / 2, y0 + cy * sy - size / 2, size, size);
        }
        b.setColor(Color.WHITE);
    }

    /** "PIT EXIT IN n" while my car waits in its garage; the skip vote tally and key while the session runs. */
    private void drawQualifyingPrompts(Batch b, GameRenderContext r) {
        float wait = releaseIn();
        if (wait > 0 && phase != RaceSnapshot.PHASE_DONE) {
            int secs = (int) Math.ceil(wait);
            if (secs != garageShown) {
                garageShown = secs;
                garageText = "PIT EXIT IN " + secs;
            }
            if (phase == RaceSnapshot.PHASE_RUNNING) r.fonts.draw(b, FontStyle.RACE_24, garageText, 480, 360, Palette.GOLD, Align.center);
        }
        if (phase != RaceSnapshot.PHASE_RUNNING) return;
        if (skipText.isEmpty()) rebuildSkipText();
        r.fonts.draw(b, FontStyle.BODY_16, skipText, 480, SKIP_PROMPT_Y, myVote ? Palette.NEON_CYAN : Color.WHITE, Align.center);
    }

    private void drawFinishBanner(Batch b) {
        if (finishedAt < 0) return;
        float t = Math.min(1f, (time - finishedAt) / 0.5f);
        float x = MathUtils.lerp(-500, 480, Interpolation.swingOut.apply(t));
        String text = "FINISHED  P" + Math.max(1, myPlace);
        b.setColor(tmp.set(0, 0, 0, 0.6f));
        b.draw(ctx.tex.white, x - 260, 250, 520, 64);
        b.setColor(Color.WHITE);
        ctx.fonts.drawCentered(b, FontStyle.RACE_24, text, x, 282, Palette.GOLD);
    }

    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        if (track == null) return;
        if (predictor != null && predictor.hasAuthoritative) {
            CarState g = predictor.lastAuthoritative;
            float[] q = fx(g.x / 65536f, g.y / 65536f);
            r.fonts.draw(b, FontStyle.MONO_14, "Δ " + oneDecimal(predictor.lastCorrectionPx) + " px", q[0] + 20, q[1] + 30, Palette.DIAGNOSTIC, Align.left);
        }
        for (int id : seats) {
            if (id == myId || !visible(id)) continue;
            float[] q = fx(remoteX[id], remoteY[id]);
            int depth = snapshots.bufferDepth(id, renderTick);
            for (int i = 0; i < 4; i++) {
                b.setColor(i < depth ? Palette.DIAGNOSTIC : tmp.set(Palette.DIAGNOSTIC).mul(1, 1, 1, 0.25f));
                b.draw(r.tex.white, q[0] - 14 + i * 7, q[1] + 24, 5, 5);
            }
            if (modes[id] != SnapshotBuffer.Mode.INTERPOLATING) {
                r.fonts.draw(b, FontStyle.MONO_14, modes[id].name().toLowerCase(), q[0], q[1] + 44, Palette.DIAGNOSTIC, Align.center);
            }
        }
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.85f));
        b.draw(r.tex.white, 690, 150, 260, 110);
        b.setColor(Color.WHITE);
        float y = 250;
        r.fonts.draw(b, FontStyle.MONO_14, "interp delay " + Math.round(interpDelay * MS_PER_TICK) + " ms", 700, y, Palette.DIAGNOSTIC, Align.left);
        if (predictor != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "pending inputs " + predictor.pendingCount(), 700, y - 18, Palette.TEXT, Align.left);
            r.fonts.draw(b, FontStyle.MONO_14, "corr " + oneDecimal(predictor.lastCorrectionPx) + " / max " + oneDecimal(predictor.maxCorrectionPx) + " px", 700, y - 36, Palette.TEXT, Align.left);
        }
        r.fonts.draw(b, FontStyle.MONO_14, "undecodable " + undecodable, 700, y - 54, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "snapshot " + lastSnapshotBytes + " B", 700, y - 72, Palette.TEXT, Align.left);
    }

    private static String oneDecimal(float v) {
        return String.valueOf(Math.round(v * 10) / 10f);
    }

    private int extrapolatingCount() {
        int n = 0;
        for (int id : seats) if (id != myId && visible(id) && modes[id] != SnapshotBuffer.Mode.INTERPOLATING) n++;
        return n;
    }

    private int minBufferDepth() {
        double renderTick = this.renderTick;
        int min = Integer.MAX_VALUE;
        for (int id : seats) if (id != myId) min = Math.min(min, snapshots.bufferDepth(id, renderTick));
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    public boolean netGraphLines(StringBuilder line2, StringBuilder line3) {
        if (predictor != null) {
            line2.append("pred ").append(oneDecimal(predictor.lastCorrectionPx)).append(" px  max ").append(oneDecimal(predictor.maxCorrectionPx)).append(" px")
                    .append("  in x").append(ctx.debug.inputRedundancy);
        }
        line3.append("in ").append(Math.round(dilation.buffer() * 10) / 10f).append(" x").append(Math.round(dilation.factor() * 100) / 100f)
                .append("  buf ").append(minBufferDepth()).append("  delay ").append(Math.round(interpDelay * MS_PER_TICK))
                .append(manualDelay ? " ms manual" : " ms auto").append("  extrap ").append(extrapolatingCount()).append("  undec ").append(undecodable);
        return true;
    }

    /** Tick length multiplier for the fixed-step loop (time dilation). */
    public float tickLengthFactor() { return predictor == null ? 1f : (float) dilation.factor(); }

    /** The other cars still racing on a server tick, for contact prediction. */
    private int remotesAt(int serverTick, CarState[] out) {
        int n = 0;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || outPosition[id] != 0 || n == out.length) continue;
            if (snapshots.poseAtTick(id, serverTick, out[n])) presentIds[n++] = id;
        }
        return n;
    }

    /**
     * Cars near mine are drawn where my prediction has them: on my present tick, as the server collides them,
     * not an interpolation delay plus a round trip in the past. Otherwise a car close behind would hit me while
     * still drawn a car length back, and one I run into would be drawn inside mine.
     */
    private static final float PRESENT_NEAR_PX = 60f, PRESENT_FAR_PX = 120f, PRESENT_BLEND_RATE = 4f;
    private final int[] presentIds = new int[MAX];
    private final float[] presX = new float[MAX], presY = new float[MAX], presH = new float[MAX];
    private final float[] prevPresX = new float[MAX], prevPresY = new float[MAX], prevPresH = new float[MAX];
    private final float[] presentWeight = new float[MAX];
    private final boolean[] hasPresent = new boolean[MAX];

    private void takePresentRemotes() {
        java.util.Arrays.fill(hasPresent, false);
        for (int i = 0; i < predictor.remoteCount(); i++) {
            int id = presentIds[i];
            CarState r = predictor.remote(i);
            float x = r.x / 65536f, y = r.y / 65536f, h = r.heading / 65536f * MathUtils.PI2;
            boolean jump = Math.hypot(x - presX[id], y - presY[id]) > PRESENT_FAR_PX;
            prevPresX[id] = jump ? x : presX[id];
            prevPresY[id] = jump ? y : presY[id];
            prevPresH[id] = jump ? h : presH[id];
            presX[id] = x;
            presY[id] = y;
            presH[id] = h;
            hasPresent[id] = true;
        }
    }

    private void blendPresent(float delta) {
        float x = predictor.predicted.x / 65536f, y = predictor.predicted.y / 65536f;
        for (int id : seats) {
            if (id == myId || id >= MAX) continue;
            float want = 0;
            if (hasPresent[id] && visible(id)) {
                // near me on screen or near me where the server collides them: both need the present spot
                float d = (float) Math.min(Math.hypot(remoteX[id] - x, remoteY[id] - y), Math.hypot(presX[id] - x, presY[id] - y));
                want = MathUtils.clamp((PRESENT_FAR_PX - d) / (PRESENT_FAR_PX - PRESENT_NEAR_PX), 0f, 1f);
            }
            presentWeight[id] += MathUtils.clamp(want - presentWeight[id], -delta * PRESENT_BLEND_RATE, delta * PRESENT_BLEND_RATE);
        }
    }

    private final float[] drawPose = new float[3];

    /** Where a remote car is drawn: interpolated, moved towards its present position when it is near mine. */
    private float[] remoteDrawPose(int id, float alpha) {
        drawPose[0] = remoteX[id];
        drawPose[1] = remoteY[id];
        drawPose[2] = remoteH[id];
        float w = presentWeight[id];
        if (w <= 0) return drawPose;
        // a car missing from this tick's copies keeps its last spot while its weight fades (blendPresent)
        float px = MathUtils.lerp(prevPresX[id], presX[id], alpha) + presOffX[id];
        float py = MathUtils.lerp(prevPresY[id], presY[id], alpha) + presOffY[id];
        float ph = prevPresH[id] + angleDiff(presH[id], prevPresH[id]) * alpha;
        drawPose[0] = MathUtils.lerp(drawPose[0], px, w);
        drawPose[1] = MathUtils.lerp(drawPose[1], py, w);
        drawPose[2] = drawPose[2] + angleDiff(ph, drawPose[2]) * w;
        return drawPose;
    }

    private final CarState drawOwn = new CarState(), drawOther = new CarState();
    private final CarState[] drawPair = {drawOwn, drawOther};

    /**
     * Two drawn cars never overlap: my predicted car and a remote copy are separated on the predicted tick, but
     * their eased correction offsets differ, so for a moment the drawn remote could sit inside my car (and look
     * invisible) or cross it. The remote takes the whole push, so my car stays where my prediction has it.
     */
    private void keepClearOfOwn(float[] own, float[] at) {
        setDrawn(drawOwn, own);
        setDrawn(drawOther, at);
        int bx = drawOther.x, by = drawOther.y;
        if (CarCollisions.resolve(drawPair, track) == 0) return;
        at[0] += 2 * (drawOther.x - bx) / 65536f;
        at[1] += 2 * (drawOther.y - by) / 65536f;
    }

    private static void setDrawn(CarState c, float[] pose) {
        c.x = Math.round(pose[0] * 65536f);
        c.y = Math.round(pose[1] * 65536f);
        c.heading = Math.floorMod(Math.round(pose[2] / MathUtils.PI2 * 65536f), 65536);
        c.speed = 0;
        c.lat = 0;
    }

    private static float angleDiff(float a, float b) {
        return (float) Math.atan2(Math.sin(a - b), Math.cos(a - b));
    }

    public Object[] csvExtras() {
        return new Object[] {
                predictor != null ? predictor.lastCorrectionPx : null,
                predictor != null ? predictor.maxCorrectionPx : null,
                predictor != null ? predictor.pendingCount() : null,
                minBufferDepth(), extrapolatingCount(), lastSnapshotBytes, undecodable,
                Math.round(interpDelay * MS_PER_TICK)};
    }

    /** Screen-space rain streaks: each drop falls on its own fixed column and phase, so nothing is allocated. */
    private void drawRain(Batch b, GameRenderContext r) {
        b.setColor(RAIN_COLOR);
        for (int i = 0; i < RAIN_DROPS; i++) {
            float col = (i * 97.31f) % VIEW_W, phase = (i * 0.618f) % 1f, speed = RAIN_SPEED * (0.75f + (i % 5) * 0.08f);
            float y = VIEW_H - ((time * speed + phase * (VIEW_H + RAIN_LEN)) % (VIEW_H + RAIN_LEN));
            float x = col - (VIEW_H - y) * RAIN_SLANT;
            if (x < 0) x += VIEW_W;
            b.draw(r.tex.white, x, y, RAIN_W, RAIN_LEN);
        }
        b.setColor(Color.WHITE);
    }

    public void dispose() {
        if (rainId >= 0) ctx.audio.stopLoop(Sfx.RAIN, rainId);
        engine.stop();
        ctx.audio.stopLoop(Sfx.TYRE, tyreId);
        if (trackRenderer != null) trackRenderer.dispose();
        if (scene3d != null) scene3d.dispose();
    }
}
