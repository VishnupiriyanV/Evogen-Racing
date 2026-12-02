package evogen.client.screens;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Align;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import evogen.client.EvogenGame;
import evogen.client.services.FontStyle;
import evogen.client.services.Palette;
import evogen.common.game.GameConstants;
import evogen.common.game.race.Buttons;
import evogen.common.game.race.CarSim;
import evogen.common.game.race.CarState;
import evogen.common.game.race.Track;
import evogen.common.game.race.TrackFile;
import evogen.common.util.Log;

/**
 * Draw a circuit with the mouse and test-drive it. Left click adds a point after the
 * selected one (or picks a point to drag), right click / Delete removes it, T test-drives
 * (W A S D, the real CarSim on the built track), N names it, S saves {@code tracks/<name>.trk},
 * L loads the next saved file, +/- road width, Esc back. The server loads the folder at start-up,
 * so a saved track can go on the calendar (--calendar=name).
 */
public final class TrackEditorScreen extends BaseScreen {
    public static final String DIR = "tracks";
    private static final float TICK = 1f / GameConstants.TICK_HZ;
    private static final int WORLD_W = 2400, WORLD_H = 1500, DEFAULT_HALF_WIDTH = 36;
    private static final float VIEW_X = 20, VIEW_Y = 40, VIEW_W = 920, VIEW_H = 440;
    private static final float PICK_PX = 9, POINT_PX = 4.5f;
    private static final int MARGIN = 80, MIN_HALF = TrackFile.MIN_HALF_WIDTH, MAX_HALF = TrackFile.MAX_HALF_WIDTH;

    private final List<int[]> points = new ArrayList<>();
    private int selected = -1, halfWidth = DEFAULT_HALF_WIDTH, loadIndex;
    private boolean dragging, driving, naming, skipTyped;
    private String name = "Custom", status = "Click to place points in driving order. T test-drive, S save.";
    private Track built;
    private final CarState car = new CarState(), prev = new CarState();
    private float acc, alpha;
    private final Vector2 v = new Vector2();
    private final StringBuilder nameEdit = new StringBuilder();

    public TrackEditorScreen(EvogenGame game) {
        super(game);
    }

    @Override
    public void show() {
        Gdx.input.setInputProcessor(new InputMultiplexer(game.keys, stage, new InputAdapter() {
            @Override public boolean keyDown(int keycode) { return onKey(keycode); }
            @Override public boolean keyTyped(char c) { return typed(c); }
            @Override public boolean touchDown(int x, int y, int pointer, int button) { return press(x, y, button); }
            @Override public boolean touchDragged(int x, int y, int pointer) { return drag(x, y); }
            @Override public boolean touchUp(int x, int y, int pointer, int button) { dragging = false; return true; }
        }));
    }

    private float scale() { return Math.min(VIEW_W / WORLD_W, VIEW_H / WORLD_H); }

    /** The built track is enlarged by CarSim's scale (TrackFile.build); this brings it back to the drawing. */
    private static final float DOWN = (float) evogen.common.game.race.CarSim.SCALE_DEN / evogen.common.game.race.CarSim.SCALE_NUM;

    private float sx(float wx) { return VIEW_X + wx * scale(); }
    private float sy(float wy) { return VIEW_Y + wy * scale(); }

    /** Screen pixel (window coordinates) to world px, clamped inside the world margin. */
    private int[] toWorld(int x, int y) {
        game.viewport.unproject(v.set(x, y));
        int wx = Math.round((v.x - VIEW_X) / scale()), wy = Math.round((v.y - VIEW_Y) / scale());
        return new int[] {MathUtils.clamp(wx, MARGIN, WORLD_W - MARGIN), MathUtils.clamp(wy, MARGIN, WORLD_H - MARGIN)};
    }

    private int pick(int[] w) {
        float r = PICK_PX / scale();
        for (int i = 0; i < points.size(); i++) {
            int[] p = points.get(i);
            if (Math.hypot(p[0] - w[0], p[1] - w[1]) <= r) return i;
        }
        return -1;
    }

    private boolean press(int x, int y, int button) {
        if (driving || naming) return false;
        int[] w = toWorld(x, y);
        int hit = pick(w);
        if (button == Input.Buttons.RIGHT) {
            if (hit >= 0) remove(hit);
            return true;
        }
        if (hit >= 0) {
            selected = hit;
            dragging = true;
        } else if (points.size() < TrackFile.MAX_POINTS) {
            int at = selected >= 0 ? selected + 1 : points.size();
            points.add(at, w);
            selected = at;
            dragging = true;
            built = null;
        }
        return true;
    }

    private boolean drag(int x, int y) {
        if (!dragging || selected < 0) return false;
        points.set(selected, toWorld(x, y));
        built = null;
        return true;
    }

