package coft.loop;

import coft.host.Log;

/**
 * 体检表：物理各单元的耗时/超预算情况，发布到中枢手中。
 *
 * <p>物理线程每发布一次快照顺手写一次；中枢/验收面板只读，永不等待
 * （seqlock 式版本号，读侧重试有限次数，读不到就用上次的值）。
 *
 * <p>刻意只放**观测数据**：这里没有任何"跳过/降级"逻辑，不参与仿真结果。
 * 真降级由中枢看门狗按快照年龄判定（见 {@link Watchdog}）。
 *
 * <p>定向日志：某单元连续 {@link #SUSTAINED_PUBLISHES} 次发布都超预算，
 * 才打一条"持续超预算"告警，并附全体单元明细；同一单元 {@link #LOG_COOLDOWN_TICKS}
 * 步内不再重复，避免一个坏单元刷爆日志。
 */
public final class LoadReport {

    private static final int SUSTAINED_PUBLISHES = 180;   // ≈3 秒（60Hz 发布）
    private static final long LOG_COOLDOWN_TICKS = 300L;  // ≈5 秒

    private String[] names;
    private long[] budgetNs;
    private long[] emaNs;
    private long[] maxNs;
    private long[] lastNs;
    private long[] runs;
    private long[] overruns;
    private long[] errTick;
    private int[] streak;
    private long[] loggedTick;

    private volatile long version;
    private volatile int size;
    private volatile long tick = -1L;
    private volatile long totalEmaNs;
    private volatile long totalMaxNs;
    private volatile long totalLastNs;
    private volatile long publishRuns;

    public LoadReport() {
        this(8);
    }

    public LoadReport(int capacity) {
        int cap = Math.max(1, capacity);
        names = new String[cap];
        budgetNs = new long[cap];
        emaNs = new long[cap];
        maxNs = new long[cap];
        lastNs = new long[cap];
        runs = new long[cap];
        overruns = new long[cap];
        errTick = new long[cap];
        streak = new int[cap];
        loggedTick = new long[cap];
        for (int i = 0; i < cap; i++) {
            errTick[i] = -1L;
            loggedTick[i] = -1L;
        }
    }

    /** 物理线程调用：把当前体检结果推到中枢。只在物理线程读写数组。 */
    void publish(UnitRunner r) {
        if (r == null) {
            return;
        }
        int n = r.count();
        version++;                       // 奇数 = 正在写
        if (n > names.length) {
            grow(n);
        }
        for (int i = 0; i < n; i++) {
            UnitStat st = r.stat(i);
            names[i] = st.name;
            budgetNs[i] = st.budgetNs;
            emaNs[i] = st.emaNs();
            maxNs[i] = st.maxNs();
            lastNs[i] = st.lastNs();
            runs[i] = st.runs();
            overruns[i] = st.overruns();
            errTick[i] = st.errorTick();
            streak[i] = st.lastNs() > st.budgetNs ? streak[i] + 1 : 0;
        }
        size = n;
        tick = r.runs();
        totalEmaNs = r.totalEmaNs();
        totalMaxNs = r.totalMaxNs();
        totalLastNs = r.totalLastNs();
        publishRuns++;
        long now = r.runs();
        version++;                       // 偶数 = 已写完

        for (int i = 0; i < n; i++) {
            if (streak[i] >= SUSTAINED_PUBLISHES
                    && now - loggedTick[i] >= LOG_COOLDOWN_TICKS) {
                loggedTick[i] = now;
                Log.warn("[load] 持续超预算 " + names[i] + " 已 " + streak[i]
                        + " 次发布\n" + summary());
            }
        }
    }

    private void grow(int need) {
        int cap = Math.max(need, names.length * 2);
        String[] nn = new String[cap];
        long[] nb = new long[cap];
        long[] ne = new long[cap];
        long[] nx = new long[cap];
        long[] nl = new long[cap];
        long[] nr = new long[cap];
        long[] no = new long[cap];
        long[] nerr = new long[cap];
        int[] ns = new int[cap];
        long[] nlog = new long[cap];
        System.arraycopy(names, 0, nn, 0, names.length);
        System.arraycopy(budgetNs, 0, nb, 0, names.length);
        System.arraycopy(emaNs, 0, ne, 0, names.length);
        System.arraycopy(maxNs, 0, nx, 0, names.length);
        System.arraycopy(lastNs, 0, nl, 0, names.length);
        System.arraycopy(runs, 0, nr, 0, names.length);
        System.arraycopy(overruns, 0, no, 0, names.length);
        System.arraycopy(errTick, 0, nerr, 0, names.length);
        System.arraycopy(streak, 0, ns, 0, names.length);
        System.arraycopy(loggedTick, 0, nlog, 0, names.length);
        for (int i = names.length; i < cap; i++) {
            nerr[i] = -1L;
            nlog[i] = -1L;
        }
        names = nn;
        budgetNs = nb;
        emaNs = ne;
        maxNs = nx;
        lastNs = nl;
        runs = nr;
        overruns = no;
        errTick = nerr;
        streak = ns;
        loggedTick = nlog;
    }

    public boolean hasValue() {
        return version != 0L;
    }

    public long tick() {
        return tick;
    }

    public int size() {
        return size;
    }

    public long totalEmaNs() {
        return totalEmaNs;
    }

    public long totalMaxNs() {
        return totalMaxNs;
    }

    public long totalLastNs() {
        return totalLastNs;
    }

    public long publishRuns() {
        return publishRuns;
    }

    /** 一行摘要，给日志/验收面板。读侧不阻塞。 */
    public String line() {
        return "physics total ema=" + ms(totalEmaNs)
                + " max=" + ms(totalMaxNs)
                + " last=" + ms(totalLastNs)
                + " runs=" + publishRuns;
    }

    /** 全体明细（每单元一行）。seqlock 读：重试有限次数，最坏返回半新半旧但绝不卡物理。 */
    public String summary() {
        for (int attempt = 0; attempt < 8; attempt++) {
            long v1 = version;
            if ((v1 & 1L) != 0L) {
                Thread.onSpinWait();
                continue;
            }
            int n = size;
            if (n > names.length) {
                continue;
            }
            StringBuilder sb = new StringBuilder(256);
            sb.append("physics total ema=").append(ms(totalEmaNs))
              .append(" max=").append(ms(totalMaxNs))
              .append(" last=").append(ms(totalLastNs))
              .append(" runs=").append(publishRuns);
            for (int i = 0; i < n; i++) {
                sb.append('\n').append("  ").append(names[i])
                  .append(" ema=").append(ms(emaNs[i]))
                  .append(" max=").append(ms(maxNs[i]))
                  .append(" last=").append(ms(lastNs[i]))
                  .append(" budget=").append(ms(budgetNs[i]))
                  .append(" over=").append(overruns[i]).append('/').append(runs[i]);
                if (errTick[i] >= 0L) {
                    sb.append(" err@").append(errTick[i]);
                }
            }
            if (version == v1) {
                return sb.toString();
            }
        }
        return line();
    }

    static String ms(long ns) {
        return String.format(java.util.Locale.ROOT, "%.3fms", ns / 1e6);
    }
}
