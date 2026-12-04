package coft.host;

import java.util.Locale;

/** 阶段打点：M0 用来确认"启动链路哪一段真的跑到了"，避免靠日志猜。 */
public final class Bread {

    private static final ThreadLocal<long[]> STACK = ThreadLocal.withInitial(() -> new long[32]);
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private Bread() { }

    public static void begin(String stage) {
        int[] d = DEPTH.get();
        long[] st = STACK.get();
        if (d[0] < st.length) {
            st[d[0]] = System.nanoTime();
        }
        d[0]++;
        Log.line("[bread] >> " + stage);
    }

    public static void done(String stage) {
        int[] d = DEPTH.get();
        long[] st = STACK.get();
        d[0]--;
        double ms = 0d;
        if (d[0] >= 0 && d[0] < st.length) {
            ms = (System.nanoTime() - st[d[0]]) / 1_000_000.0;
        }
        Log.line(String.format(Locale.US, "[bread] << %s  (%.2f ms)", stage, ms));
    }

    public static void mark(String label) {
        Log.line("[bread] -- " + label + " @ " + System.currentTimeMillis());
    }
}
