package coft.sim;

/**
 * 锥形装药破甲弹（HEAT）：金属射流，穿深与着速基本无关。
 *
 * 三条与动能弹完全不同的规矩，全写在这个类里：
 *   1. 穿深 ≈ penCoeff × 1.2 × 口径——静止也有穿深，不因 v=0 归零；
 *   2. 倾角效应**半角近似**：射流不像弹体那样被板面弹飞，70° 斜面对它只是"路变长一点"；
 *   3. 吃空气间隔：射流穿过间隙会被拉伸离散，间隙装甲正是靠这条挡破甲弹。
 */
final class HeatBehavior extends AmmoBehavior {

    @Override
    public AmmoKind kind() {
        return AmmoKind.HEAT;
    }

    @Override
    public float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null) {
            return 0f;
        }
        return a.penCoeff * Ballistics.HEAT_CALIBER_FACTOR * a.caliber;
    }

    @Override
    public float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m,
                                       float armorMm, float angleFromNormalDeg) {
        if (a == null) {
            return armorMm;
        }
        return cosLawMm(armorMm, Math.max(0f, angleFromNormalDeg) * 0.5f);
    }

    @Override
    public boolean isKinetic(AmmoSpec a) {
        return false;
    }

    /**
     * 破甲弹吃爆反：金属射流的招牌克星就是它（P4）。
     *
     * <p>现实里 80 年代的爆炸反应装甲就是先为对付破甲弹长出来的——射流是一根
     * 又细又长的连续金属流，迎弹面药片爆轰甩出的抛板横向切进来，**把射流切成一串
     * 断续的短段**，段与段之间的间隙让后续射流无法连续穿孔，等效上就是"多穿一截钢"。
     * 这跟长杆那种"被推歪 + 折断"是两回事：射流本身没有抗弯能力，也谈不上被偏转。
     */
    @Override
    public boolean eraAware(AmmoSpec a) {
        return true;
    }

    /**
     * 射流被切散的等效增量 = **1.0 × 药片当量**（不打折）。
     *
     * <p>理由：药片自身标注的"抛板当量"本来就基本是按它对破甲弹的效能标的
     * （Kontakt-5 级对 HEAT 单项当量约 250~300 mm RHA，与砖体标称当量同量级）；
     * 对长杆才要打折（0.45），对射流不必——**这就是"同一块药片，对不同机理两本账"**。
     * 没有额外伤害倍率、没有串联战斗部的特殊分支：串联本来就是"多穿一层药片"，
     * 而这里每一片药只爆一次，天然就是串联效应。
     */
    @Override
    public float eraEquivAddMm(AmmoSpec a, float chargeMm) {
        return Math.max(0f, chargeMm);
    }

    @Override
    public float gapAttenuation(AmmoSpec a, float gapMm) {
        if (a == null || gapMm <= 0f) {
            return 1f;
        }
        float g = gapMm / Ballistics.GAP_FULL_MM;
        if (g > 1f) {
            g = 1f;
        }
        return 1f - Ballistics.GAP_MAX_LOSS * g;
    }

    @Override
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.FUNNEL;
    }

    /** 破甲弹：材料系数取它对化学能弹（金属射流）的那一档——陶瓷在这项上极狠。 */
    @Override
    public float materialFactor(AmmoSpec a, ArmorMaterial m) {
        return m == null ? 1f : m.heatFactor;
    }
}
