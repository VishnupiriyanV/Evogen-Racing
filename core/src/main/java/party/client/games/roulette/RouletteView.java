package party.client.games.roulette;

import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.utils.Align;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import party.client.games.ClientMinigame;
import party.client.games.GameRenderContext;
import party.client.services.FontStyle;
import party.client.services.Palette;
import party.client.services.Sfx;
import party.client.services.UiSkin;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.roulette.RouletteCodec;
import party.common.game.roulette.RouletteRng;
import party.common.game.roulette.RouletteRules;
import party.common.net.Connection;
import party.common.net.MsgType;
import party.common.util.Log;
import party.netclient.ClientModel;
import party.netclient.roulette.RouletteVerifier;

/**
 * Buckshot Roulette on the client (docs/games/10 §7). It never decides anything: it replays the
 * server's public events in step order (the TURN channel is unordered), animates them in
 * {@link RouletteScene}, sends my intents, and verifies every load with {@link RouletteVerifier}.
 */
public final class RouletteView implements ClientMinigame {
    private static final float LOAD_BUSY = RouletteScene.LOAD_END - 0.1f, ITEM_BUSY = 0.65f, SKIP_BUSY = 0.7f;
    private static final float SHOT_BUSY = RouletteScene.SHOT_END, BLANK_BUSY = 1.15f;
    private static final float GAP_SKIP_SECONDS = 3f;
    private static final float VERIFIED_SHOW = 3f, TYPE_SPEED = 34f, FLOAT_LIFE = 1.1f;
    private static final float BTN_Y = 12, BTN_H = 42;
    private static final int[] ITEM_KEYS = {Input.Keys.Q, Input.Keys.W, Input.Keys.E, Input.Keys.R, Input.Keys.T};
    private static final String[] KEY_NAMES = {"Q", "W", "E", "R", "T"};
    private static final String[] SHORT = {"", "Glass", "Medkit", "Eject", "Saw", "Cuffs"};
    private static final Color LAMP_TEXT = Color.valueOf("FFE2A8");
    private static final Color KNOWN_BLANK = Color.valueOf("7FA6FF");

    private final GameRenderContext ctx;
    private final RouletteVerifier verifier = new RouletteVerifier();
    private final SecureRandom secure = new SecureRandom();
    private final ByteBuffer out = ByteBuffer.allocate(64);
    private final Color tmp = new Color();
    private final Vector2 s2 = new Vector2();
    private final RouletteScene scene;

    private ClientModel model;
    private int myId;
    private int[] seats = new int[0];
    private int mySeat = -1;
    private float time;

    // the public table as last told by the server
    private int[] health = new int[0];
    private boolean[] cuffed = new boolean[0];
    private final List<List<Integer>> items = new ArrayList<>();
    private int loadNo, shellIndex, shellCount, liveLeft, blankLeft;
    private boolean sawActive;
    private int actor = RouletteCodec.NO_PLAYER;
    private boolean cuffsUsed;
    private int promptStep = -1;
    private float turnEndsAt, turnSeconds;
    private boolean awaitingServer;
    private int target = -1; // seat
    private int winner = -1;
    private final Map<Long, Boolean> peeks = new HashMap<>();

    // step-ordered replay
    private final TreeMap<Integer, Object> pending = new TreeMap<>();
    private int nextStep = 1;
    private float busyUntil, gapSince = -1;

    // fairness
    private String badge = "";
    private Color badgeColor = Palette.TEXT_MUTED;
    private float verifiedAt = -100;
    private boolean tampered;
    private RouletteVerifier.Result lastResult;
    private byte[] lastSeed;

    // dealer + floating words + hurt
    private String dealer = "";
    private float dealerAt;
    private int dealerTyped;
    private final List<Floater> floaters = new ArrayList<>();
    private float hurtAt = -100;

    private record Floater(String text, float x, float y, Color color, float at) {}
    private record Button(float x, float w, int kind) {}

    private static final int BTN_SELF = 10, BTN_FIRE = 11;
    private final List<Button> buttons = new ArrayList<>();

    public RouletteView(GameRenderContext ctx, UiSkin ui) {
        this.ctx = ctx;
        scene = new RouletteScene(ctx.scene, ctx.models, ctx.avatars3d);
        float x = 16;
        for (int k = 1; k <= RouletteRules.ITEM_KINDS; k++) {
            buttons.add(new Button(x, 104, k));
            x += 110;
        }
        buttons.add(new Button(x + 10, 100, BTN_SELF));
        buttons.add(new Button(x + 118, 944 - x - 118, BTN_FIRE));
    }

    @Override public MinigameId id() { return MinigameId.ROULETTE; }
    @Override public boolean drawsOwnBackground() { return true; }

