package coft.sim;

/**
 * 跳弹：弹体没钻进装甲，而是被板面弹飞了。
 *
 * 这是"现实参数"里最容易被忽略、却最影响手感的一环。没有它，大倾角装甲就只是
 * "等效厚度变厚的普通装甲"，打上去只有"穿/不穿"两种反馈；有了它，才会出现
 * 现实里那句"角度太大，弹飞了"——**哪怕这发的穿深本来够**。
 *
 * 机理与边界（都是现实里能站住的）：
 *
 *   1. 只有动能弹会跳弹。AP / APCR / APDS 是一整块弹体去挤装甲，入射角过大时
 *      弹体会沿板面滑走；HEAT 是金属射流、HE 是爆轰，不存在"弹体滑走"这回事，
 *      所以不吃跳弹判定（它们在大倾角下的问题表现为等效厚度/引信，另算）。
 *
 *      **碎甲弹（HESH）同样不跳弹**：它的弹体是薄壳塑性炸药，撞上板面就压扁贴住，
 *      连滑走的"刚性弹体"都不存在——这也是它"对倾角钝感"的另一面。它在大倾角下
 *      的削弱走 {@link Spall} 的钝感 cos，不走这里。
 *
 *   2. 判定用**转正修正后的入射角**，与 {@link Ballistics#equivalentThicknessMm}
 *      同一口径：被帽弹的转正会先把入射角减小几度，跳弹的门槛自然跟着提高——
 *      这就解释了为什么同样打 70° 斜面，被帽弹比光板弹更容易咬住。
 *
 *   3. 临界角由**板**给（{@link ArmorPlateSpec#ricochetDeg}），不是全局常数：
 *      薄板（t/d 小）更容易被硬钻穿而不是弹飞，厚板在同样角度下更容易弹飞。
 *
 *   4. 弹飞之后沿板面滑走：方向取关于板面的**镜面反射**（法线分量反号），
 *      速度保留大部分动能——掠射（贴着板面擦过）几乎不损失，刚好压在临界角上
 *      损失最大。这个损失比例是工程标定值，不是从资料上抄来的数字，标在下面。
 */
public final class Ricochet {

    /** 默认跳弹临界角 deg（与法线夹角）——靶场经验里 70° 一档。 */
    public static final float DEFAULT_CRIT_DEG = 70f;

    /**
     * 跳弹后保留的动能比例：刚好压在临界角时损失最大。
     * 工程标定值（现实定性：掠射几乎不损失、临界附近损失可观）。
     */
    public static final float KEEP_AT_CRIT = 0.55f;

    /** 完全掠射（90°）时的动能保留比例。 */
    public static final float KEEP_AT_GRAZE = 0.92f;

    private Ricochet() {
    }

    /**
     * 是不是靠弹体动能破甲的弹种（只有这类会跳弹）。
     *
     * 判定口径挂在 {@link AmmoBehavior#isKinetic} 上——三类动能弹共用一个
     * {@link KineticBehavior} 基类的默认实现，这里不再逐个点名弹种。
     */
    public static boolean isKinetic(AmmoSpec a) {
        if (a == null || a.kind == null) {
            return false;
        }
        return AmmoBehaviors.of(a.kind).isKinetic(a);
    }

    /**
     * 转正修正后的入射角 deg（≥ 0）。
     *
     * 与等效厚度、跳弹判定共用同一口径，避免出现"厚度按转正后算、跳弹按转正前算"
     * 这种自相矛盾。
     */
    public static float effectiveAngleDeg(AmmoSpec a, float angleFromNormalDeg) {
        return effectiveAngleDeg(a, angleFromNormalDeg, false);
    }

    /**
     * 同上，外加一个"归正角是不是已经由几何转正兑现过"的开关（逐层真转正走这条）。
     *
     * {@code turnAppliedGeometrically = true}：传进来的角度是弹体被逐层拧过之后的
     * **真实**入射角，{@link AmmoSpec#normalGainDeg} 已经在几何上花掉了，这里不能再减一遍——
     * "白送归正角"与"真转正"是同一个物理效应的两种写法，叠在一起就是双计。
     */
    public static float effectiveAngleDeg(AmmoSpec a, float angleFromNormalDeg,
                                          boolean turnAppliedGeometrically) {
        if (turnAppliedGeometrically) {
            return Math.max(0f, angleFromNormalDeg);
        }
        float gain = a == null ? 0f : a.normalGainDeg;
        float e = angleFromNormalDeg - gain;
        return e < 0f ? 0f : e;
    }

    /** 会不会被弹飞。非动能弹恒 false。 */
    public static boolean rollsOff(ArmorPlateSpec p, AmmoSpec a, float angleFromNormalDeg) {
        return rollsOff(p, a, angleFromNormalDeg, false);
    }

    /** 会不会被弹飞（可声明归正角已在几何上兑现，见上面的重载）。 */
    public static boolean rollsOff(ArmorPlateSpec p, AmmoSpec a, float angleFromNormalDeg,
                                   boolean turnAppliedGeometrically) {
        if (p == null || !isKinetic(a)) {
            return false;
        }
        return effectiveAngleDeg(a, angleFromNormalDeg, turnAppliedGeometrically)
                >= p.ricochetDeg;
    }

    /**
     * 跳弹后的速度 m/s。
     *
     * critDeg 是这块板的临界角；入射角越接近 90°（掠射），保留越多。
     */
    public static float speedAfter(AmmoSpec a, float speedMps, float angleFromNormalDeg,
                                   float critDeg) {
        return speedAfter(a, speedMps, angleFromNormalDeg, critDeg, false);
    }

    /** 同上，可声明归正角已在几何上兑现（判定与后果必须同一个口径）。 */
    public static float speedAfter(AmmoSpec a, float speedMps, float angleFromNormalDeg,
                                   float critDeg, boolean turnAppliedGeometrically) {
        float eff = effectiveAngleDeg(a, angleFromNormalDeg, turnAppliedGeometrically);
        float span = 90f - critDeg;
        if (span < 1f) {
            span = 1f;
        }
        float f = (eff - critDeg) / span;
        if (f < 0f) {
            f = 0f;
        } else if (f > 1f) {
            f = 1f;
        }
        float keep = KEEP_AT_CRIT + (KEEP_AT_GRAZE - KEEP_AT_CRIT) * f;
        return speedMps * keep;
    }

    /**
     * 跳弹后的方向：关于板面镜面反射，写入并归一化 dir[0..2]。
     *
     * n 为板面单位法线。反射后弹体朝离开板面的一侧飞，正是现实里"擦着装甲弹上天"。
     */
    public static void deflect(float[] dir, float[] n) {
        float d = dir[0] * n[0] + dir[1] * n[1] + dir[2] * n[2];
        dir[0] -= 2f * d * n[0];
        dir[1] -= 2f * d * n[1];
        dir[2] -= 2f * d * n[2];
        float len = (float) Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        if (len > 1e-6f) {
            dir[0] /= len;
            dir[1] /= len;
            dir[2] /= len;
        }
    }
}
