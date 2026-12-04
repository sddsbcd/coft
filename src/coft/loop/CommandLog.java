package coft.loop;

import java.util.Locale;

/**
 * 已施加命令日志（T3 重放恢复的地基，PLAN-THREAD §4）。
 *
 * **口径（关键）**：记的不是"中枢何时投递"，而是"物理在第几步**施加**"。
 * 命令环是"下一步整批抽干"，投递步号 ≠ 施加步号；只有施加步号才能让重放逐位复现。
 * 中枢拿着这份日志（数据量极小）做恢复与诊断，但**只读**。
 *
 * **单一写者**：只有物理侧写（唯一施加者）；中枢与自检只读。
 * 定容环：写满覆盖最老的，同时记下**被覆盖条目的最大步号** lastDroppedStep ——
 * 恢复时若 checkpoint 早于它，就说明日志出现空洞，必须**如实拒绝**恢复，不许假装复原成功。
 */
public final class CommandLog {

    public static final int CAP = 4096;

    private final long[] step = new long[CAP];
    private final int[] kind = new int[CAP];
    private final float[] pa = new float[CAP];
    private final float[] pb = new float[CAP];
    private final float[] pc = new float[CAP];

    private volatile long written;
    private long dropped;
    private long lastDroppedStep = -1L;

    /** 唯一写者调用：记一条"在第 atStep 步施加了这条命令"。 */
    public void record(long atStep, int kindNo, float a, float b, float c) {
        long w = written;
        if (w >= CAP) {
            int old = (int) ((w - CAP) & (CAP - 1));
            long ds = step[old];
            if (ds > lastDroppedStep) {
                lastDroppedStep = ds;
            }
            dropped++;
        }
        int i = (int) (w & (CAP - 1));
        step[i] = atStep;
        kind[i] = kindNo;
        pa[i] = a;
        pb[i] = b;
        pc[i] = c;
        written = w + 1;     // volatile 写在数据之后：这就是发布
    }

    /**
     * P6 持久化恢复用（只允许唯一写者调用）：清空全部记录与统计。
     * 恢复侧先清后装，保证日志与存档逐条一致。
     */
    public void clear() {
        written = 0L;
        dropped = 0L;
        lastDroppedStep = -1L;
    }

    /** P6 持久化恢复用：装回环满覆盖统计（值必须来自存档编码）。 */
    public void setMeta(long droppedCount, long lastDropped) {
        dropped = droppedCount;
        lastDroppedStep = lastDropped;
    }

    /**
     * 回滚用（只允许唯一写者调用）：把 atStep **之后**施加的记录截掉。
     *
     * 为什么必须截：恢复是"回到过去"，那些施加在 target 之后的命令属于被丢弃的未来。
     * 若把它们留在日志里，下一次恢复就会把"未来"当成"历史"重放进去 —— 那是最隐蔽的假成功。
     */
    public void truncateAfter(long atStep) {
        long w = written;
        long first = firstIndex();
        while (w > first && step[(int) ((w - 1) & (CAP - 1))] > atStep) {
            w--;
        }
        written = w;
    }

    /** 最老一条保留记录的绝对序号。 */
    public long firstIndex() {
        long w = written;
        return w > CAP ? w - CAP : 0L;
    }

    /** 总写入序号（下一条记录的绝对序号）。 */
    public long written() {
        return written;
    }

    /** 按下标取一条；越界返回 false。{@code out.tick} 装的是**施加步号**。 */
    public boolean get(long index, Command out) {
        if (index < firstIndex() || index >= written) {
            return false;
        }
        int i = (int) (index & (CAP - 1));
        out.set(step[i], kind[i], pa[i], pb[i], pc[i]);
        return true;
    }

    public int size() {
        return (int) (written - firstIndex());
    }

    /** 因环满被覆盖掉的条数。 */
    public long dropped() {
        return dropped;
    }

    /** 被覆盖掉的记录里**最大的施加步号**：恢复可用性的判据（-1 = 一条都没丢过）。 */
    public long lastDroppedStep() {
        return lastDroppedStep;
    }

    public String report() {
        return String.format(Locale.US,
                "cmdlog size=%d/%d written=%d dropped=%d lastDroppedStep=%d",
                size(), CAP, written, dropped, lastDroppedStep);
    }
}
