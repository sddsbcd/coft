package coft.flight.unit;

import java.util.Locale;

/**
 * 飞机快照的 seqlock 双缓冲槽（与 coft.loop.SnapshotSlot 同一发布模型）。
 *
 * <p>写侧只有一个：{@link AircraftPhysicsWorker}（或测试直接调用 {@link #publish}）；
 * 读侧任意线程：{@link #readInto(AircraftSnapshot)} 返回 true 时 dst 是一份完整一致的
 * 快照，false 表示正在发布/读撕裂，调用方沿用旧值即可。读侧永不阻塞写侧。</p>
 */
public final class AircraftSnapshotSlot {
    private final AircraftSnapshot[] buf;
    private volatile long seq;
    private volatile int published = -1;
    private int writing;

    private long publishes;
    private long okReads;
    private long staleReads;

    public AircraftSnapshotSlot(int controlSurfaceCount) {
        if (controlSurfaceCount < 0) {
            throw new IllegalArgumentException("controlSurfaceCount 不能为负: " + controlSurfaceCount);
        }
        this.buf = new AircraftSnapshot[] {
                new AircraftSnapshot(controlSurfaceCount),
                new AircraftSnapshot(controlSurfaceCount)
        };
    }

    public int controlSurfaceCount() {
        return buf[0].controlPositionsRad.length;
    }

    /** 写侧：复制 src 并发布，返回发布后的偶数 seq。 */
    public long publish(AircraftSnapshot src) {
        if (src == null) {
            throw new IllegalArgumentException("src 不能为 null");
        }
        checkLength(src.controlPositionsRad.length, "src");
        int w = writing;
        seq = seq + 1;                 // 变奇：读者看到后丢弃本次
        buf[w].copyFrom(src);
        published = w;                 // 发布指针在数据之后
        seq = seq + 1;                 // 变偶：稳定
        writing = 1 - w;
        publishes++;
        return seq;
    }

    /**
     * 读侧：成功时把完整快照复制进 dst 并返回 true；发布中/撞上写者返回 false。
     * dst 的长度必须等于槽的控制面数量。
     */
    public boolean readInto(AircraftSnapshot dst) {
        if (dst == null) {
            throw new IllegalArgumentException("dst 不能为 null");
        }
        checkLength(dst.controlPositionsRad.length, "dst");
        long s1 = seq;
        if ((s1 & 1L) != 0L) {
            staleReads++;
            return false;
        }
        int p = published;
        if (p < 0) {
            staleReads++;
            return false;
        }
        dst.copyFrom(buf[p]);
        if (seq != s1) {
            staleReads++;
            return false;
        }
        okReads++;
        return true;
    }

    /** 新建与槽长度匹配的快照容器（读侧初始化为未运行状态）。 */
    public AircraftSnapshot newSnapshot() {
        return new AircraftSnapshot(controlSurfaceCount());
    }

    public boolean hasValue() {
        return published >= 0;
    }

    public long seq() {
        return seq;
    }

    public long publishes() {
        return publishes;
    }

    public long okReads() {
        return okReads;
    }

    public long staleReads() {
        return staleReads;
    }

    public String report() {
        return String.format(Locale.US,
                "aircraft-slot seq=%d publishes=%d okReads=%d staleReads=%d",
                seq, publishes, okReads, staleReads);
    }

    private void checkLength(int actual, String which) {
        if (actual != controlSurfaceCount()) {
            throw new IllegalArgumentException(which + " 控制面数量不匹配: "
                    + actual + " != " + controlSurfaceCount());
        }
    }
}
