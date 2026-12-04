package coft.sim;

/**
 * 装填与选弹：一门炮的"待发状态"。
 *
 * 现实约束三条，一条都不省：
 *   1. 膛内只能有一发 —— 击发后这发就没了，得重新装；
 *   2. 装填要时间 —— 每种弹各自的 reloadSec，装填中不能击发；
 *   3. 换弹种更慢 —— 膛里有别的弹要先退出来、再从弹位重新取，多花 ammoSwitchSec。
 *
 * 被打断的装填会把弹**还回弹药架**——这是现实做法（退弹入架），也让"反复切弹"不能凭空消弹。
 *
 * 本类不碰弹道、不碰伤害，只维护"能不能开火、开火后扣哪门子弹"，
 * 因此对确定性无影响（无随机、无浮点累积误差源）。
 */
public final class AmmoRack {

    public final RigSpec rig;
    /** 各弹种余弹，下标与 rig.ammo 对齐。 */
    private final int[] remaining;
    /** 当前选中的弹种下标。 */
    private int selected;
    /** 正在装填的弹种下标（-1 = 装填位空闲）。 */
    private int loading = -1;
    /** 装填剩余时间 s。 */
    private float timer;
    /** 本次装填总耗时 s（算进度用）。 */
    private float loadTotal;
    /** 膛内是否已有待发弹。 */
    private boolean chambered;

    public AmmoRack(RigSpec rig) {
        this.rig = rig;
        int n = Math.max(0, rig.ammoCount);
        this.remaining = new int[n];
        for (int i = 0; i < n; i++) {
            this.remaining[i] = Math.max(0, rig.ammo[i].count);
        }
        this.selected = 0;
        // 出场首发已在膛内（弹药架里扣掉那一发）
        if (n > 0 && remaining[0] > 0) {
            remaining[0]--;
            chambered = true;
        }
    }

    // ---- T6：火力 checkpoint（FireState 的私有字段直通口，只给同包调用） ----

    void captureFire(FireState s) {
        System.arraycopy(remaining, 0, s.remaining, 0, remaining.length);
        s.selected = selected;
        s.loading = loading;
        s.timer = timer;
        s.loadTotal = loadTotal;
        s.chambered = chambered;
    }

    void restoreFire(FireState s) {
        System.arraycopy(s.remaining, 0, remaining, 0, remaining.length);
        selected = s.selected;
        loading = s.loading;
        timer = s.timer;
        loadTotal = s.loadTotal;
        chambered = s.chambered;
    }

    // ---- 查询 ----

    /** 膛内是否有待发弹。 */
    public boolean chambered() {
        return chambered;
    }

    /** 当前选中的弹种下标。 */
    public int selectedIndex() {
        return selected;
    }

    /** 当前选中弹种。 */
    public AmmoSpec selected() {
        return rig.ammo[selected];
    }

    /** 某弹种余弹发数。 */
    public int remaining(int index) {
        if (index < 0 || index >= remaining.length) {
            return 0;
        }
        return remaining[index];
    }

    /** 装填进度 0..1（HUD 用；未在装填时为 0）。 */
    public float loadProgress() {
        if (loading < 0 || loadTotal <= 0f) {
            return 0f;
        }
        return 1f - timer / loadTotal;
    }

    /** 装填剩余时间 s。 */
    public float reloadRemaining() {
        return loading < 0 ? 0f : timer;
    }

    /** 能否开火。 */
    public boolean canFire() {
        return chambered;
    }

    /** 全部余弹合计（含膛内待发那一发与正在装填的那一发）。 */
    public int totalRemaining() {
        int n = chambered ? 1 : 0;
        if (loading >= 0) {
            n++;   // 装填中的那发已从架内取出，但还没打出去
        }
        for (int r : remaining) {
            n += r;
        }
        return n;
    }

    // ---- 操作 ----

    /**
     * 击发：清膛。下一 tick 的 step 会自动开始装填同弹种。
     * 返回 false 表示膛内无弹（空膛击发不产生任何副作用）。
     */
    public boolean fire() {
        if (!chambered) {
            return false;
        }
        chambered = false;
        return true;
    }

    /**
     * 选弹种（会自动开始装填）。返回 false 表示该弹种无弹可装。
     * 切弹种时若膛内有弹/正在装填，先退出并额外花 ammoSwitchSec。
     */
    public boolean select(int index) {
        if (index < 0 || index >= remaining.length) {
            return false;
        }
        if (index == selected && (chambered || loading == index)) {
            return true;
        }
        if (remaining[index] <= 0) {
            return false;
        }
        boolean hadRound = chambered || loading >= 0;
        if (chambered) {
            remaining[selected]++;   // 退弹入架
            chambered = false;
        }
        if (loading >= 0) {
            remaining[loading]++;    // 未装完的也还回
            loading = -1;
            timer = 0f;
        }
        selected = index;
        begin(index, hadRound ? rig.ammoSwitchSec : 0f);
        return true;
    }

    /** 推进一个固定步长。 */
    public void step(float dt) {
        if (dt <= 0f) {
            return;
        }
        if (loading >= 0) {
            timer -= dt;
            if (timer <= 0f) {
                timer = 0f;
                chambered = true;
                loading = -1;
            }
            return;
        }
        // 空膛则自动装填当前弹种（打光就不装）
        if (!chambered && remaining.length > 0 && remaining[selected] > 0) {
            begin(selected, 0f);
        }
    }

    private void begin(int index, float extraSec) {
        remaining[index]--;
        loading = index;
        loadTotal = rig.ammo[index].reloadSec + extraSec;
        timer = loadTotal;
    }

    /** 一行状态，供日志与自检。 */
    public String snapshot() {
        return String.format("弹种 %d(%s) 膛内 %s 装填 %s 余弹 %d 总余 %d",
                selected, selected().name, chambered ? "有" : "无",
                loading < 0 ? "-" : String.format("%.2fs(%.0f%%)", timer, loadProgress() * 100f),
                remaining(selected), totalRemaining());
    }
}
