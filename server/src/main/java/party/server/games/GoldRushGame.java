package party.server.games;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import party.common.game.GameConstants;
import party.common.game.MinigameId;
import party.common.game.PlayerInfo;
import party.common.game.Scoring;
import party.common.game.goldrush.GoldRushCodec;
import party.common.game.goldrush.GoldRushRules;
import party.common.net.Connection;
import party.common.net.MsgType;

/**
 * Gold Rush Lite (docs/games/20). The point is per-viewer information: a dig result goes only to
 * the digger, and no tile value or total is broadcast before the showdown.
 */
public final class GoldRushGame implements Minigame {
    private enum Step { PICKING, DIGGING, SHOWDOWN, DONE }

    private final ByteBuffer scratch = ByteBuffer.allocate(Connection.MAX_RELIABLE_BODY);
    private GameContext ctx;
    private List<PlayerInfo> seats = List.of();
    private int[] values;
    private final int[] dugByMask = new int[GoldRushRules.TILES];
    private final int[] totals = new int[GameConstants.MAX_PLAYERS];
    private final int[] pick = new int[GameConstants.MAX_PLAYERS];
    @SuppressWarnings("unchecked")
    private final List<GoldRushCodec.MyResult>[] results = new List[GameConstants.MAX_PLAYERS];
    private int phase;
    private Step step = Step.PICKING;
    private int stepTick;
    private int tick;
    private int firstPromptTick;
    private boolean prompted;

    @Override public MinigameId id() { return MinigameId.GOLD_RUSH; }

    @Override
    public void onStart(GameContext ctx, List<PlayerInfo> seats, int countdownTicks) {
        this.ctx = ctx;
        this.seats = seats;
        tick = ctx.tick();
        values = GoldRushRules.shuffledValues(ctx.random());
        for (int i = 0; i < results.length; i++) results[i] = new ArrayList<>();
        phase = 1;
        firstPromptTick = tick + countdownTicks;
        step = Step.PICKING;
        java.util.Arrays.fill(pick, -1);
    }

    private void startPicking() {
        step = Step.PICKING;
        stepTick = tick;
        prompted = true;
        java.util.Arrays.fill(pick, -1);
        GoldRushCodec.Prompt p = new GoldRushCodec.Prompt(phase, GoldRushRules.PICK_TIMEOUT_TICKS, availableMask());
        broadcast(MsgType.TURN_PROMPT, b -> GoldRushCodec.encodePrompt(b, p));
    }

    private int availableMask() {
        int mask = 0;
        for (int t = 0; t < GoldRushRules.TILES; t++) if (dugByMask[t] == 0) mask |= 1 << t;
        return mask;
    }

    @Override
    public void tick(int t) {
        tick = t;
        switch (step) {
            case PICKING -> {
                if (!prompted) {
                    if (t >= firstPromptTick) startPicking();
                    return;
                }
                if (everyonePicked() || t - stepTick >= GoldRushRules.PICK_TIMEOUT_TICKS) resolvePhase();
            }
            case DIGGING -> {
                if (t - stepTick < GoldRushRules.AFTER_PHASE_TICKS) return;
                if (phase < GoldRushRules.PHASES && availableMask() != 0) {
                    phase++;
                    startPicking();
                } else {
                    startShowdown();
                }
            }
            case SHOWDOWN -> {
                if (t - stepTick >= GoldRushRules.SHOWDOWN_TICKS) step = Step.DONE;
            }
            case DONE -> { }
        }
    }

    private boolean everyonePicked() {
        for (PlayerInfo p : seats) {
            if (pick[p.id()] < 0 && ctx.isConnected(p.id())) return false;
        }
        return true;
    }

    private void resolvePhase() {
        Map<Integer, List<Integer>> pickersByTile = new HashMap<>();
        for (PlayerInfo p : seats) {
            if (pick[p.id()] >= 0) pickersByTile.computeIfAbsent(pick[p.id()], k -> new ArrayList<>()).add(p.id());
        }
        List<GoldRushCodec.Dig> digs = new ArrayList<>();
        for (int t = 0; t < GoldRushRules.TILES; t++) {
            List<Integer> pickers = pickersByTile.get(t);
            if (pickers == null) continue;
            int n = pickers.size();
            int share = GoldRushRules.share(values[t], n);
            for (int p : pickers) {
                totals[p] += share;
                results[p].add(new GoldRushCodec.MyResult(t, values[t], share));
                dugByMask[t] |= 1 << p;
                digs.add(new GoldRushCodec.Dig(p, t));
                GoldRushCodec.DigResult r = new GoldRushCodec.DigResult(phase, t, values[t], share, n);
                // the value goes to this digger and nobody else
                send(p, b -> GoldRushCodec.encodeDigResult(b, r));
            }
        }
        broadcast(MsgType.EVENT, b -> GoldRushCodec.encodePhaseDug(b, new GoldRushCodec.PhaseDug(phase, digs)));
        step = Step.DIGGING;
        stepTick = tick;
    }

