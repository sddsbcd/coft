package coft.loop;

import java.util.Locale;

/**
 * 看门狗（PLAN-THREAD §4）：把物理唯一的真实失效形态 —— **停转** —— 翻译成中枢能处理的信号。
 *
 * 判据是"连续多少个**中枢步**没有新 physSeq"，**不看墙钟**：时间只有中枢一个来源，
 * 这条纪律在看门狗这里同样成立（也用不着；中枢步号本身就是节拍）。
 *
 * | 停滞 | 档位 | 动作 |
 * |---|---|---|
 * | ≥ 6 步（100ms） | STALLED | HUD 轻提示；中枢照常跑 |
 * | ≥ 18 步（300ms） | LOST | 冻结快照 + 明确提示 + 置降级标志 |
 *
 * **降级不许被悄悄抹掉**：physSeq 重新跳动了只把档位拉回 OK；degraded 必须由
 * 恢复动作（重放复原成功）后显式 {@link #clearDegraded()} 才能清掉。
 *
 * 尚未起跑（hasValue=false）不算停转 —— 开机还没出第一份快照就报"物理挂了"是误报。
 *
 * 只读用法：本类状态只有中枢线程写（单写者），自检可直接喂合成步号做精确边界验证。
 */
public final class Watchdog {

    /** 6 步 × 16.667ms ≈ 100ms。 */
    public static final int STALL_TICKS = 6;
    /** 18 步 × 16.667ms ≈ 300ms。 */
    public static final int LOST_TICKS = 18;

    public static final int OK = 0;
    public static final int STALLED = 1;
    public static final int LOST = 2;

    private int state = OK;
    private boolean degraded;
    private long lastSeq = -1L;
    private long lastChangeStep;
    private long transitions;
    private long lostCount;
    private long recovered;

    /**
     * 每个中枢步调一次。
     *
     * @param step     中枢当前步号（唯一时间源）
     * @param seq      物理发布序号（SnapshotSlot.seq()）
     * @param hasValue 物理是否已经出过有效快照
     */
    public int observe(long step, long seq, boolean hasValue) {
        if (!hasValue) {
            lastSeq = -1L;                 // 还没起跑：不报警，等第一份快照
            setState(OK);
            return state;
        }
        if (seq != lastSeq) {
            lastSeq = seq;
            lastChangeStep = step;
            if (state != OK) {
                setState(OK);
                recovered++;
            }
            return state;
        }
        long idle = step - lastChangeStep;
        if (idle >= LOST_TICKS) {
            setState(LOST);
            degraded = true;               // 只置位，不自动清
        } else if (idle >= STALL_TICKS) {
            setState(STALLED);
        }
        return state;
    }

    private void setState(int s) {
        if (s != state) {
            state = s;
            transitions++;
            if (s == LOST) {
                lostCount++;
            }
        }
    }

    /** 恢复动作成功后由中枢显式调用：解除降级（冻结一并解除）。 */
    public void clearDegraded() {
        degraded = false;
    }

    public int state() {
        return state;
    }

    public String stateName() {
        return state == LOST ? "LOST" : (state == STALLED ? "STALLED" : "OK");
    }

    public boolean stalled() {
        return state == STALLED;
    }

    /** 冻结 = 已判 LOST：画面定格在停转前那一份，而不是"冻死"。 */
    public boolean frozen() {
        return state == LOST;
    }

    public boolean degraded() {
        return degraded;
    }

    public long lastChangeStep() {
        return lastChangeStep;
    }

    /** 当前已有多少步没有新 physSeq（诊断用）。 */
    public long idleSteps(long step) {
        return lastSeq < 0L ? 0L : step - lastChangeStep;
    }

    public long transitions() {
        return transitions;
    }

    public long lostCount() {
        return lostCount;
    }

    public long recovered() {
        return recovered;
    }

    public String report() {
        return String.format(Locale.US,
                "watchdog state=%s degraded=%s lastChange=%d transitions=%d lost=%d recovered=%d",
                stateName(), degraded, lastChangeStep, transitions, lostCount, recovered);
    }
}
