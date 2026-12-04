package coft.sim;

/**
 * 一张命中票：一次命中被"冻结"之后的全部清算任务。
 *
 * 命中帧只做三件事：
 *   1. **定位**：几何求出弹道打在哪块板上（{@link ArmorWalk} 构造时排层序，纯求交）；
 *   2. **即时结论**：把首板结出来（穿 / 未穿 / 跳弹），HUD 当帧就有反馈；
 *   3. **冻结入队**：命中点与弹道方向就此钉死，之后不重新预测、不随目标移动修正。
 *
 * 为什么不做落点预测：同一块板上横向挪半米，板后内构天差地别（梅卡瓦正面左挪打
 * 动力舱、右挪打驾驶员），预测在结论层没有价值，反而多算一遍。冻结命中点、按真实
 * 命中逐层落账，既准又省。
 *
 * 清算粒度 = **一层装甲 或 一个部件**：
 *   - 解一层板；若该层击穿，用该层后效能量建一笔车内账（{@link DamageModel.InteriorWalk}）；
 *   - 下一量子起逐部件落账，落完再回到下一层板；
 *   - 整车清算完 → DONE。
 *
 * 本类只保证"自己这张票内部"的顺序（层的先后、层内部件的先后）与一次性算完逐位一致；
 * 跨票的落账顺序（FIFO + 同车串行 + 延迟封顶）由 {@link HitQueue} 负责。
 *
 * 纯逻辑：不碰时钟、不碰随机、不碰 IO，回放可复现。
 */
public final class HitTicket {

    /** 清算阶段。 */
    public enum Stage {
        /** 逐层过板。 */
        ARMOR,
        /** 某层击穿，正在把车内后效逐部件落账。 */
        INTERIOR,
        /** 清算完毕。 */
        DONE
    }

    private final long seq;
    private final String targetKey;
    private final DamageModel damage;
    private final AmmoSpec ammo;
    private final float entrySpeedMps;
    private final float px;
    private final float py;
    private final float pz;
    private final float ux;
    private final float uy;
    private final float uz;
    /**
     * 逐层推进器：**懒建**——命中帧只做粗判（便宜公式，见 {@link ArmorHit#resolve}），
     * 真正的逐层几何/解算留给清算队列的第一量子，不占命中帧。
     */
    private ArmorWalk armor;
    private final long enqueuedStep;
    private final float turretYawDeg;
    private final float pivotX;
    private final float pivotZ;

    private DamageModel.InteriorWalk interior;
    private Stage stage = Stage.ARMOR;
    private int quanta;

    /**
     * 建票（不推进）。
     *
     * @param seq          入队序号（落账顺序的凭据，由 {@link HitQueue} 发）
     * @param targetKey    车标识（同车串行的分组键）
     * @param damage       这辆车的损伤模型（落账对象）
     * @param entrySpeedMps 命中时的着速 m/s
     * @param px,py,pz     命中点（车体局部系）
     * @param dx,dy,dz     弹道方向（会被归一化）
     * @param enqueuedStep 入队时的仿真步（只用于排队延迟封顶，不参与物理）
     */
    public HitTicket(long seq, String targetKey, DamageModel damage, AmmoSpec ammo,
                     float entrySpeedMps, float px, float py, float pz,
                     float dx, float dy, float dz, long enqueuedStep) {
        this(seq, targetKey, damage, ammo, entrySpeedMps, px, py, pz, dx, dy, dz,
                enqueuedStep, 0f, 0f, 0f);
    }

