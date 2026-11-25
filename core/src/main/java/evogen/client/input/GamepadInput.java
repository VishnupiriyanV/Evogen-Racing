package evogen.client.input;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputProcessor;
import com.badlogic.gdx.controllers.Controller;
import com.badlogic.gdx.controllers.ControllerMapping;
import com.badlogic.gdx.controllers.Controllers;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Button;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Array;
import evogen.client.fx.TextureFactory;
import evogen.client.services.Palette;
import evogen.common.game.race.Buttons;
import evogen.common.util.Log;

/**
 * Gamepads through gdx-controllers (input only). On track a pad gives the same digital
 * {@link Buttons} bits as the keyboard: right trigger / A = throttle, left trigger / B / X = brake,
 * left stick (with a deadzone) or D-pad = steer, right bumper / Y = DRS, left bumper = look behind, Back = vote to end qualifying. Analogue steering would
 * change the simulation, so the stick is thresholded. In menus the D-pad (or stick) moves a focus ring
 * between Scene2D buttons and A clicks; B is Esc while a menu is showing, Start is Esc while none is
 * (on track: opens the pause menu). Everything runs on the render thread.
 */
public final class GamepadInput {
    public static final float STEER_DEADZONE = 0.25f;
    public static final float TRIGGER_THRESHOLD = 0.3f;
    /** Jamepad (desktop) reports the triggers as axes 4 and 5 and has no L2/R2 buttons. */
    private static final int AXIS_TRIGGER_LEFT = 4, AXIS_TRIGGER_RIGHT = 5;
    private static final float REPEAT_DELAY = 0.40f, REPEAT_EVERY = 0.15f;
    private static final float FOCUS_PAD = 4, FOCUS_LINE = 2;
    private static final int UP = 0, DOWN = 1, LEFT = 2, RIGHT = 3, DIRECTIONS = 4;
    private static final float[] DIR_X = {0, 0, -1, 1}, DIR_Y = {1, -1, 0, 0};
    /** Off-axis distance counts this much more than distance along the pressed direction. */
    private static final float OFF_AXIS_WEIGHT = 2.5f;

    private boolean initDone, available;
    private final boolean[] held = new boolean[DIRECTIONS], now = new boolean[DIRECTIONS];
    private final float[] repeatAt = new float[DIRECTIONS];
    private boolean aWas, bWas, startWas;
    private float clock;
    private Stage focusStage;
    private Actor focus;
    private final Array<Actor> candidates = new Array<>();
    private final Vector2 v = new Vector2();
    private final Color tmp = new Color();

    /** Merged input of every connected pad (single-player). */
    public final DriverInput any = new DriverInput() {
        @Override public int buttons() {
            int b = 0;
            Array<Controller> pads = pads();
            for (int i = 0; i < pads.size; i++) b |= GamepadInput.buttons(pads.get(i));
            return b;
        }

        @Override public boolean voteHeld() {
            Array<Controller> pads = pads();
            for (int i = 0; i < pads.size; i++) if (GamepadInput.voteHeld(pads.get(i))) return true;
            return false;
        }

        @Override public boolean lookBackHeld() {
            Array<Controller> pads = pads();
            for (int i = 0; i < pads.size; i++) if (GamepadInput.lookBackHeld(pads.get(i))) return true;
            return false;
        }

        @Override public void rumble(int millis, float strength) {
            Array<Controller> pads = pads();
            for (int i = 0; i < pads.size; i++) GamepadInput.vibrate(pads.get(i), millis, strength);
        }
    };

    /** Input of one pad by connection order (split-screen); 0 when that pad is not connected. */
    public DriverInput pad(int index) {
        return new DriverInput() {
            private Controller mine() {
                Array<Controller> pads = pads();
                return index < pads.size ? pads.get(index) : null;
            }

            @Override public int buttons() {
                Controller c = mine();
                return c != null ? GamepadInput.buttons(c) : 0;
            }

            @Override public boolean voteHeld() {
                Controller c = mine();
                return c != null && GamepadInput.voteHeld(c);
            }

            @Override public boolean lookBackHeld() {
                Controller c = mine();
                return c != null && GamepadInput.lookBackHeld(c);
            }

            @Override public void rumble(int millis, float strength) {
                Controller c = mine();
                if (c != null) GamepadInput.vibrate(c, millis, strength);
            }
        };
    }

