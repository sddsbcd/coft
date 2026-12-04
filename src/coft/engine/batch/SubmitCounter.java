package coft.engine.batch;

import java.util.Arrays;
import java.util.Locale;

import coft.host.Cfg;

/**
 * 帧计数器。M0 的验收凭据全在这里：submits、上传/回读（必须为 0）、帧时间 p50/p99。
 * 注意：M0 没有绘制，此处测到的是「宿主帧间隔」，用来标定打点开销；M1 起才是 COFT 帧时间。
 */
public final class SubmitCounter {

    private static final int WINDOW = 4096;

    private static final long[] FRAME_NANOS = new long[WINDOW];
    private static int cursor;
    private static long frames;

    private static long frameStartNanos;

    private static int lastSubmits;
    private static int lastBatches;
    private static int lastVerts;
    private static int lastTris;
    private static int lastDegenerate;
    private static int peakSubmits;

    private static long uploadBytes;
    private static long uploadCalls;
    private static long readBytes;
    private static long readCalls;

    private SubmitCounter() { }

    public static void beginFrame() {
        frameStartNanos = System.nanoTime();
    }

    public static void record(DrawList.Stats s) {
        if (s == null) {
            return;
        }
        lastSubmits = s.submits;
        lastBatches = s.submits;
        lastVerts = s.verts;
        lastTris = s.tris;
        lastDegenerate = s.degenerate;
        if (s.submits > peakSubmits) {
            peakSubmits = s.submits;
        }
    }

    /** 上传 = 罪。M0 期望恒 0，任何非 0 都要在日志里当场抓获。 */
    public static void recordUpload(int bytes) {
        if (bytes <= 0) {
            return;
        }
        uploadBytes += bytes;
        uploadCalls++;
    }

    /** 回读 = 双重罪（TBDR 上会 stall 整条管线）。 */
    public static void recordRead(int bytes) {
        if (bytes <= 0) {
            return;
        }
        readBytes += bytes;
        readCalls++;
    }

    public static void endFrame() {
        long dt = System.nanoTime() - frameStartNanos;
        FRAME_NANOS[cursor % WINDOW] = dt;
        cursor++;
        frames++;
    }

    public static long frames() {
        return frames;
    }

    public static long uploadBytes() {
        return uploadBytes;
    }

    public static long readBytes() {
        return readBytes;
    }

    public static int peakSubmits() {
        return peakSubmits;
    }

    public static int lastSubmits() {
        return lastSubmits;
    }

    public static double p50Ms() {
        return percentileMs(0.50);
    }

    public static double p99Ms() {
        return percentileMs(0.99);
    }

    private static double percentileMs(double q) {
        int n = Math.min(cursor, WINDOW);
        if (n <= 0) {
            return 0d;
        }
        long[] copy = Arrays.copyOf(FRAME_NANOS, n);
        Arrays.sort(copy);
        int idx = (int) Math.round(q * (n - 1));
        if (idx < 0) {
            idx = 0;
        }
        if (idx >= n) {
            idx = n - 1;
        }
        return copy[idx] / 1_000_000.0;
    }

    public static void reset() {
        Arrays.fill(FRAME_NANOS, 0L);
        cursor = 0;
        frames = 0;
        lastSubmits = 0;
        lastBatches = 0;
        lastVerts = 0;
        lastTris = 0;
        lastDegenerate = 0;
        peakSubmits = 0;
        uploadBytes = 0;
        uploadCalls = 0;
        readBytes = 0;
        readCalls = 0;
    }

    public static String report() {
        return String.format(Locale.US,
                "frames=%d 帧间隔p50=%.2fms p99=%.2fms | submits(last=%d peak=%d 预算=%d) verts=%d tris=%d 退化=%d"
                        + " | 上传=%dB(%d次) 回读=%dB(%d次)",
                frames, p50Ms(), p99Ms(), lastSubmits, peakSubmits, Cfg.SUBMIT_BUDGET,
                lastVerts, lastTris, lastDegenerate,
                uploadBytes, uploadCalls, readBytes, readCalls);
    }
}
