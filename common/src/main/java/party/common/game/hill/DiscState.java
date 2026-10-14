package party.common.game.hill;

/**
 * One player's disc in King of the Hill (docs/games/40 §2). Positions and velocities are Q16.16
 * pixels (per tick); everything else is a plain int. Mutable so neither the server nor the
 * predictor allocates per tick.
 */
public final class DiscState {
    public int x, y, vx, vy;
    public int dashCooldown;
    public int dashTicksLeft;
    public int respawnTicks;
    /** Where the next respawn happens: a binary angle / 256 around the arena (the server picks it). */
    public int spawnAngle;
    /** Server-owned: never predicted. */
    public int score;

    public boolean dashing() { return dashTicksLeft > 0; }
    public boolean respawning() { return respawnTicks > 0; }

    public DiscState copyFrom(DiscState o) {
        x = o.x; y = o.y; vx = o.vx; vy = o.vy;
        dashCooldown = o.dashCooldown; dashTicksLeft = o.dashTicksLeft;
        respawnTicks = o.respawnTicks; spawnAngle = o.spawnAngle; score = o.score;
        return this;
    }

    /** True if every simulated field matches (score excluded: it is not part of the step). */
    public boolean sameMotion(DiscState o) {
        return x == o.x && y == o.y && vx == o.vx && vy == o.vy && dashCooldown == o.dashCooldown
                && dashTicksLeft == o.dashTicksLeft && respawnTicks == o.respawnTicks;
    }
}