    private void startShowdown() {
        List<GoldRushCodec.Total> list = new ArrayList<>();
        for (PlayerInfo p : seats) list.add(new GoldRushCodec.Total(p.id(), totals[p.id()]));
        GoldRushCodec.Showdown s = new GoldRushCodec.Showdown(values.clone(), dugByMask.clone(), list);
        broadcast(MsgType.EVENT, b -> GoldRushCodec.encodeShowdown(b, s));
        step = Step.SHOWDOWN;
        stepTick = tick;
    }

    @Override
    public void onMessage(int playerId, int type, ByteBuffer body) {
        if (type != MsgType.TURN_ACTION) {
            ctx.log("unexpected " + MsgType.name(type) + " from " + playerId);
            return;
        }
        try {
            GoldRushCodec.Action a = GoldRushCodec.decodeAction(body);
            boolean valid = step == Step.PICKING && prompted && a.phase() == phase
                    && a.tile() >= 0 && a.tile() < GoldRushRules.TILES && dugByMask[a.tile()] == 0
                    && playerId < pick.length && pick[playerId] < 0 && isSeated(playerId);
            if (!valid) {
                ctx.log("invalid pick " + a + " from " + playerId);
                return;
            }
            pick[playerId] = a.tile();
            GoldRushCodec.Picked picked = new GoldRushCodec.Picked(phase, playerId);
            broadcast(MsgType.EVENT, b -> GoldRushCodec.encodePicked(b, picked));
        } catch (BufferUnderflowException e) {
            ctx.log("short action from " + playerId);
        }
    }

    private boolean isSeated(int playerId) {
        for (PlayerInfo p : seats) if (p.id() == playerId) return true;
        return false;
    }

    @Override
    public void onConnectionChanged(int playerId, boolean connected) {
        if (!connected || !isSeated(playerId)) return;
        int stepCode = switch (step) {
            case PICKING -> GoldRushCodec.STEP_PICKING;
            case DIGGING -> GoldRushCodec.STEP_DIGGING;
            default -> GoldRushCodec.STEP_SHOWDOWN;
        };
        int left = switch (step) {
            case PICKING -> Math.max(0, GoldRushRules.PICK_TIMEOUT_TICKS - (tick - stepTick));
            case DIGGING -> Math.max(0, GoldRushRules.AFTER_PHASE_TICKS - (tick - stepTick));
            default -> Math.max(0, GoldRushRules.SHOWDOWN_TICKS - (tick - stepTick));
        };
        int pickedMask = 0;
        for (PlayerInfo p : seats) if (pick[p.id()] >= 0) pickedMask |= 1 << p.id();
        GoldRushCodec.StateSync sync = new GoldRushCodec.StateSync(phase, stepCode, left, availableMask(),
                dugByMask.clone(), step == Step.PICKING ? pick[playerId] : -1, pickedMask, List.copyOf(results[playerId]));
        send(playerId, b -> GoldRushCodec.encodeStateSync(b, sync));
        if (step == Step.SHOWDOWN || step == Step.DONE) {
            List<GoldRushCodec.Total> list = new ArrayList<>();
            for (PlayerInfo p : seats) list.add(new GoldRushCodec.Total(p.id(), totals[p.id()]));
            GoldRushCodec.Showdown s = new GoldRushCodec.Showdown(values.clone(), dugByMask.clone(), list);
            sendEvent(playerId, b -> GoldRushCodec.encodeShowdown(b, s));
        }
    }

    @Override public boolean isComplete() { return step == Step.DONE; }

    @Override
    public Map<Integer, Integer> placements() {
        Map<Integer, Integer> byId = new HashMap<>();
        for (PlayerInfo p : seats) byId.put(p.id(), totals[p.id()]);
        return Scoring.placementsFromScores(byId);
    }

    @Override public int maxDurationTicks() { return GoldRushRules.MAX_DURATION_TICKS; }

    private interface Body { void write(ByteBuffer b); }

    private void broadcast(int type, Body body) {
        fill(body);
        ctx.broadcast(Connection.CH_TURN, type, scratch.array(), scratch.position());
    }

    private void send(int playerId, Body body) {
        fill(body);
        ctx.sendTo(playerId, Connection.CH_TURN, MsgType.PRIVATE_EVENT, scratch.array(), scratch.position());
    }

    private void sendEvent(int playerId, Body body) {
        fill(body);
        ctx.sendTo(playerId, Connection.CH_TURN, MsgType.EVENT, scratch.array(), scratch.position());
    }

    private void fill(Body body) {
        scratch.clear();
        scratch.put((byte) id().code);
        body.write(scratch);
    }

    // visible for tests
    int[] values() { return values; }
    int total(int playerId) { return totals[playerId]; }
    int phase() { return phase; }
}