    private void remove(int i) {
        points.remove(i);
        selected = Math.min(selected, points.size() - 1);
        built = null;
    }

    private TrackFile.Data data() {
        int n = points.size();
        int[] xs = new int[n], ys = new int[n];
        for (int i = 0; i < n; i++) {
            xs[i] = points.get(i)[0];
            ys[i] = points.get(i)[1];
        }
        return new TrackFile.Data(name, WORLD_W, WORLD_H, halfWidth, 3, n > 0 ? xs[0] : 0, n > 0 ? ys[0] : 0, xs, ys,
                new int[0], new int[0], new int[0], new int[0]);
    }

    private boolean build() {
        try {
            built = TrackFile.build(data());
            return true;
        } catch (IllegalArgumentException e) {
            status = "Cannot build: " + e.getMessage();
            return false;
        }
    }

    private void testDrive() {
        if (driving) {
            driving = false;
            status = "Editing.";
            return;
        }
        if (!build()) return;
        car.reset(built, 0);
        prev.copyFrom(car);
        acc = 0;
        driving = true;
        status = "Test-driving: W A S D, T to stop.";
    }

    private void save() {
        if (!build()) return;
        Path file = Path.of(DIR, name.toLowerCase().replaceAll("[^a-z0-9]+", "-") + TrackFile.EXTENSION);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, TrackFile.write(data()));
            status = "Saved " + file + " — the server loads it at start-up (--calendar=" + name.toLowerCase() + ").";
            Log.info("track editor saved %s", file.toAbsolutePath());
        } catch (IOException e) {
            status = "Save failed: " + e.getMessage();
        }
    }

    private void loadNext() {
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(Path.of(DIR))) {
            try (Stream<Path> s = Files.list(Path.of(DIR))) {
                s.filter(p -> p.toString().endsWith(TrackFile.EXTENSION)).sorted().forEach(files::add);
            } catch (IOException e) {
                status = "Cannot list " + DIR + ": " + e.getMessage();
                return;
            }
        }
        if (files.isEmpty()) {
            status = "No saved tracks in " + DIR + "/.";
            return;
        }
        Path f = files.get(loadIndex++ % files.size());
        try {
            TrackFile.Data d = TrackFile.parse(Files.readString(f));
            if (d.worldW() > WORLD_W || d.worldH() > WORLD_H) {
                status = f.getFileName() + " is larger than the editor's " + WORLD_W + " x " + WORLD_H + " world.";
                return;
            }
            points.clear();
            for (int i = 0; i < d.xs().length; i++) points.add(new int[] {d.xs()[i], d.ys()[i]});
            name = d.name();
            halfWidth = d.halfWidth();
            selected = points.size() - 1;
            built = null;
            status = "Loaded " + f.getFileName() + ".";
        } catch (IOException | IllegalArgumentException e) {
            status = "Cannot load " + f.getFileName() + ": " + e.getMessage();
        }
    }

    private boolean typed(char c) {
        if (!naming) return false;
        if (skipTyped) {
            skipTyped = false; // the N that opened the name field
            return true;
        }
        if (c == '\b' && nameEdit.length() > 0) nameEdit.setLength(nameEdit.length() - 1);
        else if ((Character.isLetterOrDigit(c) || c == ' ') && nameEdit.length() < TrackFile.MAX_NAME) nameEdit.append(c);
        return true;
    }

    @Override
    protected boolean onKey(int keycode) {
        if (naming) {
            if (keycode == Input.Keys.ENTER || keycode == Input.Keys.ESCAPE) {
                if (keycode == Input.Keys.ENTER && !nameEdit.toString().isBlank()) name = nameEdit.toString().strip();
                naming = false;
                built = null;
            }
            return true;
        }
        switch (keycode) {
            case Input.Keys.ESCAPE -> {
                if (driving) testDrive();
                else game.setScreenWithFade(new MenuScreen(game));
            }
            case Input.Keys.T -> testDrive();
            case Input.Keys.S -> { if (!driving) save(); }
            case Input.Keys.L -> { if (!driving) loadNext(); }
            case Input.Keys.N -> {
                if (!driving) {
                    naming = true;
                    skipTyped = true;
                    nameEdit.setLength(0);
                    nameEdit.append(name);
                }
            }
            case Input.Keys.FORWARD_DEL, Input.Keys.DEL -> { if (!driving && selected >= 0) remove(selected); }
            case Input.Keys.PLUS, Input.Keys.EQUALS -> { halfWidth = Math.min(MAX_HALF, halfWidth + 2); built = null; }
            case Input.Keys.MINUS -> { halfWidth = Math.max(MIN_HALF, halfWidth - 2); built = null; }
            default -> { return false; }
        }
        return true;
    }

    @Override
    protected void update(float delta) {
        if (!driving) return;
        acc += Math.min(delta, 0.25f);
        while (acc >= TICK) {
            int b = 0;
            if (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)) b |= Buttons.THROTTLE;
            if (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)) b |= Buttons.BRAKE;
            if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) b |= Buttons.LEFT;
            if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) b |= Buttons.RIGHT;
            prev.copyFrom(car);
            CarSim.step(car, b, false, built);
            acc -= TICK;
        }
        alpha = acc / TICK;
    }

    @Override
    protected boolean drawsBackground() { return false; }

    @Override
    protected void drawContent(Batch b, float delta) {
        b.setColor(Palette.BG);
        b.draw(game.tex.white, 0, 0, 960, 540);
        b.setColor(com.badlogic.gdx.graphics.Color.WHITE);
    }

    @Override
    protected void drawOverlay(Batch b, float delta) {
        b.end();
        ShapeRenderer s = game.shapes;
        s.setProjectionMatrix(game.viewport.getCamera().combined);
        Gdx.gl.glEnable(GL20.GL_BLEND);
        s.begin(ShapeRenderer.ShapeType.Filled);
        s.setColor(Palette.PANEL);
        s.rect(VIEW_X, VIEW_Y, WORLD_W * scale(), WORLD_H * scale());
        float k = scale();
        Track road = built != null ? built : null;
        if (road != null) {
            // the built track is enlarged by the sim's scale (TrackFile.build): drawn back at the drawing's scale
            float d = DOWN;
            s.setColor(Palette.TEXT_MUTED);
            for (int i = 0; i < road.xs.length; i++) {
                int j = (i + 1) % road.xs.length;
                s.rectLine(sx(road.xs[i] * d), sy(road.ys[i] * d), sx(road.xs[j] * d), sy(road.ys[j] * d), road.halfWidth * 2 * k * d);
                s.circle(sx(road.xs[i] * d), sy(road.ys[i] * d), road.halfWidth * k * d, 12);
            }
            s.setColor(Palette.GOLD);
            for (int c = 0; c < road.checkpointCount(); c++) s.circle(sx(road.cpX[c] * d), sy(road.cpY[c] * d), 3);
        } else {
            s.setColor(Palette.TEXT_MUTED);
            for (int i = 0; i + 1 < points.size() || (points.size() > 2 && i < points.size()); i++) {
                int[] a = points.get(i), c = points.get((i + 1) % points.size());
                s.rectLine(sx(a[0]), sy(a[1]), sx(c[0]), sy(c[1]), Math.max(1.5f, halfWidth * 2 * k));
            }
        }
        for (int i = 0; i < points.size(); i++) {
            int[] p = points.get(i);
            s.setColor(i == selected ? Palette.NEON_CYAN : i == 0 ? Palette.SUCCESS : Palette.TEXT);
            s.circle(sx(p[0]), sy(p[1]), POINT_PX, 10);
        }
        if (driving) {
            float x = MathUtils.lerp(prev.x, car.x, alpha) / 65536f * DOWN, y = MathUtils.lerp(prev.y, car.y, alpha) / 65536f * DOWN;
            float h = car.heading / 65536f * MathUtils.PI2;
            s.setColor(Palette.player(0));
            s.rectLine(sx(x), sy(y), sx(x) + MathUtils.cos(h) * 8, sy(y) + MathUtils.sin(h) * 8, 5);
            s.circle(sx(x), sy(y), 3.5f, 10);
        }
        s.end();
        b.begin();
        game.fonts.draw(b, FontStyle.RACE_24, "TRACK EDITOR", 20, 528, Palette.NEON_CYAN, Align.left);
        String title = naming ? "Name: " + nameEdit + "_" : name + "  ·  " + points.size() + " points  ·  half-width " + halfWidth;
        game.fonts.draw(b, FontStyle.BODY_16, title, 940, 524, naming ? Palette.GOLD : Palette.TEXT, Align.right);
        game.fonts.draw(b, FontStyle.BODY_16, status, 20, 32, Palette.TEXT_MUTED, Align.left);
        if (driving && built != null) {
            game.fonts.draw(b, FontStyle.MONO_14, "LAP " + (car.lap + 1) + "  " + Math.round(car.speed / 65536f * 30 * 360f / evogen.common.game.race.Tracks.PX_PER_M_X100) + " KM/H",
                    940, 28, Palette.TEXT, Align.right);
        }
        if (!driving && !naming) {
            game.fonts.draw(b, FontStyle.MONO_14, "click add/drag · right click del · T drive · N name · S save · L load · +/- width · Esc",
                    940, 12, Palette.TEXT_MUTED, Align.right);
        }
    }
}
