package coft.sim;

/**
 * 固定步长推进器：仿真只认 60Hz 的步，渲染帧率再乱也改不了轨迹。
 *
 * 确定性三原则：
 *   1) 步长固定 —— 绝不把 frameDt 直接喂给物理；
 *   2) 累积用 double —— float 逐帧累加会丢低位，几万 tick 后轨迹分叉；
 *   3) 单帧最多追 5 步 —— 卡顿后暴走追赶等于把卡顿反过来灌进物理，手感直接崩。
 * 追不上的时间**显式记为 dropped**，宁可丢时间也不让 acc 无限涨（那是死亡螺旋的起点）。
 */
public final class SimClock {

    /** 仿真步长：1/60 s。 */
    public static final float STEP = 1f / 60f;
    /** 单帧最多追的步数。 */
    public static final int MAX_CATCHUP = 5;
    /** 单帧 dt 上限：超过就按上限算，超出部分计入 dropped。 */
    public static final float MAX_FRAME_DT = 0.25f;

    private double acc;
    private long ticks;
    private int dropped;
    private float lastAlpha;

    /**
     * 推进一个渲染帧，返回本帧应执行的仿真步数（0..MAX_CATCHUP）。
     * alpha 为帧内插值系数，渲染时用它把两个仿真状态之间补平。
     *
     * **线程化后本方法只留给离线工具与自检。** 运行时唯一时间源是中枢的步号
     * （coft.loop.Hub / PLAN-THREAD §2）：物理线程按步号推进，一旦调用本方法
     * 就等于给仿真接了第二个时间源，轨迹将随壳的帧率漂移。
     * 两侧共用的只有常量 {@link #STEP} 与 {@link #MAX_CATCHUP}。
     */
    public int advance(float frameDt) {
        if (Float.isNaN(frameDt) || frameDt <= 0f) {
            lastAlpha = (float) (acc / STEP);
            return 0;
        }
        float dt = frameDt;
        if (dt > MAX_FRAME_DT) {
            dropped += (int) ((dt - MAX_FRAME_DT) / STEP);
            dt = MAX_FRAME_DT;
        }
        acc += dt;
        int n = 0;
        while (acc >= STEP && n < MAX_CATCHUP) {
            acc -= STEP;
            n++;
            ticks++;
        }
        if (acc >= STEP) {
            int lost = (int) (acc / STEP);
            acc -= lost * STEP;
            dropped += lost;
        }
        lastAlpha = (float) (acc / STEP);
        return n;
    }

    /** 渲染插值系数 ∈ [0,1)：当前渲染帧处在两个仿真步之间的位置。 */
    public float alpha() {
        return lastAlpha;
    }

    /** 已执行的仿真步总数（确定性轨迹的"时间戳"）。 */
    public long ticks() {
        return ticks;
    }

    /** 被丢弃的步数（卡顿或超追上限导致）。可观测，但**不参与**仿真。 */
    public int droppedTicks() {
        return dropped;
    }

    public void reset() {
        acc = 0d;
        ticks = 0L;
        dropped = 0;
        lastAlpha = 0f;
    }
}
