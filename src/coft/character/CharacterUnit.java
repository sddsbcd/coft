package coft.character;

import coft.loop.PhysicsUnit;

/**
 * 角色单元：把 {@link CharacterWorld} 挂到中枢的固定节拍上。
 *
 * 预算 1.5ms 是**上限**，不是目标；256 人的权威端只做根节点 + 胶囊检测 + 地形吸附，
 * 正常应远低于这个数。真超了由体检表记账，降级策略见 ARCHITECTURE.md 9.5。
 */
public final class CharacterUnit extends PhysicsUnit {

    public static final long BUDGET_NS = 1_000_000L;

    private final CharacterWorld world;
    private final CharacterGait gait;
    private final CharacterAI ai;

    public CharacterUnit(CharacterWorld world) {
        this(world, null, null);
    }

    public CharacterUnit(CharacterWorld world, CharacterGait gait) {
        this(world, gait, null);
    }

    public CharacterUnit(CharacterWorld world, CharacterGait gait, CharacterAI ai) {
        super("characters", BUDGET_NS);
        if (world == null) {
            throw new IllegalArgumentException("角色世界不许为空");
        }
        this.world = world;
        this.gait = gait;
        this.ai = ai;
    }

    public CharacterWorld world() {
        return world;
    }

    public CharacterGait gait() {
        return gait;
    }

    public CharacterAI ai() {
        return ai;
    }

    @Override
    public void step(long tick) {
        world.step(tick);
        if (gait != null) {
            gait.update(world, tick);
        }
        if (ai != null) {
            ai.update(tick);
        }
    }
}
