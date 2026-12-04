package coft.loop;

/**
 * 单元运行统计：中枢的"体检表"。
 *
 * <p>只记裸值，不算物理；时间来自 {@link System#nanoTime()}，**永远不参与仿真结果**，
 * 否则同一操作在不同机器上就会分出不同结局。
 */
public final class UnitStat {

    public final String name;
    public final long budgetNs;

    long lastNs;
    long emaNs;
    long maxNs;
    long runs;
    long overruns;

    /** 上次因超预算打日志的步号（-1 = 从没打过），用于限流，避免刷屏。 */
    long loggedStep = -1L;

    /** 最近一次抛异常的步号（-1 = 从未），中枢据此做定向日志/熔断判断。 */
    long errorTick = -1L;

    UnitStat(String name, long budgetNs) {
        this.name = name;
        this.budgetNs = budgetNs;
    }

    void record(long ns, long tick) {
        lastNs = ns;
        emaNs = runs == 0L ? ns : (emaNs * 7L + ns) / 8L;
        if (ns > maxNs) {
            maxNs = ns;
        }
        runs++;
        if (ns > budgetNs) {
            overruns++;
        }
    }

    public long lastNs() {
        return lastNs;
    }

    public long emaNs() {
        return emaNs;
    }

    public long maxNs() {
        return maxNs;
    }

    public long runs() {
        return runs;
    }

    public long overruns() {
        return overruns;
    }

    public boolean overBudget() {
        return lastNs > budgetNs;
    }

    public long errorTick() {
        return errorTick;
    }

    /** 一行摘要（毫秒，保留三位）。 */
    public String summary() {
        return name
                + " ema=" + ms(emaNs)
                + " max=" + ms(maxNs)
                + " last=" + ms(lastNs)
                + " budget=" + ms(budgetNs)
                + " over=" + overruns + "/" + runs
                + (errorTick >= 0L ? " err@" + errorTick : "");
    }

    static String ms(long ns) {
        return String.format(java.util.Locale.ROOT, "%.3fms", ns / 1e6);
    }
}