    public int connectedCount() {
        return pads().size;
    }

    private static final Array<Controller> NONE = new Array<>();

    private Array<Controller> pads() {
        if (!initDone) init();
        if (!available) return NONE;
        try {
            return Controllers.getControllers();
        } catch (RuntimeException e) {
            return NONE;
        }
    }

    private void init() {
        initDone = true;
        try {
            Array<Controller> pads = Controllers.getControllers();
            available = true;
            Log.info("gamepads: %d connected", pads.size);
        } catch (Throwable e) {
            // missing natives or an unsupported platform: play with the keyboard, never crash
            available = false;
            Log.info("gamepads unavailable: %s", e.getMessage());
        }
    }

    static int buttons(Controller c) {
        ControllerMapping m = c.getMapping();
        float stick = c.getAxis(m.axisLeftX);
        float throttle = trigger(c, m.buttonR2, AXIS_TRIGGER_RIGHT);
        float brake = trigger(c, m.buttonL2, AXIS_TRIGGER_LEFT);
        return toButtons(stick, throttle, brake,
                c.getButton(m.buttonDpadLeft), c.getButton(m.buttonDpadRight),
                c.getButton(m.buttonA), c.getButton(m.buttonB) || c.getButton(m.buttonX),
                c.getButton(m.buttonR1) || c.getButton(m.buttonY));
    }

    /** Back / Select votes to end qualifying; the button may be missing on some pads. */
    static boolean voteHeld(Controller c) {
        int b = c.getMapping().buttonBack;
        return b != ControllerMapping.UNDEFINED && c.getButton(b);
    }

    /** Left bumper held = look behind. */
    static boolean lookBackHeld(Controller c) {
        int b = c.getMapping().buttonL1;
        return b != ControllerMapping.UNDEFINED && c.getButton(b);
    }

    /** Rumble if the pad has it; never lets a driver quirk reach the game loop. */
    static void vibrate(Controller c, int millis, float strength) {
        try {
            if (c.canVibrate()) c.startVibration(millis, strength);
        } catch (Throwable e) {
            // pads without rumble, or a backend that does not implement it: play on without
        }
    }

    private static float trigger(Controller c, int button, int axis) {
        if (button != ControllerMapping.UNDEFINED && c.getButton(button)) return 1f;
        return axis < c.getAxisCount() ? c.getAxis(axis) : 0f;
    }

    /** Pure mapping from pad state to the digital buttons the protocol carries. */
    public static int toButtons(float stickX, float throttleAxis, float brakeAxis, boolean dpadLeft, boolean dpadRight,
                                boolean throttleButton, boolean brakeButton, boolean drsButton) {
        int b = 0;
        if (throttleAxis > TRIGGER_THRESHOLD || throttleButton) b |= Buttons.THROTTLE;
        if (brakeAxis > TRIGGER_THRESHOLD || brakeButton) b |= Buttons.BRAKE;
        if (stickX < -STEER_DEADZONE || dpadLeft) b |= Buttons.LEFT;
        if (stickX > STEER_DEADZONE || dpadRight) b |= Buttons.RIGHT;
        if (drsButton) b |= Buttons.ACTION;
        return b;
    }

    /** Menu navigation; call once per frame with the current screen's stage (null on screens without one). */
    public void update(float delta, Stage stage) {
        clock += delta;
        Array<Controller> pads = pads();
        if (stage != focusStage) {
            focusStage = stage;
            focus = null;
        }
        java.util.Arrays.fill(now, false);
        boolean a = false, b = false, start = false;
        for (int i = 0; i < pads.size; i++) {
            Controller c = pads.get(i);
            ControllerMapping m = c.getMapping();
            now[UP] |= c.getButton(m.buttonDpadUp);
            now[DOWN] |= c.getButton(m.buttonDpadDown);
            now[LEFT] |= c.getButton(m.buttonDpadLeft);
            now[RIGHT] |= c.getButton(m.buttonDpadRight);
            a |= c.getButton(m.buttonA);
            b |= c.getButton(m.buttonB);
            start |= c.getButton(m.buttonStart);
        }
        if (stage == null) {
            remember(a, b, start);
            return;
        }
        collect(stage);
        if (focus != null && !candidates.contains(focus, true)) focus = null;
        for (int d = 0; d < DIRECTIONS; d++) {
            if (now[d] && (!held[d] || clock >= repeatAt[d])) {
                repeatAt[d] = clock + (held[d] ? REPEAT_EVERY : REPEAT_DELAY);
                move(d);
            }
        }
        if (a && !aWas && focus != null) click(stage, focus);
        boolean menu = candidates.size > 0;
        if ((b && !bWas && menu) || (start && !startWas && !menu)) escape();
        remember(a, b, start);
    }

