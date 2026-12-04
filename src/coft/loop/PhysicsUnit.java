package coft.loop;

/**
 * 物理单元：挂在中枢节拍上的一件**独立工作**。
 *
 * <p>为什么不再写成"一个大 stepWorld 从头算到尾"：
 * 物理不是统一的一块，而是各管一段——车体、弹道、命中清算各有自己的状态与成本。
 * 拆成单元后，中枢能知道"这一段花了多少、谁在拖"，也才能在以后只隔离出问题的那一段，
 * 而不是整条物理一起停。
 *
 * <p>纪律：
 * <ul>
 *   <li>单元只领步号，不自己数时间（时间源永远只有中枢）；</li>
 *   <li>单元内的计算顺序固定，预算只决定"什么时候跑"，不改变"算什么"；</li>
 *   <li>{@link #step} 不得阻塞、不得等待别的单元（要等就变成挂起，下一步续算）。</li>
 * </ul>
 */
public abstract class PhysicsUnit {

    /** 单元名，日志与统计用（英文短名，便于 grep）。 */
    public final String name;

    /** 本单元每步的毫秒预算（纳秒存）。超了只记账/告警，不在这里改物理。 */
    public final long budgetNs;

    protected PhysicsUnit(String name, long budgetNs) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("单元名不许为空");
        }
        this.name = name;
        this.budgetNs = budgetNs;
    }

    /** 推进本步。tick 是中枢步号；实现必须无锁、无分配（热路径）。 */
    public abstract void step(long tick);
}