    @Override
    public void begin(ClientModel model, int myPlayerId, int[] seatPlayerIds, int countdownTicks) {
        this.model = model;
        myId = myPlayerId;
        seats = seatPlayerIds;
        mySeat = seatIndex(myId);
        int n = seats.length;
        health = new int[n];
        cuffed = new boolean[n];
        items.clear();
        int[] avatar = new int[n], color = new int[n];
        for (int s = 0; s < n; s++) {
            health[s] = RouletteRules.START_HEALTH;
            items.add(new ArrayList<>());
            PlayerInfo p = model.players.get(seats[s]);
            avatar[s] = p != null ? p.avatarIdx() : s;
            color[s] = p != null ? p.colorIdx() : s;
        }
        scene.setup(n, Math.max(0, mySeat), avatar, color);
        scene.lights();
        say("WELCOME BACK. TAKE A SEAT.");
    }

    private int seatIndex(int playerId) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == playerId) return i;
        return -1;
    }

    // =====================================================================================
    // Messages
    // =====================================================================================

    @Override
    public void onMessage(int type, ByteBuffer body) {
        switch (type) {
            case MsgType.COMMIT -> onCommit(RouletteCodec.decodeCommit(body));
            case MsgType.REVEAL -> onReveal(RouletteCodec.decodeReveal(body));
            case MsgType.TURN_PROMPT -> queue(RouletteCodec.decodeTurnPrompt(body));
            case MsgType.EVENT -> {
                switch (body.get() & 0xFF) {
                    case RouletteCodec.EV_LOAD -> queue(RouletteCodec.decodeLoad(body));
                    case RouletteCodec.EV_ITEM_USED -> queue(RouletteCodec.decodeItemUsed(body));
                    case RouletteCodec.EV_SHOT -> queue(RouletteCodec.decodeShot(body));
                    case RouletteCodec.EV_SKIPPED -> queue(RouletteCodec.decodeSkipped(body));
                    case RouletteCodec.EV_GAME_OVER -> queue(RouletteCodec.decodeGameOver(body));
                    default -> { }
                }
            }
            case MsgType.PRIVATE_EVENT -> {
                int code = body.get() & 0xFF;
                if (code == RouletteCodec.EV_PEEK) onPeek(RouletteCodec.decodePeek(body));
                else if (code == RouletteCodec.EV_STATE_SYNC) onSync(RouletteCodec.decodeStateSync(body));
            }
            default -> { }
        }
    }

    private void queue(Object msg) {
        int step = stepOf(msg);
        if (step >= nextStep) pending.put(step, msg); // older ones were already played (duplicates or pre-sync)
    }

    private static int stepOf(Object msg) {
        return switch (msg) {
            case RouletteCodec.TurnPrompt p -> p.step();
            case RouletteCodec.Load l -> l.step();
            case RouletteCodec.ItemUsed u -> u.step();
            case RouletteCodec.Shot s -> s.step();
            case RouletteCodec.Skipped s -> s.step();
            case RouletteCodec.GameOver g -> g.step();
            default -> -1;
        };
    }

    private void onCommit(RouletteCodec.Commit c) {
        verifier.onCommit(c.loadNo(), c.commit());
        if (!tampered) {
            badge = "load " + c.loadNo() + " · commit " + RouletteVerifier.shortHex(c.commit());
            badgeColor = Palette.TEXT_MUTED;
        }
        if (mySeat < 0) return;
        byte[] nonce = new byte[RouletteRng.NONCE_BYTES];
        secure.nextBytes(nonce);
        verifier.setMyNonce(c.loadNo(), nonce);
        send(MsgType.NONCE, b -> RouletteCodec.encodeNonce(b, new RouletteCodec.Nonce(c.loadNo(), nonce)));
    }

    private void onPeek(RouletteCodec.Peek p) {
        peeks.put(key(p.loadNo(), p.shellIndex()), p.live());
        verifier.onShell(p.loadNo(), p.shellIndex(), p.live(), RouletteVerifier.PEEKED);
        Log.info("[roulette] magnifier: shell %d of load %d is %s", p.shellIndex() + 1, p.loadNo(), p.live() ? "LIVE" : "blank");
    }

    private void onReveal(RouletteCodec.Reveal r) {
        lastSeed = r.seed();
        RouletteVerifier.Result res = verifier.onReveal(r.loadNo(), r.seed(), r.nonceBySeat(), mySeat);
        if (res != null) showVerdict(res);
    }

    private void showVerdict(RouletteVerifier.Result res) {
        lastResult = res;
        Log.info("[roulette] load %d check: %s", res.loadNo(), res.verified() ? "VERIFIED" : "TAMPER (" + res.failure() + ")");
        for (String step : res.steps()) Log.info("[roulette]   %s", step);
        if (res.verified()) {
            if (!tampered) {
                badge = "VERIFIED";
                badgeColor = Palette.SUCCESS;
            }
            verifiedAt = time;
            ctx.audio.play(Sfx.VERIFY);
        } else {
            tampered = true;
            badge = "TAMPER DETECTED";
            badgeColor = Palette.DANGER;
            Log.warn("[roulette] TAMPER DETECTED: %s", res.failure());
            ctx.toasts.show("Tamper detected: " + res.failure(), Palette.DANGER);
            say("THE HOUSE CHEATED. TAMPER DETECTED.");
        }
    }

    private void onSync(RouletteCodec.StateSync s) {
        pending.headMap(s.step() + 1).clear();
        nextStep = s.step() + 1;
        applyTable(s.table());
        verifier.loadSync(s.table().loadNo(), s.commit(), s.liveTotal(), s.blankTotal(), s.revealed(), s.peeks());
        for (RouletteCodec.Shell sh : s.peeks()) peeks.put(key(s.table().loadNo(), sh.shellIndex()), sh.live());
        actor = s.actorId();
        cuffsUsed = s.cuffsUsed();
        promptStep = s.step();
        turnSeconds = s.timeoutTicksLeft() / (float) GameConstants.TICK_HZ;
        turnEndsAt = time + turnSeconds;
        awaitingServer = false;
        badge = "load " + loadNo + " · commit " + RouletteVerifier.shortHex(s.commit());
        Log.info("[roulette] state restored after reconnect: load %d, step %d", loadNo, s.step());
    }

    // =====================================================================================
    // Replay, in step order
    // =====================================================================================

    private void drain() {
        while (time >= busyUntil && !pending.isEmpty()) {
            Integer first = pending.firstKey();
            if (first != nextStep) {
                // a missing step is still on its way (it is reliable); only skip it if it never comes
                if (gapSince < 0) gapSince = time;
                if (time - gapSince < GAP_SKIP_SECONDS) return;
                Log.warn("[roulette] step %d never arrived, skipping to %d", nextStep, first);
                nextStep = first;
            }
            gapSince = -1;
            Object msg = pending.remove(first);
            nextStep = first + 1;
            apply(msg);
        }
    }

    private void apply(Object msg) {
        switch (msg) {
            case RouletteCodec.TurnPrompt p -> applyPrompt(p);
            case RouletteCodec.Load l -> applyLoad(l);
            case RouletteCodec.ItemUsed u -> applyItem(u);
            case RouletteCodec.Shot s -> applyShot(s);
            case RouletteCodec.Skipped s -> applySkipped(s);
            case RouletteCodec.GameOver g -> applyGameOver(g);
            default -> { }
        }
    }

    private void applyTable(RouletteCodec.Table t) {
        loadNo = t.loadNo();
        shellIndex = t.shellIndex();
        shellCount = t.shellCount();
        liveLeft = t.liveLeft();
        blankLeft = t.blankLeft();
        sawActive = t.sawActive();
        scene.setSawed(sawActive);
        for (RouletteCodec.SeatState ss : t.seats()) {
            int s = seatIndex(ss.playerId());
            if (s < 0) continue;
            health[s] = ss.health();
            cuffed[s] = ss.cuffed();
            items.get(s).clear();
            items.get(s).addAll(ss.items());
            scene.setItems(s, ss.items());
            if (ss.health() <= 0) scene.setOut(s, true);
        }
    }

    private void applyPrompt(RouletteCodec.TurnPrompt p) {
        applyTable(p.table());
        actor = p.actorId();
        cuffsUsed = p.cuffsUsed();
        promptStep = p.step();
        turnSeconds = p.timeoutTicks() / (float) GameConstants.TICK_HZ;
        turnEndsAt = time + turnSeconds;
        awaitingServer = false;
        if (actor == myId) {
            if (target < 0 || health[target] <= 0 || target == mySeat && liveLeft > blankLeft) target = defaultTarget();
            ctx.audio.play(Sfx.TURN);
            if (!dealerBusy()) say(knownNow() != null ? "YOU KNOW WHAT'S IN THE CHAMBER." : "YOUR MOVE.");
        } else if (!dealerBusy()) {
            say(name(actor).toUpperCase() + " TAKES THE SHOTGUN.");
        }
    }

    private void applyLoad(RouletteCodec.Load l) {
        loadNo = l.loadNo();
        shellIndex = 0;
        shellCount = l.live() + l.blank();
        liveLeft = l.live();
        blankLeft = l.blank();
        Map<Integer, List<Integer>> bySeat = new TreeMap<>();
        for (RouletteCodec.Dealt d : l.dealt()) {
            int s = seatIndex(d.playerId());
            if (s < 0) continue;
            bySeat.put(s, d.items());
            items.get(s).addAll(d.items());
            scene.setItems(s, items.get(s));
        }
        verifier.onLoad(l.loadNo(), l.live(), l.blank(), bySeat);
        scene.showLoad(l.live(), l.blank());
        ctx.audio.play(Sfx.SPIN);
        say(l.live() + (l.live() == 1 ? " LIVE ROUND. " : " LIVE ROUNDS. ") + l.blank() + " BLANK. I INSERT THEM IN AN UNKNOWN ORDER.");
        busyUntil = time + LOAD_BUSY;
    }

    private void applyItem(RouletteCodec.ItemUsed u) {
        int s = seatIndex(u.actorId());
        if (s < 0) return;
        List<Integer> held = items.get(s);
        int slot = Math.max(0, held.indexOf(u.item()));
        held.remove(Integer.valueOf(u.item()));
        String who = name(u.actorId()).toUpperCase();
        int dest = -1;
        switch (u.item()) {
            case RouletteRules.ITEM_MAGNIFIER -> {
                if (u.actorId() == myId) say("YOU LOOK INTO THE CHAMBER...");
                else say(who + " PEEKS INTO THE CHAMBER. ONLY THEY KNOW.");
            }
            case RouletteRules.ITEM_MEDKIT -> {
                dest = s;
                health[s] = u.result();
                floatAt(s, "+1", Palette.SUCCESS);
                say(who + " PATCHES UP. ONE CHARGE BACK.");
            }
            case RouletteRules.ITEM_EJECTOR -> {
                boolean live = u.result() == 1;
                scene.eject(s, live);
                if (live) liveLeft--; else blankLeft--;
                shellIndex = u.shellIndex() + 1;
                verifier.onShell(loadNo, u.shellIndex(), live, RouletteVerifier.EJECTED);
                if (shellIndex >= shellCount) endLoad();
                say(who + " RACKS THE PUMP. " + (live ? "A LIVE ROUND" : "A BLANK") + " FALLS OUT.");
            }
            case RouletteRules.ITEM_SAW -> {
                sawActive = true;
                scene.setSawed(true);
                say(who + " SAWS OFF THE BARREL. NEXT SHOT HITS DOUBLE.");
            }
            case RouletteRules.ITEM_CUFFS -> {
                int t = seatIndex(u.targetId());
                dest = t;
                if (t >= 0) cuffed[t] = true;
                say(who + " CUFFS " + name(u.targetId()).toUpperCase() + ".");
            }
            default -> { }
        }
        scene.flyItem(s, slot, u.item(), dest);
        scene.setItems(s, held);
        ctx.audio.play(Sfx.THUD, 0.6f, 1.1f);
        actor = RouletteCodec.NO_PLAYER;
        busyUntil = time + ITEM_BUSY;
    }

    private void applyShot(RouletteCodec.Shot s) {
        int from = seatIndex(s.shooterId()), to = seatIndex(s.targetId());
        if (from < 0 || to < 0) return;
        actor = RouletteCodec.NO_PLAYER;
        boolean self = from == to;
        boolean mine = s.shooterId() == myId;
        String who = mine ? "YOU" : name(s.shooterId()).toUpperCase();
        String line = self ? (mine ? " POINT IT AT YOURSELF..." : " POINTS IT AT THEMSELVES...")
                : (mine ? " AIM AT " : " AIMS AT ") + name(s.targetId()).toUpperCase() + "...";
        say(who + line);
        if (s.live()) liveLeft--; else blankLeft--;
        shellIndex = s.shellIndex() + 1;
        verifier.onShell(s.loadNo(), s.shellIndex(), s.live(), RouletteVerifier.FIRED);
        if (shellIndex >= shellCount) endLoad();
        ctx.audio.play(Sfx.TICK, 0.5f, 0.7f);
        scene.shoot(from, to, s.live(), () -> fire(s, from, to));
        busyUntil = time + (s.live() ? SHOT_BUSY : BLANK_BUSY);
    }

    /** The trigger moment of a shot, called by the scene. */
    private void fire(RouletteCodec.Shot s, int from, int to) {
        sawActive = false;
        scene.setSawed(false);
        scene.eject(from, s.live());
        if (s.live()) {
            health[to] = s.healthAfter();
            scene.hit(to);
            ctx.audio.play(Sfx.BANG);
            ctx.flash.trigger(0.85f, 0.3f);
            ctx.shake.shake(10 + 4 * s.damage(), 0.5f);
            if (scene.chestOnScreen(to, s2)) {
                ctx.particles.burst(s2.x, s2.y, 50, 120, 420, -260, 0.7f, Palette.DANGER, Palette.GOLD, Color.WHITE);
            }
            if (scene.muzzleOnScreen(s2)) ctx.particles.burst(s2.x, s2.y, 24, 40, 160, 40, 1.2f, Palette.TEXT_MUTED, Palette.STROKE);
            floatAt(to, "-" + s.damage(), Palette.DANGER);
            if (to == mySeat) hurtAt = time;
            if (s.healthAfter() == 0) {
                scene.setOut(to, true);
                say("BOOM. " + name(s.targetId()).toUpperCase() + (s.targetId() == myId ? " ARE OUT." : " IS OUT."));
            } else {
                say("BOOM. " + (s.damage() > 1 ? "TWO CHARGES" : "ONE CHARGE") + " GONE.");
            }
        } else {
            ctx.audio.play(Sfx.CLICK);
            ctx.shake.shake(2, 0.15f);
            floatAt(to, "click", Palette.TEXT);
            say(from == to ? "*click*  BLANK. " + name(s.shooterId()).toUpperCase() + " GOES AGAIN." : "*click*  A BLANK.");
        }
    }

    private void applySkipped(RouletteCodec.Skipped s) {
        int seat = seatIndex(s.playerId());
        if (seat >= 0) {
            cuffed[seat] = false;
            floatAt(seat, "SKIPPED", Palette.GOLD);
        }
        say(name(s.playerId()).toUpperCase() + " IS CUFFED. TURN SKIPPED.");
        ctx.audio.play(Sfx.THUD, 0.5f, 0.8f);
        busyUntil = time + SKIP_BUSY;
    }

    private void applyGameOver(RouletteCodec.GameOver g) {
        winner = g.winnerId();
        actor = RouletteCodec.NO_PLAYER;
        endLoad();
        int s = seatIndex(winner);
        scene.celebrate(s);
        ctx.audio.play(winner == myId ? Sfx.WIN : Sfx.LOSE);
        ctx.banner.show((winner == myId ? "YOU" : name(winner).toUpperCase()) + " SURVIVED", Palette.GOLD, 2f);
        say(winner == myId ? "YOU WALK OUT OF HERE. THIS TIME." : name(winner).toUpperCase() + " WALKS OUT ALIVE.");
    }

    private void endLoad() {
        RouletteVerifier.Result res = verifier.markEnded(loadNo);
        if (res != null) showVerdict(res);
    }

    // =====================================================================================
    // Input
    // =====================================================================================

    private boolean canAct() {
        return actor == myId && !awaitingServer && pending.isEmpty() && time >= busyUntil && !scene.busy() && mySeat >= 0;
    }

    private void fire() {
        if (!canAct() || target < 0 || health[target] <= 0) return;
        sendAction(RouletteCodec.ACTION_SHOOT, 0, seats[target]);
    }

    private void useItem(int kind) {
        if (!canAct() || !items.get(mySeat).contains(kind)) return;
        int tgt = RouletteCodec.NO_PLAYER;
        switch (kind) {
            case RouletteRules.ITEM_MEDKIT -> {
                if (health[mySeat] >= RouletteRules.MAX_HEALTH) {
                    ctx.toasts.show("Your charges are already full");
                    return;
                }
            }
            case RouletteRules.ITEM_SAW -> {
                if (sawActive) return;
            }
            case RouletteRules.ITEM_CUFFS -> {
                if (cuffsUsed) {
                    ctx.toasts.show("One pair of cuffs per turn");
                    return;
                }
                int t = cuffable(target) ? target : -1;
                for (int i = 1; t < 0 && i < seats.length; i++) {
                    int c = (mySeat + i) % seats.length;
                    if (cuffable(c)) t = c;
                }
                if (t < 0) return;
                tgt = seats[t];
            }
            default -> { }
        }
        sendAction(RouletteCodec.ACTION_ITEM, kind, tgt);
    }

    private boolean cuffable(int seat) {
        return seat >= 0 && seat != mySeat && health[seat] > 0 && !cuffed[seat];
    }

    private void select(int seat) {
        if (seat < 0 || seat >= seats.length || health[seat] <= 0) return;
        target = seat;
        ctx.audio.play(Sfx.HOVER);
    }

    private void sendAction(int action, int item, int targetId) {
        awaitingServer = true;
        RouletteCodec.TurnAction a = new RouletteCodec.TurnAction(promptStep, action, item, targetId);
        send(MsgType.TURN_ACTION, b -> RouletteCodec.encodeTurnAction(b, a));
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode >= Input.Keys.NUM_1 && keycode <= Input.Keys.NUM_4) {
            select(keycode - Input.Keys.NUM_1);
            return true;
        }
        if (keycode == Input.Keys.S) {
            select(mySeat);
            return true;
        }
        if (keycode == Input.Keys.SPACE || keycode == Input.Keys.ENTER) {
            fire();
            return true;
        }
        for (int i = 0; i < ITEM_KEYS.length; i++) {
            if (keycode == ITEM_KEYS[i]) {
                useItem(i + 1);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean click(float x, float y) {
        if (y >= BTN_Y && y <= BTN_Y + BTN_H) {
            for (Button b : buttons) {
                if (x < b.x() || x > b.x() + b.w()) continue;
                if (b.kind() == BTN_SELF) select(mySeat);
                else if (b.kind() == BTN_FIRE) fire();
                else useItem(b.kind());
                return true;
            }
        }
        int seat = scene.pick(x, y);
        if (seat >= 0) {
            select(seat);
            return true;
        }
        return false;
    }

    @Override public Actor buildUi(Skin skin) { return null; }

    private interface Body { void write(ByteBuffer b); }

    private void send(int type, Body body) {
        if (ctx.session() == null) return;
        out.clear();
        out.put((byte) id().code);
        body.write(out);
        byte[] bytes = new byte[out.position()];
        System.arraycopy(out.array(), 0, bytes, 0, bytes.length);
        ctx.session().sendReliable(Connection.CH_TURN, type, bytes);
    }

    // =====================================================================================
    // Update
    // =====================================================================================

    @Override public void fixedTick() {}

    @Override
    public void update(float delta) {
        time += delta;
        drain();
        scene.update(delta);
        int actorSeat = seatIndex(actor);
        scene.idle(actorSeat, actor == myId ? target : -1);
        scene.setReticle(actor == myId ? target : -1);
        if (dealerTyped < dealer.length()) {
            int typed = Math.min(dealer.length(), (int) ((time - dealerAt) * TYPE_SPEED));
            if (typed > dealerTyped && typed % 3 == 0) ctx.audio.play(Sfx.TICK, 0.12f, 1.5f);
            dealerTyped = typed;
        }
        floaters.removeIf(f -> time - f.at() > FLOAT_LIFE);
    }

    private int defaultTarget() {
        int best = -1;
        for (int i = 1; i < seats.length; i++) {
            int s = (Math.max(0, mySeat) + i) % seats.length;
            if (health[s] > 0 && (best < 0 || health[s] > health[best])) best = s;
        }
        return best;
    }

    /** What my magnifier told me about the shell in the chamber, or null. */
    private Boolean knownNow() {
        if (liveLeft == 0 && blankLeft > 0) return false;
        if (blankLeft == 0 && liveLeft > 0) return true;
        return peeks.get(key(loadNo, shellIndex));
    }

    private static long key(int loadNo, int shellIndex) {
        return ((long) loadNo << 8) | shellIndex;
    }

    private void say(String line) {
        dealer = line;
        dealerAt = time;
        dealerTyped = 0;
    }

    private boolean dealerBusy() {
        return time - dealerAt < 1.2f + dealer.length() / TYPE_SPEED;
    }

    private void floatAt(int seat, String text, Color c) {
        float x = 480, y = 150;
        if (seat != mySeat && scene.headOnScreen(seat, s2)) {
            x = s2.x;
            y = s2.y + 10;
        }
        floaters.add(new Floater(text, x, y, c, time));
    }

    private String name(int id) {
        PlayerInfo p = model == null ? null : model.players.get(id);
        if (id == myId) return "you";
        return p == null ? "player " + (id + 1) : p.name();
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    @Override
    public void render3D(GameRenderContext r, float alpha) {
        scene.render();
    }

    @Override
    public void drawWorld(GameRenderContext r, float alpha) {}

    @Override
    public void drawHud(GameRenderContext r) {
        Batch b = r.batch;
        drawHurt(b);
        drawHeader(r, b);
        for (int s = 0; s < seats.length; s++) if (s != mySeat) drawPlayerLabel(r, b, s);
        drawMyPanel(r, b);
        drawMyItemKeys(r, b);
        drawButtons(r, b);
        for (Floater f : floaters) {
            float age = (time - f.at()) / FLOAT_LIFE;
            r.fonts.draw(b, FontStyle.TITLE_32, f.text(), f.x(), f.y() + age * 30, tmp.set(f.color()).mul(1, 1, 1, 1 - age), Align.center);
        }
        b.setColor(Color.WHITE);
    }

    private void drawHurt(Batch b) {
        float age = time - hurtAt;
        if (age < 0 || age > 0.9f) return;
        b.setColor(tmp.set(Palette.DANGER).mul(1, 1, 1, 0.75f * (1 - age / 0.9f)));
        b.draw(ctx.tex.vignette, 0, 0, 960, 540);
        b.setColor(Color.WHITE);
    }

    private void drawHeader(GameRenderContext r, Batch b) {
        r.fonts.draw(b, FontStyle.BODY_20, "Load " + Math.max(1, loadNo), 20, 528, Palette.TEXT, Align.left);
        // the shells left: red live, blue blank (counts are public; the order is not)
        float x = 100;
        for (int i = 0; i < liveLeft + blankLeft; i++) {
            b.setColor(i < liveLeft ? RouletteProps.LIVE : RouletteProps.BLANK);
            r.tex.roundedPatch(3).draw(b, x + i * 14, 510, 10, 20);
            b.setColor(RouletteProps.BRASS);
            b.draw(r.tex.white, x + i * 14, 510, 10, 4);
        }
        b.setColor(Color.WHITE);
        if (liveLeft + blankLeft > 0) {
            String counts = liveLeft + " live · " + blankLeft + " blank";
            float cx = x + (liveLeft + blankLeft) * 14 + 8;
            r.fonts.draw(b, FontStyle.BODY_16, counts, cx, 526, Palette.TEXT_MUTED, Align.left);
            if (sawActive) r.fonts.draw(b, FontStyle.BODY_16, "SAWED-OFF x2", cx + r.fonts.width(FontStyle.BODY_16, counts) + 14, 526, Palette.DANGER, Align.left);
        }
        // fairness badge
        boolean verifiedFresh = "VERIFIED".equals(badge) && time - verifiedAt < VERIFIED_SHOW;
        if (tampered || !"VERIFIED".equals(badge) || verifiedFresh) {
            FontStyle style = tampered || "VERIFIED".equals(badge) ? FontStyle.BODY_20 : FontStyle.MONO_14;
            r.fonts.draw(b, style, badge, 940, 528, badgeColor, Align.right);
        } else if (verifier.commit() != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "load " + verifier.latestLoad() + " · commit " + RouletteVerifier.shortHex(verifier.commit()), 940, 528, Palette.TEXT_MUTED, Align.right);
        }
        if (!dealer.isEmpty()) {
            r.fonts.draw(b, FontStyle.BODY_20, dealer.substring(0, Math.min(dealerTyped, dealer.length())), 480, 490, LAMP_TEXT, Align.center);
        }
    }

    private void drawPlayerLabel(GameRenderContext r, Batch b, int s) {
        if (!scene.headOnScreen(s, s2)) return;
        PlayerInfo p = model.players.get(seats[s]);
        String nm = p == null ? "P" + (s + 1) : p.name();
        Color c = p == null ? Palette.TEXT : Palette.player(p.colorIdx());
        float x = s2.x, y = s2.y + 58;
        boolean out = health[s] <= 0;
        r.fonts.draw(b, FontStyle.BODY_16, "[" + (s + 1) + "] " + nm, x, y, out ? Palette.TEXT_MUTED : c, Align.center);
        if (out) {
            r.fonts.draw(b, FontStyle.TITLE_32, "OUT", x, y - 18, Palette.DANGER, Align.center);
            return;
        }
        drawCharges(r, b, x - 4 * 9, y - 24, health[s]);
        float ty = y - 34;
        if (cuffed[s]) {
            r.fonts.draw(b, FontStyle.BODY_16, "CUFFED", x, ty, Palette.GOLD, Align.center);
            ty -= 16;
        }
        if (!items.get(s).isEmpty()) {
            r.fonts.draw(b, FontStyle.MONO_14, itemList(items.get(s)), x, ty, Palette.TEXT_MUTED, Align.center);
        }
        if (seats[s] == actor) drawTimer(r, b, x - 40, y + 6, 80);
        if (actor == myId && s == target) r.fonts.draw(b, FontStyle.BODY_16, "TARGET", x, y + 22, Palette.DANGER, Align.center);
        if (p != null && !p.connected()) r.fonts.draw(b, FontStyle.MONO_14, "offline", x, y + 38, Palette.TEXT_MUTED, Align.center);
    }

    private static String itemList(List<Integer> held) {
        StringBuilder sb = new StringBuilder();
        for (int it : held) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(SHORT[it]);
        }
        return sb.toString();
    }

    /** Health as charge cells: filled ones lit, lost ones dark. */
    private void drawCharges(GameRenderContext r, Batch b, float x, float y, int charges) {
        for (int i = 0; i < RouletteRules.MAX_HEALTH; i++) {
            b.setColor(i < charges ? Palette.GOLD : tmp.set(Palette.STROKE).mul(1, 1, 1, 0.8f));
            r.tex.roundedPatch(2).draw(b, x + i * 18, y, 14, 10);
        }
        b.setColor(Color.WHITE);
    }

    private void drawTimer(GameRenderContext r, Batch b, float x, float y, float w) {
        if (turnSeconds <= 0) return;
        float left = Math.max(0, turnEndsAt - time);
        float k = left / turnSeconds;
        b.setColor(Palette.STROKE);
        b.draw(r.tex.white, x, y, w, 4);
        b.setColor(left < 3 ? Palette.CTA : Color.WHITE);
        b.draw(r.tex.white, x, y, w * k, 4);
        b.setColor(Color.WHITE);
    }

    private void drawMyPanel(GameRenderContext r, Batch b) {
        if (mySeat < 0) return;
        float y = BTN_Y + BTN_H + 34;
        boolean out = health[mySeat] <= 0;
        r.fonts.draw(b, FontStyle.BODY_16, "[" + (mySeat + 1) + "] You", 20, y + 16, Palette.TEXT, Align.left);
        if (out) {
            r.fonts.draw(b, FontStyle.BODY_20, "OUT", 110, y + 18, Palette.DANGER, Align.left);
        } else {
            drawCharges(r, b, 110, y + 4, health[mySeat]);
            if (cuffed[mySeat]) r.fonts.draw(b, FontStyle.BODY_16, "CUFFED", 190, y + 16, Palette.GOLD, Align.left);
        }
        if (actor == myId) {
            String t = target < 0 ? "pick a target (1-4, S, click)" : target == mySeat ? "TARGET: YOURSELF" : "TARGET: " + name(seats[target]).toUpperCase();
            r.fonts.draw(b, FontStyle.BODY_20, "YOUR TURN · " + t, 480, BTN_Y + BTN_H + 30, Palette.GOLD, Align.center);
            drawTimer(r, b, 20, y - 6, 150);
        }
        Boolean known = knownNow();
        if (known != null && actor == myId) {
            r.fonts.draw(b, FontStyle.BODY_20, known ? "CHAMBER: LIVE" : "CHAMBER: BLANK", 940, y + 16,
                    known ? RouletteProps.LIVE : KNOWN_BLANK, Align.right);
        }
        if (winner >= 0) {
            r.fonts.draw(b, FontStyle.TITLE_32, (winner == myId ? "YOU" : name(winner).toUpperCase()) + " SURVIVED", 480, 300, Palette.GOLD, Align.center);
        }
    }

    /** The key letter above each of my items on the table. */
    private void drawMyItemKeys(GameRenderContext r, Batch b) {
        if (mySeat < 0) return;
        List<Integer> held = items.get(mySeat);
        for (int i = 0; i < held.size(); i++) {
            if (!scene.itemOnScreen(mySeat, i, s2)) continue;
            r.fonts.draw(b, FontStyle.MONO_14, KEY_NAMES[held.get(i) - 1], s2.x, s2.y + 34, Palette.TEXT_MUTED, Align.center);
        }
    }

    private void drawButtons(GameRenderContext r, Batch b) {
        if (mySeat < 0 || health[mySeat] <= 0) return;
        boolean act = canAct();
        for (Button bt : buttons) {
            String label;
            boolean enabled = act;
            boolean hot = false;
            if (bt.kind() == BTN_SELF) {
                label = "S  Self";
                hot = act && target == mySeat;
            } else if (bt.kind() == BTN_FIRE) {
                label = "SPACE  FIRE";
                enabled = act && target >= 0;
                hot = enabled;
            } else {
                int n = count(items.get(mySeat), bt.kind());
                label = KEY_NAMES[bt.kind() - 1] + "  " + SHORT[bt.kind()] + (n > 1 ? " x" + n : "");
                enabled = act && n > 0;
                if (n == 0) label = KEY_NAMES[bt.kind() - 1] + "  " + SHORT[bt.kind()];
            }
            Color fill = hot ? (bt.kind() == BTN_FIRE ? Palette.DANGER : Palette.CTA) : enabled ? Palette.PANEL_LIGHT : Palette.PANEL;
            b.setColor(tmp.set(fill).mul(1, 1, 1, enabled ? 0.95f : 0.6f));
            r.tex.roundedPatch(8).draw(b, bt.x(), BTN_Y, bt.w(), BTN_H);
            b.setColor(Color.WHITE);
            r.fonts.draw(b, FontStyle.BODY_16, label, bt.x() + bt.w() / 2, BTN_Y + BTN_H / 2 + 8,
                    enabled ? Palette.TEXT : Palette.TEXT_MUTED, Align.center);
        }
    }

    private static int count(List<Integer> list, int v) {
        int n = 0;
        for (int x : list) if (x == v) n++;
        return n;
    }

    @Override
    public void drawDebug(GameRenderContext r) {
        Batch b = r.batch;
        float x = 20, top = 400, w = 420, h = 250;
        b.setColor(tmp.set(Palette.PANEL).mul(1, 1, 1, 0.92f));
        b.draw(r.tex.white, x, top - h, w, h);
        b.setColor(Color.WHITE);
        float y = top - 8;
        String commit = RouletteVerifier.hex(verifier.commit());
        r.fonts.draw(b, FontStyle.MONO_14, "commit (load " + verifier.latestLoad() + ")", x + 8, y, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, commit.length() > 32 ? commit.substring(0, 32) : commit, x + 8, y - 16, Palette.TEXT, Align.left);
        if (commit.length() > 32) r.fonts.draw(b, FontStyle.MONO_14, commit.substring(32), x + 8, y - 32, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "my nonce", x + 8, y - 52, Palette.DIAGNOSTIC, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, RouletteVerifier.hex(verifier.myNonce()), x + 8, y - 68, Palette.TEXT, Align.left);
        r.fonts.draw(b, FontStyle.MONO_14, "last seed " + RouletteVerifier.shortHex(lastSeed) + "  step " + (nextStep - 1)
                + "  queued " + pending.size(), x + 8, y - 88, Palette.DIAGNOSTIC, Align.left);
        float ly = y - 108;
        if (lastResult != null) {
            r.fonts.draw(b, FontStyle.MONO_14, "checks, load " + lastResult.loadNo(), x + 8, ly, Palette.DIAGNOSTIC, Align.left);
            ly -= 16;
            for (String step : lastResult.steps()) {
                r.fonts.draw(b, FontStyle.MONO_14, step, x + 8, ly, step.contains("FAIL") ? Palette.DANGER : Palette.TEXT, Align.left);
                ly -= 16;
            }
            if (lastResult.order() != null) {
                StringBuilder sb = new StringBuilder("order ");
                for (boolean l : lastResult.order()) sb.append(l ? 'L' : 'b');
                r.fonts.draw(b, FontStyle.MONO_14, sb, x + 8, ly, Palette.TEXT, Align.left);
            }
        } else {
            r.fonts.draw(b, FontStyle.MONO_14, "checks: waiting for the first reveal", x + 8, ly, Palette.TEXT_MUTED, Align.left);
        }
    }

    @Override
    public void dispose() {
        scene.releaseLights();
    }
}
