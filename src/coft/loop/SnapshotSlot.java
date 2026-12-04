package coft.loop;

import java.util.Locale;

/**
 * seqlock 快照槽（PLAN-THREAD §3 第 3 条）：**一次锁都不加**。
 *
 * 写侧（物理线程，唯一写者）：
 *   seq++ 变奇（作废） → 填缓冲 → published 指向该缓冲 → seq++ 变偶（稳定）。
 * 读侧（渲染 / 中枢，任意多读者）：
 *   seq 为奇、或读完 seq 变了 → 丢弃本次、沿用上一份。
 *
 * 因此：读侧永不阻塞、永不读到撕裂数据；写侧永不被读者拖慢。
 * 双缓冲轮换保证"正在写的块"永远不是"published 的块"。
 */
public final class SnapshotSlot {

    private final Snapshot[] buf = { new Snapshot(), new Snapshot() };
    private volatile long seq;
    private volatile int published = -1;   // 最近一次完整发布过的缓冲下标；-1 = 尚无有效快照
    private int writing;                   // 仅写者访问（轮换用）

    private long publishes;
    private long okReads;
    private long staleReads;

    /** 唯一写者调用：返回发布后的 seq（偶数）。 */
    public long publish(Snapshot src) {
        int w = writing;
        src.seal();                    // 发布即盖章：写侧漏填校验和这种事不该由人记着
        seq = seq + 1;                 // 变奇：在读者眼里作废
        buf[w].copyFrom(src);
        published = w;                 // 发布指针（volatile，在数据之后）
        seq = seq + 1;                 // 变偶：稳定
        writing = 1 - w;
        publishes++;
        return seq;
    }

    /** 任意读者调用：读到自洽快照返回 true；正在写 / 撞上冲突返回 false（调用方沿用旧值）。 */
    public boolean readInto(Snapshot dst) {
        long s1 = seq;
        if ((s1 & 1L) != 0L) {         // 写者正在填：这次不要
            staleReads++;
            return false;
        }
        int p = published;
        if (p < 0) {                   // 还没有过有效快照
            staleReads++;
            return false;
        }
        dst.copyFrom(buf[p]);
        if (seq != s1) {               // 读完发现写者插进来了：这次作废
            staleReads++;
            return false;
        }
        okReads++;
        return true;
    }

    public long seq() {
        return seq;
    }

    public boolean hasValue() {
        return published >= 0;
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
        return String.format(Locale.US, "slot seq=%d publishes=%d okReads=%d staleReads=%d",
                seq, publishes, okReads, staleReads);
    }
}
