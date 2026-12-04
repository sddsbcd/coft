package coft.sim;

/**
 * 长杆穿甲弹（APFSDS）：自锐效应下的长杆侵彻。
 *
 * 穿深 ≈ 杆长 × sqrt(ρ弹/ρ靶) × f(v)，f 随速度饱和——低速时穿深随速度涨得快，
 * 高速段趋于平台。这条式子没有"口径"这一项：长杆的威力来自杆本身，不是炮口。
 */
final class KeLongrodBehavior extends KineticBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.KE_LONGROD;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null || speedMps <= 0f) {
            return 0f;
        }
        double x = speedMps / Ballistics.LONGROD_VREF;
        float fv = (float) (1.0 - Math.exp(-x * x));
        return (float) (a.rodLength * 1000.0 * a.penCoeff
                * Math.sqrt(a.rodDensity / Ballistics.STEEL_DENSITY) * fv);
    }

    /** 长杆：在全口径系数上乘长杆修正（硬度悖论就是靠这一项体现的）。 */
    @Override
    public float materialFactor(AmmoSpec a, ArmorMaterial m) {
        return m == null ? 1f : m.keFull * m.longrodMul;
    }

    // ---- P4 爆反：长杆是挨爆反最狠的一档 ----

    /**
     * 等效增量 **0.45 × 药片当量**：Kontakt-5 级爆反对长杆的单项当量约 100~150 mm RHA，
     * 药片标称 250 mm 量级 → 0.45 上下。比全口径档高，因为细长杆在抛板面前"整根都在弹道附近"，
     * 抛板切进来的那一段杆体几乎全被干扰。
     */
    @Override
    protected float eraEquivMul() {
        return 0.45f;
    }

    /**
     * 偏转角 **0.04 °/mm**：250 mm 当量 → 约 10°。这是长杆的招牌特征——杆被推歪之后
     * 要么带着大入射角继续钻（等效厚度暴涨），要么在板后直接折断（速度掉一截），
     * 两条后果在本模型里分别由"角度"与"能量保留"兑现，不另编伤害倍率。
     */
    @Override
    protected float eraTurnMul() {
        return 0.04f;
    }

    /**
     * 速度保留 **0.88**：长杆被抛板横向拍了一下，轴向速度掉约一成——这是"被推歪 + 折断"
     * 合成后的等效损失（真实长杆折断时损失更集中在头部，不整体减速，这里用统一的轴向折扣表达）。
     */
    @Override
    protected float eraKeep() {
        return 0.88f;
    }
}
