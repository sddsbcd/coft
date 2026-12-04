package coft.loop;

import java.util.Locale;

/**
 * 中枢 → 物理 的单生产者单消费者命令环（PLAN-THREAD §3 第 1 条）。
 *
 * 三条硬契约：
 *   1) 投递永不阻塞：环满即丢**最新**一条并计数（丢输入不丢帧，中枢绝不为谁让路）；
 *   2) 严格 FIFO：顺序即语义，物理按序消费，确定性从这条线开始；
 *   3) 零分配：数组预分配 + 外部 Command 实例复用，投递不产生垃圾。
 *
 * 为什么不用锁、也不用 CAS：单生产者单消费者下 head / tail 各自只有一个写者，
 * volatile 写天然完成发布（先写数据、后写 head），读侧见到 head 增长就必然见到数据。
 */
public final class CommandRing {

    /** 必须是 2 的幂（用 & (CAP-1) 取模）。 */
    public static final int CAP = 1024;

    private final long[] tick = new long[CAP];
    private final int[] kind = new int[CAP];
    private final float[] pa = new float[CAP];
    private final float[] pb = new float[CAP];
    private final float[] pc = new float[CAP];

    private volatile int head;   // 生产者写指针（中枢线程）
    private volatile int tail;   // 消费者读指针（物理线程）

    private long pushed;
    private long dropped;
    private long popped;

    /**
     * 生产者（中枢）调用：非阻塞。
     * 环满则丢弃**这一条**并返回 false —— 队列里的老命令一条不动（保序优先于保新）。
     */
    public boolean push(long tickNo, int kindNo, float a, float b, float c) {
        int h = head;
        if (h - tail >= CAP) {
            dropped++;
            return false;
        }
        int i = h & (CAP - 1);
        tick[i] = tickNo;
        kind[i] = kindNo;
        pa[i] = a;
        pb[i] = b;
        pc[i] = c;
        head = h + 1;        // volatile 写在数据之后：这就是发布
        pushed++;
        return true;
    }

    /** 消费者（物理）调用：取一条填进 out；空则返回 false。 */
    public boolean poll(Command out) {
        int t = tail;
        if (t >= head) {
            return false;
        }
        int i = t & (CAP - 1);
        out.set(tick[i], kind[i], pa[i], pb[i], pc[i]);
        tail = t + 1;
        popped++;
        return true;
    }

    public int size() {
        return head - tail;
    }

    public boolean isEmpty() {
        return tail >= head;
    }

    public boolean isFull() {
        return head - tail >= CAP;
    }

    public long pushed() {
        return pushed;
    }

    public long dropped() {
        return dropped;
    }

    public long popped() {
        return popped;
    }

    public String report() {
        return String.format(Locale.US, "ring size=%d/%d pushed=%d popped=%d dropped=%d",
                size(), CAP, pushed, popped, dropped);
    }
}