    private void remember(boolean a, boolean b, boolean start) {
        System.arraycopy(now, 0, held, 0, DIRECTIONS);
        aWas = a;
        bWas = b;
        startWas = start;
    }

    private void collect(Stage stage) {
        candidates.clear();
        collect(stage.getRoot());
    }

    private void collect(Actor actor) {
        if (!actor.isVisible() || actor.getTouchable() == Touchable.disabled) return;
        if (isClickable(actor)) {
            candidates.add(actor);
            return;
        }
        if (actor instanceof Group g) {
            for (int i = 0, n = g.getChildren().size; i < n; i++) collect(g.getChildren().get(i));
        }
    }

    private static boolean isClickable(Actor actor) {
        if (actor instanceof Button button && button.isDisabled()) return false;
        for (int i = 0, n = actor.getListeners().size; i < n; i++) {
            if (actor.getListeners().get(i) instanceof ClickListener) return true;
        }
        return false;
    }

    private void move(int dir) {
        if (candidates.size == 0) return;
        if (focus == null) {
            focus = topLeft();
            return;
        }
        center(focus);
        float fx = v.x, fy = v.y;
        Actor best = null;
        float bestScore = Float.MAX_VALUE;
        for (int i = 0; i < candidates.size; i++) {
            Actor c = candidates.get(i);
            if (c == focus) continue;
            center(c);
            float dx = v.x - fx, dy = v.y - fy;
            float along = dx * DIR_X[dir] + dy * DIR_Y[dir];
            if (along <= 1f) continue;
            float off = Math.abs(dx * DIR_Y[dir] - dy * DIR_X[dir]);
            float score = along + off * OFF_AXIS_WEIGHT;
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best != null) focus = best;
    }

    private Actor topLeft() {
        Actor best = null;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0; i < candidates.size; i++) {
            Actor c = candidates.get(i);
            center(c);
            float score = v.y - v.x * 0.1f;
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private void center(Actor a) {
        a.localToStageCoordinates(v.set(a.getWidth() / 2, a.getHeight() / 2));
    }

    /** A real touch at the actor's centre, so every listener (click, change, text focus) behaves as with a mouse. */
    private void click(Stage stage, Actor a) {
        center(a);
        stage.stageToScreenCoordinates(v);
        int x = Math.round(v.x), y = Math.round(v.y);
        stage.touchDown(x, y, 0, Input.Buttons.LEFT);
        stage.touchUp(x, y, 0, Input.Buttons.LEFT);
    }

    private static void escape() {
        InputProcessor p = Gdx.input.getInputProcessor();
        if (p == null) return;
        p.keyDown(Input.Keys.ESCAPE);
        p.keyUp(Input.Keys.ESCAPE);
    }

    /** Focus ring in stage (virtual 960×540) coordinates; batch must be begun. */
    public void drawFocus(Batch batch, TextureFactory tex) {
        if (focus == null || focusStage == null) return;
        focus.localToStageCoordinates(v.set(0, 0));
        float x = v.x - FOCUS_PAD, y = v.y - FOCUS_PAD;
        float w = focus.getWidth() + 2 * FOCUS_PAD, h = focus.getHeight() + 2 * FOCUS_PAD;
        float pulse = 0.65f + 0.35f * (float) Math.sin(clock * 6);
        batch.setColor(tmp.set(Palette.NEON_CYAN).mul(1, 1, 1, pulse));
        batch.draw(tex.white, x, y, w, FOCUS_LINE);
        batch.draw(tex.white, x, y + h - FOCUS_LINE, w, FOCUS_LINE);
        batch.draw(tex.white, x, y, FOCUS_LINE, h);
        batch.draw(tex.white, x + w - FOCUS_LINE, y, FOCUS_LINE, h);
        batch.setColor(Color.WHITE);
    }
}
