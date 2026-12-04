package coft.host;

/** COFT 的统一输出口。M0 阶段先打到 stdout（真机走 log4j），便于离线自检。 */
public final class Log {

    private static volatile boolean bound;
    private static Object logger;

    private Log() { }

    public static void bind(Object log4jLogger) {
        logger = log4jLogger;
        bound = log4jLogger != null;
    }

    public static void hard(String msg) {
        raw("COFT |===== " + msg + " =====|");
    }

    public static void line(String msg) {
        raw("COFT | " + msg);
    }

    public static void warn(String msg) {
        raw("COFT ! " + msg);
    }

    public static void err(String where, Throwable t) {
        raw("COFT !!! " + where + " : " + t);
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 12; i++) {
            raw("COFT !!!     at " + st[i]);
        }
        Throwable c = t.getCause();
        if (c != null) {
            raw("COFT !!!     caused by " + c);
        }
    }

    private static void raw(String s) {
        if (bound && logger != null) {
            try {
                logger.getClass().getMethod("info", String.class).invoke(logger, s);
                return;
            } catch (Throwable ignore) {
                bound = false;
            }
        }
        System.out.println(s);
    }
}
