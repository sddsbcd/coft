package coft.sim;

/**
 * 动能弹的公共骨架：三类动能弹（全口径 / 次口径 / 长杆）只有**穿深公式**不同，
 * 其余行为一致——都靠弹体挤装甲、都会被弹飞、都会逐层往下钻、都不吃空气间隔。
 *
 * 于是公共部分只写在这里一处：倾角按"先转正、再走 cos 律"处理
 * （转正角是钝头被帽弹的现实行为，数值在 {@link AmmoSpec#normalGainDeg}）；
 * 材料系数各子类按自己取（次口径 / 长杆在 keFull 上另有修正系数）。
 */
abstract class KineticBehavior extends AmmoBehavior {

    @Override
    public final boolean isKinetic(AmmoSpec a) {
        return true;
    }

    @Override
    public final float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m,
                                             float armorMm, float angleFromNormalDeg) {
        return equivalentThicknessMm(a, m, armorMm, angleFromNormalDeg, false);
    }

    /**
     * 老口径（{@code turnAppliedGeometrically = false}）：角度先减一次本弹种的归正能力，
     * 再走 cos 律——这是"同一层内的瞬时归正"的白送写法。
     *
     * 真转正口径（{@code true}，P2）：入射角是弹体被逐层拧过的真实角度，
     * 归正能力已经花在几何转向上了（{@link AmmoBehavior#turnStep}），这里**不再减**，
     * 直接走 cos 律。两条口径不会叠：开真转正时，等效厚度用的就是真实角度。
     * 副作用是"打第一层时不再白拿那几度"——现实里钝头被帽弹的转正确实发生在
     * 穿甲过程中（层内平均），P3 做层内剖面时再补 Δ/2 的层内折让。
     */
    @Override
    public final float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m, float armorMm,
                                             float angleFromNormalDeg,
                                             boolean turnAppliedGeometrically) {
        if (a == null) {
            return armorMm;   // 没有弹就没有转正角：与旧实现的 null 分支同口径
        }
        float eff = Math.max(0f, angleFromNormalDeg);
        if (!turnAppliedGeometrically) {
            eff = Math.max(0f, eff - a.normalGainDeg);
        }
        return cosLawMm(armorMm, eff);
    }

    /** 动能弹的坑：钻进装甲，窄深孔 + 卷边翻唇。 */
    @Override
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.NARROW_DEEP;
    }

    /**
     * 动能弹的转正预算 = 本弹种的归正能力（{@link AmmoSpec#normalGainDeg}）。
     *
     * 全口径 75 mm 弹 5°、硬芯 2°、长杆 0°——长杆弹在这里自然地"不转"
     * （现实如此：细长杆穿甲靠自锐，不像钝头被帽弹会被斜板掰向法线）。
     */
    @Override
    public final float turnBudgetDeg(AmmoSpec a) {
        if (a == null) {
            return 0f;
        }
        return Math.max(0f, a.normalGainDeg);
    }

    /**
     * 单层能转多少度：能力 × 孔壁拖拽 × sin 入射角。
     *
     * sin 项是几何必然：正入射没有切向分量（转 0°），越斜切向分量越大。
     * 用 {@code min(90°)} 兜住脏输入（角度定义域 0~90°，超界的调用方是 bug，
     * 但不能让它算出 NaN 把整条弹道带崩）。
     */
    @Override
    public final float turnStep(AmmoSpec a, ArmorMaterial m, float armorMm,
                                float angleFromNormalDeg) {
        float budget = turnBudgetDeg(a);
        if (budget <= 0f || angleFromNormalDeg <= 0f || Float.isNaN(angleFromNormalDeg)) {
            return 0f;
        }
        float drag = m == null ? 1f : m.dragTurnFactor();
        double sin = Math.sin(Math.toRadians(Math.min(90f, angleFromNormalDeg)));
        return (float) (budget * drag * sin);
    }

    // ---- P4 爆反：动能弹都吃这一档，只有"吃多少"分档 ----

    /**
     * 动能弹都吃爆反的账（抛板切进弹道，动能弹无一例外）。
     *
     * <p>定成 final 是为了不让子类"忘了表态"——三档系数在下面三个方法里，
     * 默认档给的是**全口径 / 次口径**这一档，长杆单独覆写（现实里长杆挨爆反最狠：
     * 细长杆抗弯差、被推歪一点就折断，Kontakt-5 一代对 KE 的增益主要就来自这一档）。
     */
    @Override
    public final boolean eraAware(AmmoSpec a) {
        return true;
    }

    /**
     * 药片折算的等效增量 = 药片当量 × 本档系数。
     *
     * <p>全口径 / 次口径档取 **0.30**：现实里重型爆反（Kontakt-5 级）对普通动能弹的
     * 单项当量约 70~80 mm RHA，而药片自身标称当量在 250 mm 量级 → 0.3 上下；
     * 大直径弹体抗侧向冲量、本身穿深也不高，这个折扣是双向的。
     */
    @Override
    public float eraEquivAddMm(AmmoSpec a, float chargeMm) {
        return Math.max(0f, chargeMm) * eraEquivMul();
    }

    /**
     * 药片把弹体掰离法线的角度 = 药片当量 × 本档系数。
     *
     * <p>全口径 / 次口径档取 **0.025 °/mm**：250 mm 当量的药片 → 约 6°。厚弹体被推歪
     * 一点也还能接着钻，这档本来就比长杆轻。
     */
    @Override
    public float eraTurnDeg(AmmoSpec a, float chargeMm) {
        return Math.max(0f, chargeMm) * eraTurnMul();
    }

    /** 抛板带走动能后的保留系数（全口径 / 次口径：抛板对厚弹体的速度拖累有限）。 */
    @Override
    public float eraEnergyKeep(AmmoSpec a, float chargeMm) {
        return Math.max(0f, chargeMm) > 0f ? eraKeep() : 1f;
    }

    /** 本类弹的等效增量系数（× 药片当量）；长杆覆写。 */
    protected float eraEquivMul() {
        return 0.30f;
    }

    /** 本类弹的偏转角系数（deg/mm × 药片当量）；长杆覆写。 */
    protected float eraTurnMul() {
        return 0.025f;
    }

    /** 本类弹吃爆反后的速度保留系数；长杆覆写。 */
    protected float eraKeep() {
        return 0.90f;
    }

    /**
     * 材料系数必须由子类明说取哪一项——全口径取 keFull、次口径再乘 subcalMul、
     * 长杆乘 longrodMul。设成抽象是为了"加一类动能弹必须表态"，不许默默继承 1.0。
     */
    @Override
    public abstract float materialFactor(AmmoSpec a, ArmorMaterial m);
}
