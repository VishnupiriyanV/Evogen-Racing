package evogen.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.utils.Align;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import evogen.client.EvogenGame;
import evogen.client.games.race.RaceScene3D;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.common.game.GameConstants;
import evogen.common.game.WeekendPart;
import evogen.common.game.race.CarState;
import evogen.common.game.race.ReplayFile;
import evogen.common.game.race.ReplaySim;
import evogen.common.util.Log;

/**
 * Lists the saved replays and plays one back: the inputs are re-simulated with CarSim and
 * CarCollisions (ReplaySim) and drawn with RaceScene3D. Space play/pause, F ×1/×4, Left/Right
 * scrub 5 s (backwards = re-sim from the start), Tab next car, C chase/TV camera, Esc back.
 */
public final class ReplayScreen extends BaseScreen {
    public static final String DIR = "replays";
    private static final float TICK = 1f / GameConstants.TICK_HZ;
    private static final int FAST = 4, SCRUB_TICKS = 5 * GameConstants.TICK_HZ, MAX_LISTED = 10;
    private static final float LIST_W = 520, ROW_H = 34, LIST_TOP = 430;
    private static final float HUD_REFRESH = 0.25f, TOWER_X = 16, TOWER_Y = 470, TOWER_ROW = 20;

    private final Table list = new Table();
    private ReplaySim sim;
    private RaceScene3D scene;
    private boolean playing = true, tvCamera, closeCamera, cockpitCamera;
    private int speed = 1, followed;
    private float acc, hudWait;
    /** Photo mode: playback paused and every overlay hidden for a clean F2 screenshot; the hint fades after this many seconds. */
    private boolean photo;
    private float photoHint;
    private static final float PHOTO_HINT_SECONDS = 2f;
    private String title = "", error;
    private final StringBuilder clock = new StringBuilder();
    private final List<Integer> order = new ArrayList<>();
    private final List<String> rows = new ArrayList<>();
    private String state = "";

    public ReplayScreen(EvogenGame game) {
        super(game);
        buildList();
        stage.addActor(list);
    }

