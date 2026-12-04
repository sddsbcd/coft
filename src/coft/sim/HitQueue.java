package coft.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 命中清算队列：把"命中那一帧算不完的账"按帧预算摊开，同时把顺序钉死。
 *
 * 三条硬约束（用户拍板，不许打折）：
 *   1. **同车严格串行** —— 同一辆车的票在队列里必须相邻且按命中先后排列，
 *      一张结完才轮到下一张。原因：车内损伤是有状态的（先打断履带再打穿侧甲，
 *      与反过来的结果不同），交错清算会篡改因果。
 *   2. **严格按命中顺序落账** —— 同车的票按 {@code seq} 单调递增落账；
 *      每车记录 {@code lastAppliedSeq}，乱序即记违规（自检可断言，供回归守住）。
 *   3. **延迟有上限** —— 排队时间**只用于强制截止，不参与物理**：一张票若排队
 *      超过 {@link #MAX_DEFER_STEPS} 个仿真步，本帧无条件一次结完（结果与逐步
 *      结算逐位相同，只是完成得更早）。这样"晚死不到一秒"不会变成"晚了半秒还没死"。
 *      排队时间用仿真步计数，绝不混墙钟。
 *
 * 预算单位是**量子**：一层装甲 或 一个部件。于是单帧成本有上界，
 * 30 台车同屏互射也不会把一帧塞爆。
 *
 * 纯逻辑：不碰时钟（{@code nowStep} 由调用方从 {@link SimClock#ticks()} 传入）、
 * 不碰随机、不碰 IO，回放可复现。
 */
public final class HitQueue {

    /** 单帧默认推进的量子数（够一秒内结完约 2 发完整命中的车内账）。 */
    public static final int DEFAULT_BUDGET_QUANTA = 12;
    /** 排队延迟封顶（仿真步，60Hz 下 18 步 = 0.3 s）。 */
    public static final int MAX_DEFER_STEPS = 18;

    private final ArrayList<HitTicket> q = new ArrayList<HitTicket>();
    private final HashMap<String, Long> lastAppliedSeq = new HashMap<String, Long>();
    private final ArrayList<String> ledger = new ArrayList<String>();

    private long seqGen;
    private int violations;
    private int maxPending;

    /**
     * 提交一次命中：建票 → **当帧结出首板**（HUD 即时反馈）→ 按同车相邻规则入队。
     *
     * 首板那一步只解装甲、不落车内账（车内账留给后续量子），所以"落账顺序 =
     * 出队顺序"这条不变量始终成立。
     */
    public HitTicket submit(String targetKey, DamageModel damage, AmmoSpec ammo,
                            float entrySpeedMps, float px, float py, float pz,
                            float dx, float dy, float dz, long nowStep) {
        HitTicket t = new HitTicket(++seqGen, targetKey, damage, ammo,
                entrySpeedMps, px, py, pz, dx, dy, dz, nowStep);
        t.stepQuantum();   // 命中帧：首板结论当场出，不等下一帧
        insertByCar(t);
        return t;
    }

    /**
     * 延迟建票：命中帧**不**推首量子（调用方已用便宜公式出了粗判），
     * 逐层推进全部留给 {@link #pump}。命中帧因此不付装甲几何/分层解算的钱。
     */
    public HitTicket submitDeferred(String targetKey, DamageModel damage, AmmoSpec ammo,
                                    float entrySpeedMps, float px, float py, float pz,
                                    float dx, float dy, float dz, long nowStep) {
        return submitDeferred(targetKey, damage, ammo, entrySpeedMps, px, py, pz,
                dx, dy, dz, nowStep, 0f, 0f, 0f);
    }

    public HitTicket submitDeferred(String targetKey, DamageModel damage, AmmoSpec ammo,
                                    float entrySpeedMps, float px, float py, float pz,
                                    float dx, float dy, float dz, long nowStep,
                                    float turretYawDeg, float pivotX, float pivotZ) {
        HitTicket t = new HitTicket(++seqGen, targetKey, damage, ammo,
                entrySpeedMps, px, py, pz, dx, dy, dz, nowStep,
                turretYawDeg, pivotX, pivotZ);
        insertByCar(t);
        return t;
    }

    /**
     * 按预算推进清算。
     *
     * @param nowStep       当前仿真步（{@link SimClock#ticks()}）
     * @param budgetQuanta  本帧最多推进几个量子；≤0 时只处理"超期票"
     * @return 本帧实际推进的量子数（超期强制结完的部分也计入，便于观测长尾）
     */
    public int pump(long nowStep, int budgetQuanta) {
        int used = 0;
        while (!q.isEmpty()) {
            HitTicket t = q.get(0);
            boolean overdue = (nowStep - t.enqueuedStep()) >= MAX_DEFER_STEPS;
            if (overdue) {
                // 超期：不占预算，一次结完。结果与逐步结算逐位相同——排队时间
                // 只买"完成得更早"，绝不改物理。
                used += t.runToEnd();
            } else {
                if (used >= budgetQuanta) {
                    break;
                }
                t.stepQuantum();
                used++;
            }
            if (t.finished()) {
                q.remove(0);
                noteApplied(t);
            }
        }
        if (q.size() > maxPending) {
            maxPending = q.size();
        }
        return used;
    }

    /** 按默认预算推进。 */
    public int pump(long nowStep) {
        return pump(nowStep, DEFAULT_BUDGET_QUANTA);
    }

    /** 队列是否空闲。 */
    public boolean idle() {
        return q.isEmpty();
    }

    /** 待结清的票数。 */
    public int pending() {
        return q.size();
    }

    /** 历史上的最大积压票数（观测量，不参与物理）。 */
    public int maxPending() {
        return maxPending;
    }

    /** 落账乱序违规次数；健康值恒为 0。 */
    public int violations() {
        return violations;
    }

    /** 落账流水（按落账先后，供自检与调试；返回只读副本）。 */
    public List<String> ledger() {
        return Collections.unmodifiableList(ledger);
    }

    /** 队列快照（"票号@车" 逗号相连），供自检核对"同车相邻"。 */
    public String trace() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < q.size(); i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append(q.get(i).seq()).append('@').append(q.get(i).targetKey());
        }
        return b.toString();
    }

    /** 某车上一次落账的票号；从未落账返回 -1。 */
    public long lastAppliedSeqOf(String targetKey) {
        Long v = lastAppliedSeq.get(targetKey);
        return v == null ? -1L : v.longValue();
    }

    public void clear() {
        q.clear();
        lastAppliedSeq.clear();
        ledger.clear();
        seqGen = 0L;
        violations = 0;
        maxPending = 0;
    }

    // ---- checkpoint 快照（T6：跨检查点回滚不得丢命中账） ----

    /**
     * 队列的裸值快照：票的终态 + 进度（quanta）全在里面。
     * 恢复 = 拿终态重建 + 确定性快进（{@link HitTicket#skipQuanta}），
     * 与"现场停在第 n 个量子"逐位一致。
     */
    public static final class QueueSnap {
        final long seqGen;
        final int violations;
        final int maxPending;
        final HashMap<String, Long> appliedSeq;
        final ArrayList<String> ledger;
        final ArrayList<long[]> seqs = new ArrayList<long[]>();
        final ArrayList<String> keys = new ArrayList<String>();
        final ArrayList<DamageModel> damages = new ArrayList<DamageModel>();
        final ArrayList<FireState> fireStates = new ArrayList<FireState>();
        final ArrayList<AmmoSpec> ammos = new ArrayList<AmmoSpec>();
        final ArrayList<float[]> floats = new ArrayList<float[]>();
        final ArrayList<Integer> quantas = new ArrayList<Integer>();

        QueueSnap(long seqGen, int violations, int maxPending,
                  HashMap<String, Long> appliedSeq, ArrayList<String> ledger) {
            this.seqGen = seqGen;
            this.violations = violations;
            this.maxPending = maxPending;
            this.appliedSeq = appliedSeq;
            this.ledger = ledger;
        }
    }

    /** 冻结整队（不推进任何量子；checkpoint 用）。 */
    public QueueSnap snapshot() {
        QueueSnap s = new QueueSnap(seqGen, violations, maxPending,
                new HashMap<String, Long>(lastAppliedSeq), new ArrayList<String>(ledger));
        for (int i = 0; i < q.size(); i++) {
            HitTicket t = q.get(i);
            s.seqs.add(new long[] {t.seq(), t.enqueuedStep()});
            s.keys.add(t.targetKey());
            s.damages.add(t.damage());
            FireState fs = new FireState();
            t.damage().captureFire(fs);
            s.fireStates.add(fs);
            s.ammos.add(t.ammo());
            s.floats.add(new float[] {
                    t.entrySpeedMps(), t.px(), t.py(), t.pz(),
                    t.ux(), t.uy(), t.uz(), t.quanta()});
            s.quantas.add(Integer.valueOf(t.quanta()));
        }
        return s;
    }

    /**
     * 从快照整队重建。调用前应 {@link #clear()}（或直接以重建结果覆盖全部可变状态）。
     * 票序、票号、同车串行、已落账流水、已落账序号全部逐位还原。
     */
    public void restore(QueueSnap s) {
        q.clear();
        lastAppliedSeq.clear();
        ledger.clear();
        seqGen = s.seqGen;
        violations = s.violations;
        maxPending = s.maxPending;
        lastAppliedSeq.putAll(s.appliedSeq);
        ledger.addAll(s.ledger);
        for (int i = 0; i < s.seqs.size(); i++) {
            long[] st = s.seqs.get(i);
            float[] f = s.floats.get(i);
            DamageModel dm = s.damages.get(i);
            dm.restoreFire(s.fireStates.get(i));   // 损伤模型回滚到截断点
            HitTicket t = new HitTicket(st[0], s.keys.get(i), dm,
                    s.ammos.get(i), f[0], f[1], f[2], f[3], f[4], f[5], f[6], st[1]);
            dm.silentRun(new Runnable() {          // 快进只推进状态，不再重复落账
                @Override
                public void run() {
                    t.skipQuanta((int) f[7]);
                }
            });
            q.add(t);
        }
    }

    /**
     * P6 持久化恢复入口（镜像 {@link #restore(QueueSnap)}，但输入是 SaveBlob 解码出的
     * 原始数据）：按 targetKey 反查损伤模型引用（调用方负责把车索引解析成 damages[i]），
     * 弹种按裸字段重建 AmmoSpec。恢复语义与 restore 完全一致（确定性快进不重复落账）。
     */
    public void restoreBlob(long seqGen, int violations, int maxPending,
                            HashMap<String, Long> appliedSeq, ArrayList<String> ledger,
                            long[][] seqs, String[] keys, DamageModel[] damages,
                            FireState[] fireStates, AmmoSpec[] ammos,
                            float[][] floats, int[] quantas) {
        q.clear();
        lastAppliedSeq.clear();
        this.ledger.clear();
        this.seqGen = seqGen;
        this.violations = violations;
        this.maxPending = maxPending;
        lastAppliedSeq.putAll(appliedSeq);
        this.ledger.addAll(ledger);
        for (int i = 0; i < seqs.length; i++) {
            long[] st = seqs[i];
            float[] f = floats[i];
            DamageModel dm = damages[i];
            dm.restoreFire(fireStates[i]);
            HitTicket t = new HitTicket(st[0], keys[i], dm, ammos[i],
                    f[0], f[1], f[2], f[3], f[4], f[5], f[6], st[1]);
            final int qq = quantas[i];
            dm.silentRun(new Runnable() {
                @Override
                public void run() {
                    t.skipQuanta(qq);
                }
            });
            q.add(t);
        }
    }

    /**
     * P6 持久化导出入口（与 {@link SaveBlob} 同包，能读 QueueSnap 内部字段）：
     * 把整队冻结成 SaveBlob 的裸数据（票终态 + 弹种裸字段 + 损伤快照 + 流水）。
     * encode 只读这些数组，导出后队列照常可用。
     */
    public void exportBlob(SaveBlob b) {
        QueueSnap s = snapshot();
        b.seqGen = s.seqGen;
        b.violations = s.violations;
        b.maxPending = s.maxPending;
        b.appliedKeys = new String[s.appliedSeq.size()];
        b.appliedVals = new long[s.appliedSeq.size()];
        int k = 0;
        for (Map.Entry<String, Long> e : s.appliedSeq.entrySet()) {
            b.appliedKeys[k] = e.getKey();
            b.appliedVals[k] = e.getValue().longValue();
            k++;
        }
        b.ledger = s.ledger.toArray(new String[s.ledger.size()]);
        b.tickets = new SaveBlob.TicketBlob[s.seqs.size()];
        for (int i = 0; i < s.seqs.size(); i++) {
            SaveBlob.TicketBlob t = new SaveBlob.TicketBlob();
            long[] st = s.seqs.get(i);
            t.seq = st[0];
            t.enqueuedStep = st[1];
            t.targetKey = s.keys.get(i);
            t.damageState = s.fireStates.get(i);
            AmmoSpec a = s.ammos.get(i);
            t.ammoName = a.name;
            t.ammoKind = a.kind.ordinal();
            t.ammoSpeed = a.speed;
            t.ammoMass = a.mass;
            t.ammoCaliber = a.caliber;
            t.ammoDragCd = a.dragCd;
            t.ammoPenCoeff = a.penCoeff;
            t.ammoNormalGainDeg = a.normalGainDeg;
            t.ammoReloadSec = a.reloadSec;
            t.ammoCount = a.count;
            t.ammoRodLength = a.rodLength;
            t.ammoRodDiameter = a.rodDiameter;
            t.ammoRodDensity = a.rodDensity;
            t.ammoHeFillerKg = a.heFillerKg;
            t.floats = s.floats.get(i);
            b.tickets[i] = t;
        }
    }

    // ---- 内部 ----

    /** 同车相邻：插到该车最后一张票之后；不同车按提交先后追加在队尾。 */
    private void insertByCar(HitTicket t) {
        int at = -1;
        for (int i = 0; i < q.size(); i++) {
            if (q.get(i).targetKey().equals(t.targetKey())) {
                at = i;
            }
        }
        if (at < 0) {
            q.add(t);
        } else {
            q.add(at + 1, t);
        }
    }

    /** 出队落账：记流水，并校验同车票号严格递增。 */
    private void noteApplied(HitTicket t) {
        long prev = lastAppliedSeqOf(t.targetKey());
        if (prev >= 0 && t.seq() <= prev) {
            violations++;
        }
        lastAppliedSeq.put(t.targetKey(), Long.valueOf(t.seq()));
        ledger.add(t.seq() + "\t" + t.targetKey() + "\t" + t.verdict()
                + "\tquanta=" + t.quanta());
    }
}
