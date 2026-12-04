package coft.loop;

import coft.host.Log;

/**
 * 单元执行器：中枢每步依次叫醒各单元，顺手记账。
 *
 * <p>这一层只做三件事：按固定顺序跑、量每段耗时、超预算时定向告警。
 * **它不改变任何物理结果**——预算是体检，不是裁判；真要"跳过/挂起"必须由单元自己在
 * 安全点决定（见 {@link coft.sim.ArmorWalk} 的量子语义），由中枢在固定同步点并入。
 *
 * <p>日志纪律：同一个单元两次超预算告警之间至少隔 {@link #LOG_COOLDOWN_TICKS} 步，
 * 否则一个坏单元能把日志刷爆，真正的现场反而被冲掉。
 */
public final class UnitRunner {

    private static final long LOG_COOLDOWN_TICKS = 120L;

    /**
     * 判定"整机被挂起"的门槛：正常一步是 16.7ms。进程被切到后台、GC 长停、
     * 调试器暂停都会让某段计时暴涨；那不是单元真的慢，不能记进 ema/max，
     * 否则体检表会把调度噪声当成物理问题。
     */
    private static final long STALL_NS = 150_000_000L;

    private final PhysicsUnit[] units;
    private final UnitStat[] stats;
    private final long[] staticBudgets;

    private long runs;
    private long stalls;
    private long lastRunStartNs;
    private long lastStallLogTick = Long.MIN_VALUE;
    private long totalLastNs;
    private long totalEmaNs;
    private long totalMaxNs;

    public UnitRunner(PhysicsUnit... units) {
        if (units == null || units.length == 0) {
            throw new IllegalArgumentException("至少要有一个单元");
        }
        this.units = units.clone();
        this.stats = new UnitStat[units.length];
        this.staticBudgets = new long[units.length];
        for (int i = 0; i < units.length; i++) {
            PhysicsUnit u = units[i];
            if (u == null) {
                throw new IllegalArgumentException("单元[" + i + "]为空");
            }
            stats[i] = new UnitStat(u.name, u.budgetNs);
            staticBudgets[i] = u.budgetNs;
        }
    }

    /** 按固定顺序跑完本步（顺序 = 构造顺序，永远不改）。 */
    public void runAll(long tick) {
        long t0 = System.nanoTime();
        long gap = lastRunStartNs == 0L ? 0L : t0 - lastRunStartNs;
        boolean stalled = gap > STALL_NS;
        lastRunStartNs = t0;
        // 停顿只影响体检采样：物理步必须照跑。这里 return 会让 step 号前进但
        // 状态不前进，第一次 JIT/GC 停顿就会造成“同一输入不同轨迹”。
        if (stalled) {
            noteStall(tick, gap, "步间间隔");
        }
        for (int i = 0; i < units.length; i++) {
            long a = System.nanoTime();
            try {
                units[i].step(tick);
            } catch (Throwable t) {
                // 单元异常不许炸掉整个物理线程：记现场，交给中枢决定熔断。
                Log.err("unit:" + units[i].name + " step=" + tick, t);
                stats[i].lastNs = System.nanoTime() - a;
                stats[i].errorTick = tick;
                continue;
            }
            long d = System.nanoTime() - a;
            if (d > STALL_NS) {
                // 单个单元占到 250ms 以上，几乎只可能是被系统挂起/停表，不是物理慢。
                noteStall(tick, d, units[i].name);
                continue;
            }
            stats[i].record(d, tick);
            if (d > units[i].budgetNs && tick - stats[i].loggedStep >= LOG_COOLDOWN_TICKS) {
                stats[i].loggedStep = tick;
                Log.warn("[unit] 超预算 " + units[i].name + " " + UnitStat.ms(d)
                        + " > " + UnitStat.ms(units[i].budgetNs)
                        + " (ema " + UnitStat.ms(stats[i].emaNs()) + ")");
            }
        }
        long total = System.nanoTime() - t0;
        if (total > STALL_NS) {
            // 整步都超过挂起门槛（JIT 首步、后台、GC 长停）：这一步的单元样本已按
            // 单元自己判定处理，总和也不能进 ema/max，否则体检表永远留一个假尖峰。
            noteStall(tick, total, "整步");
            return;
        }
        totalLastNs = total;
        totalEmaNs = runs == 0L ? total : (totalEmaNs * 7L + total) / 8L;
        if (total > totalMaxNs) {
            totalMaxNs = total;
        }
        runs++;
    }

    public int count() {
        return units.length;
    }

    public UnitStat stat(int i) {
        return stats[i];
    }

    public long budgetNs(int i) {
        return staticBudgets[i];
    }

    public long totalLastNs() {
        return totalLastNs;
    }

    public long totalEmaNs() {
        return totalEmaNs;
    }

    public long totalMaxNs() {
        return totalMaxNs;
    }

    public long runs() {
        return runs;
    }

    /** 因进程挂起而被丢弃统计的步数（不计入 ema/max）。 */
    public long stalls() {
        return stalls;
    }

    private void noteStall(long tick, long gapNs, String where) {
        stalls++;
        if (tick - lastStallLogTick >= LOG_COOLDOWN_TICKS) {
            lastStallLogTick = tick;
            Log.warn("[unit] 检测到进程挂起(" + where + ")，丢弃本步统计: "
                    + UnitStat.ms(gapNs) + " 步=" + tick + " 累计丢弃=" + stalls);
        }
    }

    /** 全体摘要（每行一个单元），给日志/调试面板用。 */
    public String summary() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("physics total ema=").append(UnitStat.ms(totalEmaNs))
          .append(" max=").append(UnitStat.ms(totalMaxNs))
          .append(" last=").append(UnitStat.ms(totalLastNs))
          .append(" runs=").append(runs)
          .append(" stalls=").append(stalls);
        for (UnitStat s : stats) {
            sb.append('\n').append("  ").append(s.summary());
        }
        return sb.toString();
    }
}