    /** Replays written by a hosted or local server, newest first. */
    static List<Path> files() {
        List<Path> out = new ArrayList<>();
        for (Path dir : new Path[] {EvogenGame.outputPath(DIR), Path.of(DIR).toAbsolutePath()}) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(p -> p.toString().endsWith(ReplayFile.EXTENSION) && !out.contains(p)).forEach(out::add);
            } catch (IOException e) {
                Log.warn("cannot list %s: %s", dir, e);
            }
        }
        out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
        return out;
    }

    private void buildList() {
        list.clear();
        list.setBounds(480 - LIST_W / 2, 40, LIST_W, LIST_TOP - 40);
        list.top();
        list.defaults().width(LIST_W).height(ROW_H).spaceBottom(6);
        List<Path> files = files();
        if (files.isEmpty()) {
            list.add(new Label("No replays yet: every qualifying and race is saved to replays/.", game.ui.skin, "muted")).row();
        }
        for (Path p : files.subList(0, Math.min(MAX_LISTED, files.size()))) {
            String name = p.getFileName().toString().replace(ReplayFile.EXTENSION, "");
            list.add(game.ui.button(name, "secondary", () -> open(p))).row();
        }
        list.add(game.ui.button("BACK", "default", this::back)).width(180).height(44).padTop(10);
    }

    private void open(Path file) {
        try {
            ReplayFile f = ReplayFile.read(ByteBuffer.wrap(Files.readAllBytes(file)));
            WeekendPart part = WeekendPart.fromCode(f.part);
            sim = new ReplaySim(f);
            // replays do not record the time of day: they play back at night
            evogen.client.games.race.Lighting lighting = evogen.client.games.race.Lighting.of(
                    evogen.common.game.SessionCodec.NIGHT, sim.track().wet());
            scene = new RaceScene3D(sim.track(), game.scene3D, game.models3D, lighting);
            game.scene3D.setMood(lighting.ambient(), lighting.sun());
            game.scene3D.setSunDirection(lighting.sunX(), lighting.sunY(), lighting.sunZ());
            game.scene3D.enableShadows(50);
            title = "REPLAY · " + sim.track().name.toUpperCase() + " · " + part.displayName.toUpperCase();
            followed = 0;
            playing = true;
            speed = 1;
            acc = 0;
            error = null;
            list.setVisible(false);
            refreshOrder();
        } catch (IOException | RuntimeException e) {
            if (scene != null) scene.dispose();
            scene = null;
            sim = null;
            error = file.getFileName() + ": " + e.getMessage();
            Log.warn("replay %s", error);
        }
    }

    private void closeReplay() {
        if (scene != null) scene.dispose();
        game.scene3D.disableShadows();
        scene = null;
        sim = null;
        list.setVisible(true);
    }

    private boolean back() {
        if (sim != null) {
            closeReplay();
            return true;
        }
        game.setScreenWithFade(new MenuScreen(game));
        return true;
    }

    @Override
    protected boolean onBack() { return back(); }

    @Override
    protected boolean onKey(int keycode) {
        if (keycode == Input.Keys.ESCAPE) return back();
        if (sim == null) return false;
        switch (keycode) {
            case Input.Keys.SPACE -> playing = !playing;
            case Input.Keys.P -> {
                photo = !photo;
                photoHint = PHOTO_HINT_SECONDS;
                if (photo) playing = false;
            }
            case Input.Keys.F, Input.Keys.NUM_4 -> speed = speed == 1 ? FAST : 1;
            case Input.Keys.RIGHT -> scrub(SCRUB_TICKS);
            case Input.Keys.LEFT -> scrub(-SCRUB_TICKS);
            case Input.Keys.HOME -> scrub(-sim.tick());
            case Input.Keys.TAB -> followed = (followed + 1) % sim.file().cars();
            case Input.Keys.C -> {
                // chase, close chase, cockpit, TV
                if (tvCamera) tvCamera = false;
                else if (cockpitCamera) {
                    cockpitCamera = false;
                    tvCamera = true;
                } else if (closeCamera) {
                    closeCamera = false;
                    cockpitCamera = true;
                } else closeCamera = true;
            }
            default -> { return false; }
        }
        refreshOrder();
        return true;
    }

    private void scrub(int ticks) {
        sim.seek(sim.tick() + ticks);
        acc = 0;
        refreshOrder();
    }

    @Override
    protected boolean drawsBackground() { return sim == null; }

    @Override
    protected void update(float delta) {
        if (sim == null) return;
        if (playing) {
            acc += Math.min(delta, 0.25f) * speed;
            while (acc >= TICK && !sim.atEnd()) {
                sim.step();
                acc -= TICK;
            }
            if (sim.atEnd()) acc = 0;
        }
        hudWait -= delta;
        if (hudWait <= 0) {
            hudWait = HUD_REFRESH;
            refreshOrder();
        }
    }

    private void refreshOrder() {
        order.clear();
        Map<Integer, Integer> places = sim.placements();
        for (int id : sim.file().grid) order.add(id);
        order.sort(Comparator.comparingInt(places::get));
        rows.clear();
        for (int i = 0; i < order.size(); i++) rows.add("P" + (i + 1) + "  CAR " + order.get(i) + "  L" + sim.lapsDone(order.get(i)));
        state = sim.atEnd() ? "END" : playing ? (speed == 1 ? "PLAY" : "PLAY x" + speed) : "PAUSED";
        clock.setLength(0);
        appendTime(clock, Math.max(0, sim.tick() - sim.file().countdownTicks));
        clock.append(" / ");
        appendTime(clock, Math.max(0, sim.file().ticks - sim.file().countdownTicks));
    }

    private static void appendTime(StringBuilder s, int ticks) {
        int ms = ticks * 1000 / GameConstants.TICK_HZ;
        s.append(ms / 60000).append(':');
        int sec = ms / 1000 % 60;
        if (sec < 10) s.append('0');
        s.append(sec).append('.');
        int milli = ms % 1000;
        if (milli < 100) s.append('0');
        if (milli < 10) s.append('0');
        s.append(milli);
    }

    @Override
    protected void render3D(float delta) {
        if (sim == null) return;
        float alpha = playing && !sim.atEnd() ? acc / TICK : 1f;
        int[] grid = sim.file().grid;
        float fx = 0, fy = 0, fh = 0;
        for (int s = 0; s < grid.length; s++) {
            int id = grid[s];
            CarState a = sim.previous(id), c = sim.car(id);
            float x = MathUtils.lerp(a.x, c.x, alpha) / 65536f, y = MathUtils.lerp(a.y, c.y, alpha) / 65536f;
            int dh = (short) (c.heading - a.heading);
            float h = (a.heading + dh * alpha) / 65536f * MathUtils.PI2;
            scene.placeCar(id, id, x, y, h, c.speed < a.speed - 1000, c.drsOpen);
            if (s == followed) {
                fx = x;
                fy = y;
                fh = h;
            }
        }
        if (!sim.running() && sim.tick() < sim.file().countdownTicks / 2) scene.gridShot((float) sim.tick() / sim.file().countdownTicks * 2);
        else if (tvCamera) scene.tv(fx, fy, fh, Gdx.graphics.getDeltaTime());
        else if (cockpitCamera) scene.cockpit(fx, fy, fh, Gdx.graphics.getDeltaTime());
        else scene.follow(fx, fy, fh, Gdx.graphics.getDeltaTime(), closeCamera);
        scene.render(0, 0);
    }

    @Override
    protected void drawContent(Batch b, float delta) {
        if (sim != null) return;
        game.fonts.draw(b, FontStyle.TITLE_48, "REPLAYS", 480, 500, Palette.TEXT, Align.center);
        if (error != null) game.fonts.draw(b, FontStyle.BODY_16, error, 480, 20, Palette.DANGER, Align.center);
    }

    @Override
    protected void drawOverlay(Batch b, float delta) {
        if (sim == null) return;
        if (photo) {
            photoHint -= delta;
            if (photoHint > 0) {
                game.fonts.draw(b, FontStyle.MONO_14, "PHOTO MODE   F2 saves a screenshot   LEFT/RIGHT scrub   TAB car   C camera   P back",
                        480, 16, Palette.TEXT_MUTED, Align.center);
            }
            return;
        }
        game.fonts.draw(b, FontStyle.BUTTON_24, title, 480, 525, Palette.TEXT, Align.center);
        game.fonts.draw(b, FontStyle.MONO_14, clock, 480, 495, Palette.NEON_CYAN, Align.center);
        game.fonts.draw(b, FontStyle.MONO_14, state, 944, 525, Palette.GOLD, Align.right);
        int followedId = sim.file().grid[followed];
        for (int i = 0; i < order.size(); i++) {
            int id = order.get(i);
            Color c = id == followedId ? Palette.GOLD : Palette.player(id);
            game.fonts.draw(b, FontStyle.MONO_14, rows.get(i), TOWER_X, TOWER_Y - i * TOWER_ROW, c, Align.left);
        }
        game.fonts.draw(b, FontStyle.MONO_14, "SPACE play/pause   F x4   LEFT/RIGHT 5 s   TAB car   C camera   P photo   ESC back",
                480, 16, Palette.TEXT_MUTED, Align.center);
    }

    @Override
    public void dispose() {
        if (scene != null) scene.dispose();
        super.dispose();
    }
}
