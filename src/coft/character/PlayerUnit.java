package coft.character;

import coft.loop.PhysicsUnit;

/**
 * 玩家布娃娃单元：30Hz 求解，预算 0.6ms（上限）。
 */
public final class PlayerUnit extends PhysicsUnit {

    public static final long BUDGET_NS = 800_000L;

    private final PlayerRagdoll body;

    public PlayerUnit(PlayerRagdoll body) {
        super("player", BUDGET_NS);
        if (body == null) {
            throw new IllegalArgumentException("玩家布娃娃不许为空");
        }
        this.body = body;
    }

    public PlayerRagdoll body() {
        return body;
    }

    @Override
    public void step(long tick) {
        body.step(tick);
    }
}
