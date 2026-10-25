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
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.RaceCodec;
import evogen.common.game.race.RaceSnapshot;
import evogen.common.game.race.KartItems;
import evogen.common.game.race.RemoteCar;
import evogen.common.game.race.Track;
import evogen.common.game.race.Tracks;
import evogen.common.net.Header;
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
    private static final float CONTACT_PX = 24f, SPARK_COOLDOWN = 0.25f;
    private static final int LIGHTS = 5;
    private static final float LIGHTS_HOLD = 0.5f;
    private static final float GRID_SHOT_END = 1.0f;
    private static final float KMH_PER_PX_S = 1.75f;
    private static final int BRAKE_DECEL_QS = 90;
    private static final float BRAKE_LIGHT_HOLD = 0.3f;
    private static final float ENGINE_IDLE_VOLUME = 0.55f, ENGINE_VOLUME = 1f;
    private static final float TYRE_VOLUME = 0.9f, TYRE_MIN_SPEED = 0.55f, SOUND_SMOOTHING = 8f;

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
    private final ByteBuffer out = ByteBuffer.allocate(2 + 3 * RaceCodec.MAX_INPUTS);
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
    /** E-NET-4: the delay follows snapshot jitter and loss until [ or ] is pressed (manual override). */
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
    private boolean tvCameras;
    private boolean spectator;
    private int followed = -1;
    private float hudDelta;

    private final RaceTiming.Listener announcer = new RaceTiming.Listener() {
        @Override public void leaderLap(int lap, boolean finalLap) {
            if (finalLap) hud.lowerThird("FINAL LAP", null, BroadcastHud.liveRed());
            else hud.lowerThird("LAP " + lap, "OF " + track.laps, Palette.NEON_CYAN);
        }

        @Override public void fastestLap(int id, float seconds) {
            hud.lowerThird("FASTEST LAP", nameOf(id).toUpperCase() + "  " + BroadcastHud.lapTime(seconds), BroadcastHud.fastestLapColor());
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
            else if (ev == RaceCodec.EV_ELIMINATED) onEliminated(RaceCodec.readEliminated(body));
            else if (ev == RaceCodec.EV_ITEM_GOT) onItemGot(RaceCodec.readItemGot(body));
            else if (ev == RaceCodec.EV_ITEM_USED) onItemUsed(RaceCodec.readItemUsed(body));
            else if (ev == RaceCodec.EV_OIL_HIT) onOilHit(RaceCodec.readOilHit(body));
            else if (ev == RaceCodec.EV_BOX_TAKEN) onBoxTaken(RaceCodec.readBoxTaken(body));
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
        remoteBrakes(s);
        if (s.phase() == RaceSnapshot.PHASE_COUNTDOWN) countdownEnd = time + s.ticksLeft() * TICK_SECONDS;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && s.phase() != RaceSnapshot.PHASE_COUNTDOWN && raceStart < 0) raceStart = time;
        phase = s.phase();
        ticksLeft = s.ticksLeft();
        if (predictor != null) {
            predictor.drsEligible = s.drsEligible();
            predictor.reconcile(s.own(), s.lastProcessed(), s.serverTick());
        }
    }

    // ---- kart mode (E-GAME-7): the view only animates what the server said ----
    private static final int MAX_OIL = KartItems.MAX_SLICKS;
    private final int[] oilX = new int[MAX_OIL], oilY = new int[MAX_OIL];
    private int oilCount;
    private int[] boxX = new int[0], boxY = new int[0];
    private float[] boxBackAt = new float[0];
    private static final float BOX_SPIN_DEG_S = 90f;

    private void onItemGot(int[] e) {
        if (e[0] == myId) hud.lowerThird("ITEM", KartItems.NAMES[Math.min(e[1], KartItems.NAMES.length - 1)], Palette.GOLD);
    }

    private void onItemUsed(int[] e) {
        int id = e[0], item = e[1];
        if (item == KartItems.OIL) {
            if (oilCount == MAX_OIL) removeOil(0);
            oilX[oilCount] = e[2];
            oilY[oilCount++] = e[3];
        }
        if (id != myId && item >= 0 && item < KartItems.NAMES.length) {
            hud.lowerThird(nameOf(id).toUpperCase(), KartItems.NAMES[item], Palette.GOLD);
        }
    }

    private void onOilHit(int[] e) {
        for (int i = 0; i < oilCount; i++) {
            if (oilX[i] == e[1] && oilY[i] == e[2]) {
                removeOil(i);
                break;
            }
        }
        if (e[0] == myId) {
            hud.lowerThird("OIL!", null, BroadcastHud.liveRed());
            ctx.audio.play(Sfx.THUD);
        }
    }

    private void removeOil(int i) {
        for (int k = i + 1; k < oilCount; k++) {
            oilX[k - 1] = oilX[k];
            oilY[k - 1] = oilY[k];
        }
        oilCount--;
    }

    private void onBoxTaken(int[] e) {
        if (e[0] < boxBackAt.length) boxBackAt[e[0]] = time + e[1] * TICK_SECONDS;
    }

    private void showKartItems() {
        if (track == null || !track.kart || scene3d == null) return;
        if (boxX.length == 0) {
            int[][] b = KartItems.boxPositions(track);
            boxX = b[0];
            boxY = b[1];
            boxBackAt = new float[boxX.length];
        }
        for (int i = 0; i < boxX.length; i++) if (time >= boxBackAt[i]) scene3d.showItemBox(i, boxX[i], boxY[i], time * BOX_SPIN_DEG_S + i * 40);
        scene3d.beginOil();
        for (int i = 0; i < oilCount; i++) scene3d.showOil(oilX[i], oilY[i]);
    }

    private void onLap(int[] lap) {
        int id = lap[0], lapTicks = lap[2], best = lap[3];
        if (id < 0 || id >= MAX) return;
        bestLap[id] = best;
        boolean overall = lapTicks < fastestLap;
        if (overall) fastestLap = lapTicks;
        if (!qualifying) return;
        float seconds = lapTicks * TICK_SECONDS;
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
        scene3d = new RaceScene3D(track, ctx.scene, ctx.models);
        timing = new RaceTiming(track, seats);
        if (track.wet()) {
            // rain (E-GAME-5): a darker, bluer night and a dimmer sun; the road gets a wet sheen in RaceScene3D
            ctx.scene.setMood(new Color(0.22f, 0.24f, 0.32f, 1f), new Color(0.52f, 0.56f, 0.66f, 1f));
            rainId = ctx.audio.loop(Sfx.RAIN);
            ctx.audio.shapeLoop(Sfx.RAIN, rainId, RAIN_VOLUME, 1f);
        } else {
            ctx.scene.setMood(new Color(0.30f, 0.30f, 0.42f, 1f), new Color(0.78f, 0.78f, 0.86f, 1f));
        }
        ctx.scene.setSunDirection(-0.25f, -1f, -0.4f);
        ctx.scene.enableShadows(50);
        int seat = seatOf(myId);
        if (seat >= 0) predictor = new RacePredictor(track, seat);
        // E-NET-6: predict bumps with the other cars in a race (qualifying cars are ghosts)
        if (predictor != null && !qualifying) predictor.setRemotes(this::remotesAt);
        tvCameras = predictor == null;
        if (qualifying && seats.length == 1 && predictor != null) ghostView = GhostView.load(track);
        ctx.banner.show(qualifying ? "QUALIFYING" : track.name.toUpperCase(), Palette.NEON_CYAN, 1.0f);
    }

    public void fixedTick() {
        if (predictor == null || ctx.session() == null) return;
        int b = input.buttons();
        boolean allowed = phase == RaceSnapshot.PHASE_RUNNING || phase == RaceSnapshot.PHASE_FINISHING;
        lastButtons = allowed && !predictor.predicted.finished ? b : 0;
        feedTowCars();
        predictor.predict(b, allowed);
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
        predictor.setTowCarsPx(towXs, towYs, towHs, towSs, n, interpDelay + predictor.pendingCount());
    }

    public boolean keyDown(int keycode) {
        if (keycode == Input.Keys.C) {
            if (!spectator) tvCameras = !tvCameras;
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
        sampleRemotes();
        if (predictor != null) {
            updateOwn(delta);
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

    private void sampleRemotes() {
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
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
        boolean steering = (lastButtons & (Buttons.LEFT | Buttons.RIGHT)) != 0;
        boolean offTrack = !track.isOnTrack(p.x >> 16, p.y >> 16);
        // a slide (sideways velocity, E-GAME-3) squeals at any speed, louder the more the car is sideways
        float slide = Math.min(1f, Math.abs(p.lat) / (float) CarSim.MAX_SPEED * 3f);
        float wantTyre = !p.finished && speed > TYRE_MIN_SPEED && (steering || offTrack) ? speed : 0;
        wantTyre = Math.max(wantTyre, p.finished ? 0 : slide);
        tyreLevel += (wantTyre - tyreLevel) * k;
        float engineVolume = ENGINE_IDLE_VOLUME + (ENGINE_VOLUME - ENGINE_IDLE_VOLUME) * Math.min(1f, speed);
        if (p.finished) engineVolume *= 0.4f;
        engine.update(speed, engineVolume, k);
        ctx.audio.shapeLoop(Sfx.TYRE, tyreId, TYRE_VOLUME * tyreLevel, 0.9f + 0.2f * speed);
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
        }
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

    private void contactSparks(float delta) {
        sparkCooldown -= delta;
        if (sparkCooldown > 0) return;
        float x = predictor.predicted.x / 65536f, y = predictor.predicted.y / 65536f;
        for (int id : seats) {
            if (id == myId || !visible(id)) continue;
            if (Math.hypot(remoteX[id] - x, remoteY[id] - y) < CONTACT_PX) {
                sparkCooldown = SPARK_COOLDOWN;
                float mx = (remoteX[id] + x) / 2, my = (remoteY[id] + y) / 2;
                { float[] q = fx(mx, my); ctx.particles.burst(q[0], q[1], 14, 80, 260, -120, 0.35f, Palette.GOLD, Color.WHITE, Palette.CTA); }
                ctx.audio.play(Sfx.THUD, 0.6f, 1.2f);
                ctx.shake.shake(3, 0.15f);
                return;
            }
        }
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
        for (int id : seats) {
            if (id == myId || !visible(id)) continue;
            RemoteCar rc = snapshots.latest(id);
            boolean braking = time >= brakeFrom[id] && time < brakeUntil[id];
            scene3d.placeCar(id, colorOf(id), remoteX[id], remoteY[id], remoteH[id], braking, rc != null && rc.drsOpen());
        }
        if (predictor != null) {
            float[] own = ownPose(alpha);
            boolean braking = (lastButtons & Buttons.BRAKE) != 0;
            scene3d.placeCar(myId, colorOf(myId), own[0], own[1], own[2], braking, predictor.predicted.drsOpen);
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
        showKartItems();
        scene3d.render(0, 0);
    }

    private void aimCamera(float alpha) {
        float delta = Gdx.graphics.getDeltaTime();
        float left = countdownEnd - time;
        if (phase == RaceSnapshot.PHASE_COUNTDOWN && left > GRID_SHOT_END) {
            float len = Math.max(0.1f, countdownTotal - GRID_SHOT_END);
            scene3d.gridShot(1f - (left - GRID_SHOT_END) / len);
            return;
        }
        followed = followedCar();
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
        if (tvCameras) scene3d.tv(x, y, h, delta);
        else scene3d.follow(x, y, h, delta);
    }

    private final float[] ownPoseOut = new float[3];

    /** With prediction off (P) the inputs still flow, but the driver sees only the server's answer. */
    private boolean showAuthoritative() {
        return ctx.debug.predictionOff && predictor.hasAuthoritative;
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
        ownPoseOut[2] = (a.heading + dh * alpha) / 65536f * MathUtils.PI2;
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
        }
        cameraHint.setLength(0);
        if (spectator) cameraHint.append("SPECTATOR  ·  CAM  TV");
        else cameraHint.append(tvCameras ? "CAM  TV" : "CAM  ONBOARD").append("   [C] switch");
    }

    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        if (track == null) {
            r.fonts.draw(b, FontStyle.RACE_24, "LOADING TRACK…", VIEW_W / 2, VIEW_H / 2, Palette.NEON_CYAN, Align.center);
            return;
        }
        b.setColor(Color.WHITE);
        if (track.wet()) drawRain(b, r);
        b.draw(r.tex.vignette, 0, 0, VIEW_W, VIEW_H);
        if (track.worldW > VIEW_W || track.worldH > VIEW_H) drawMinimap(b);
        drawTower(b);
        hud.drawLive(b, time);
        drawStartLights(b);
        hud.drawLowerThird(b);
        if (predictor != null) {
            hud.drawTelemetry(b, hudDelta, (lastButtons & Buttons.THROTTLE) != 0, (lastButtons & Buttons.BRAKE) != 0);
            hud.drawDrs(b, drsState());
            if (track.kart) {
                CarState p = predictor.predicted;
                hud.drawItem(b, KartItems.NAMES[Math.min(p.item, KartItems.NAMES.length - 1)],
                        p.boostTicks / (float) CarSim.BOOST_TICKS, p.shieldTicks / (float) CarSim.SHIELD_TICKS);
            }
            if (track.tyres) {
                CarState p = predictor.predicted;
                hud.drawTyres(b, 1f - p.tyreWear / (float) CarSim.WEAR_MAX, p.pitTicks / (float) CarSim.PIT_STOP_TICKS,
                        track.inPitLane(p.x >> 16, p.y >> 16));
            }
            if (ghostView != null && ghostView.hasDelta()) hud.drawGhostDelta(b, ghostView.deltaTicks());
        }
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
        hud.drawCameraHint(b, cameraHint, rows);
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
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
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
        double renderTick = clock.isSynced() ? clock.estimateTick(System.nanoTime()) - interpDelay : 0;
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

    /** Tick length multiplier for the fixed-step loop (E-NET-5 time dilation). */
    public float tickLengthFactor() { return predictor == null ? 1f : (float) dilation.factor(); }

    /** The other cars still racing on a server tick, for contact prediction. */
    private int remotesAt(int serverTick, CarState[] out) {
        int n = 0;
        for (int id : seats) {
            if (id == myId || id < 0 || id >= MAX || outPosition[id] != 0 || n == out.length) continue;
            if (snapshots.poseAtTick(id, serverTick, out[n])) n++;
        }
        return n;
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
