package party.common.game.hill;

public final class DiscState {
    public int x, y, vx, vy;
    public int dashCooldown;
    public int dashTicksLeft;
    public int respawnTicks;
    public int spawnAngle;
    public int score;

    public boolean dashing() { return dashTicksLeft > 0; }
    public boolean respawning() { return respawnTicks > 0; }

    public DiscState copyFrom(DiscState o) {
        x = o.x; y = o.y; vx = o.vx; vy = o.vy;
        dashCooldown = o.dashCooldown; dashTicksLeft = o.dashTicksLeft;
        respawnTicks = o.respawnTicks; spawnAngle = o.spawnAngle; score = o.score;
        return this;
    }

    public boolean sameMotion(DiscState o) {
        return x == o.x && y == o.y && vx == o.vx && vy == o.vy && dashCooldown == o.dashCooldown
                && dashTicksLeft == o.dashTicksLeft && respawnTicks == o.respawnTicks;
    }
}