    public HitTicket(long seq, String targetKey, DamageModel damage, AmmoSpec ammo,
                     float entrySpeedMps, float px, float py, float pz,
                     float dx, float dy, float dz, long enqueuedStep,
                     float turretYawDeg, float pivotX, float pivotZ) {
        if (damage == null) {
            throw new IllegalArgumentException("damage 为 null：命中票必须有落账对象");
        }
        this.seq = seq;
        this.targetKey = targetKey == null ? "?" : targetKey;
        this.damage = damage;
        this.ammo = ammo == null ? damage.rig.defaultAmmo() : ammo;
        this.entrySpeedMps = entrySpeedMps;
        this.px = px;
        this.py = py;
        this.pz = pz;
        this.enqueuedStep = enqueuedStep;
        this.turretYawDeg = turretYawDeg;
        this.pivotX = pivotX;
        this.pivotZ = pivotZ;
        // 只归一化方向：逐层推进器随后第一量子才建（命中帧不做重活）。
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6f) {
            this.ux = dx / len;
            this.uy = dy / len;
            this.uz = dz / len;
        } else {
            this.ux = 0f;
            this.uy = -1f;
            this.uz = 0f;
        }
    }

    /** 首量子时补建逐层推进器；命中帧不付这笔钱。 */
    private ArmorWalk armor() {
        if (armor == null) {
            armor = new ArmorWalk(damage.rig, ammo, entrySpeedMps, px, py, pz, ux, uy, uz,
                    turretYawDeg, pivotX, pivotZ);
        }
        return armor;
    }

    /**
     * 推进一个量子（一层装甲 或 一个部件），返回"之后是否还没结完"。
     *
     * 量子划分就是成本上界：任何一帧里，队列推进的量子数不超过预算。
     */
    public boolean stepQuantum() {
        if (stage == Stage.DONE) {
            return false;
        }
        if (stage == Stage.ARMOR) {
            ArmorWalk a = armor();
            if (a.finished()) {
                a.flushCraters();   // 清算帧：这一发啃出的坑到此才落进坑场
                stage = Stage.DONE;
                return false;
            }
            a.stepOne();
            quanta++;
            ArmorPenetration.Layer l = a.lastLayer();
            if (l != null && l.hit != null && l.hit.penetrated && l.hit.residualEnergyMJ > 0f) {
                // 这一层被打穿了：车内有账要记，交给后续量子逐个部件落
                interior = damage.beginHit(px + ux * l.enterM, py + uy * l.enterM,
                        pz + uz * l.enterM, l.hit, turretYawDeg, pivotX, pivotZ);
                stage = Stage.INTERIOR;
            } else if (a.finished()) {
                a.flushCraters();   // 清算帧：装甲账到头就落坑
                stage = Stage.DONE;
            }
            return stage != Stage.DONE;
        }

        // INTERIOR：车内账逐个部件落
        boolean more = interior.stepOne();
        quanta++;
        if (!more) {
            interior = null;
            if (armor.finished()) {
                armor.flushDamages();   // 清算帧：车内账落完、装甲也到头，痕迹才落账
                stage = Stage.DONE;
            } else {
                stage = Stage.ARMOR;
            }
        }
        return stage != Stage.DONE;
    }

    /** 一路结到底，返回用了几个量子（供预算打点与自检统计）。 */
    public int runToEnd() {
        int n = 0;
        while (stepQuantum()) {
            n++;
        }
        return n;
    }

    /**
     * 跳过 n 个量子（checkpoint 重建用）：步进是纯函数的，从头快进 n 步
     * 与"现场停在第 n 步"逐位一致——恢复一张票 = 拿终态重建 + 确定性快进。
     * 调用方必须保证 n == 原票已消耗的量子数，否则会重建出别的进度。
     */
    public void skipQuanta(int n) {
        for (int i = 0; i < n; i++) {
            stepQuantum();
        }
    }

    // ---- 即时结论（命中帧就能出，不依赖后续量子） ----

    /** 首板是否被打穿（HUD 当帧用）。 */
    public boolean firstPlatePenetrated() {
        if (armor == null) {
            return false;
        }
        ArmorPenetration.Layer f = armor.firstLayer();
        return f != null && !f.ricochet && f.hit != null && f.hit.penetrated;
    }

    /** 首板是否把弹弹飞。 */
    public boolean firstPlateRicochet() {
        if (armor == null) {
            return false;
        }
        ArmorPenetration.Layer f = armor.firstLayer();
        return f != null && f.ricochet;
    }

    /** 首板结果那一层（命中帧的即时反馈来源）。 */
    public ArmorPenetration.Layer firstLayer() {
        return armor == null ? null : armor.firstLayer();
    }

    /** 即时一行结论：只讲首板（"打没打进去"），车内的账随后落。 */
    public String immediateVerdict() {
        if (armor == null) {
            return "分析中";
        }
        ArmorPenetration.Layer f = armor.firstLayer();
        if (f == null) {
            return "未命中";
        }
        if (f.ricochet) {
            return "跳弹（" + f.plate.label() + "）";
        }
        if (!f.hit.penetrated) {
            return "未穿透（" + f.plate.label() + "）";
        }
        return "击穿（" + f.plate.label() + "）";
    }

    // ---- 结完之后的结论 ----

    /** 整票结论；未结完时是"到目前为止"。 */
    public String verdict() {
        if (armor == null) {
            return "分析中";
        }
        ArmorPenetration.Layer f = armor.firstLayer();
        if (f == null) {
            return "未命中";
        }
        if (f.ricochet) {
            return "跳弹";
        }
        if (!f.hit.penetrated) {
            return "未穿透";
        }
        if (armor.throughAndThrough()) {
            return "贯穿";
        }
        if (armor.truncated()) {
            return "击穿（层数截断）";
        }
        return "击穿，弹停在车内";
    }

    // ---- 只读视图 ----

    public long seq() {
        return seq;
    }

    public String targetKey() {
        return targetKey;
    }

    /** 落账对象（重建票用；同车串行分组键 = targetKey）。 */
    public DamageModel damage() {
        return damage;
    }

    /** 弹种（重建票用；null 时票内会用默认弹）。 */
    public AmmoSpec ammo() {
        return ammo;
    }

    /** 着速 m/s（重建票用）。 */
    public float entrySpeedMps() {
        return entrySpeedMps;
    }

    /** 命中点（车体局部系，重建票用）。 */
    public float px() {
        return px;
    }

    public float py() {
        return py;
    }

    public float pz() {
        return pz;
    }

    /** 弹道方向（已归一化，重建票用）。 */
    public float ux() {
        return ux;
    }

    public float uy() {
        return uy;
    }

    public float uz() {
        return uz;
    }

    public Stage stage() {
        return stage;
    }

    public int quanta() {
        return quanta;
    }

    public long enqueuedStep() {
        return enqueuedStep;
    }

    public boolean finished() {
        return stage == Stage.DONE;
    }

    /** 逐层结果汇总（与一次性 {@link ArmorPenetration#resolve} 同形）。 */
    public ArmorPenetration armorResult() {
        return armor == null ? null : armor.toResult();
    }

    /** 逐层推进器本身（自检与调试用）；命中帧尚未建时返回 null。 */
    public ArmorWalk armorWalk() {
        return armor;
    }
}
