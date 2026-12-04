package coft.sim;

/**
 * 命中详情的"揭晓排期"：命中当场只出粗判（快照 EV_*），
 * 详细报告固定延后 {@link #REVEAL_DELAY_STEPS} 步（60Hz 下 0.5s）再交给 HUD。
 *
 * <p>为什么要等：这是**设计出来的节奏**，不是后端追赶。算得早就憋到点再显示，
 * 算得慢就先显示"分析中"，算完到点补齐；玩家看到的是"这游戏有讲究"。
 *
 * <p>纪律：只按**仿真步**计时（{@code nowStep} 由调用方传入），绝不碰墙钟——
 * 否则同一场战斗在不同机器上揭晓顺序不同，回放也会不一致。
 * 队列只暂存票引用（≤ 延迟窗口内的未揭晓票），不做物理、不改状态。
 */
public final class HitRevealQueue {

    /** 揭晓延迟：30 步 = 0.5s（60Hz）。比 {@link HitQueue#MAX_DEFER_STEPS} 宽，清算必已结完。 */
    public static final int REVEAL_DELAY_STEPS = 30;

    private final HitTicket[] tickets;
    private final int[] cars;
    private final long[] due;
    private final boolean[] used;

    private int size;

    public HitRevealQueue() {
        this(32);
    }

    public HitRevealQueue(int capacity) {
        int cap = Math.max(4, capacity);
        tickets = new HitTicket[cap];
        cars = new int[cap];
        due = new long[cap];
        used = new boolean[cap];
    }

    /** 命中帧调用：登记一张票，到 {@code nowStep + REVEAL_DELAY_STEPS} 才允许揭晓。 */
    public void add(HitTicket t, int car, long nowStep) {
        int slot = -1;
        for (int i = 0; i < used.length; i++) {
            if (!used[i]) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            slot = oldestSlot();   // 满了：顶掉最老的一张（正常不会发生，延迟窗口远小于容量）
            used[slot] = false;
            size--;
        }
        tickets[slot] = t;
        cars[slot] = car;
        due[slot] = nowStep + REVEAL_DELAY_STEPS;
        used[slot] = true;
        size++;
    }

    /**
     * 取一张"到点且已结完"的票（按到期先后，同到期按登记先后）；没有返回 null。
     *
     * @param carOut 长度 ≥1；命中时写入车下标
     */
    public HitTicket pollReady(long nowStep, int[] carOut) {
        int best = -1;
        for (int i = 0; i < used.length; i++) {
            if (!used[i] || due[i] > nowStep) {
                continue;
            }
            HitTicket t = tickets[i];
            if (t == null || !t.finished()) {
                continue;          // 迟到的票：等它结完再揭晓，顺序不抢跑
            }
            if (best < 0 || due[i] < due[best]
                    || (due[i] == due[best] && orderOf(i) < orderOf(best))) {
                best = i;
            }
        }
        if (best < 0) {
            return null;
        }
        HitTicket t = tickets[best];
        if (carOut != null && carOut.length > 0) {
            carOut[0] = cars[best];
        }
        used[best] = false;
        tickets[best] = null;
        size--;
        return t;
    }

    public int size() {
        return size;
    }

    public void clear() {
        for (int i = 0; i < used.length; i++) {
            used[i] = false;
            tickets[i] = null;
            due[i] = 0L;
        }
        size = 0;
    }

    private int oldestSlot() {
        int best = -1;
        for (int i = 0; i < used.length; i++) {
            if (used[i] && (best < 0 || due[i] < due[best])) {
                best = i;
            }
        }
        return best < 0 ? 0 : best;
    }

    /** 登记先后：票号单调递增，可直接当同到期时的顺序键。 */
    private long orderOf(int slot) {
        return tickets[slot] == null ? Long.MAX_VALUE : tickets[slot].seq();
    }
}
