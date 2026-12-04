package coft.sim;

/**
 * 碎甲弹（HESH）的板背崩落：**未击穿 ≠ 车内无后效**。
 *
 * 现实里碎甲弹的弹头是薄壳 + 塑性炸药，命中时被压扁贴在板面上，引信延时到
 * 弹体形变完成才引爆。爆轰在装甲板里激起一道压缩应力波，传到板的自由背面
 * （也就是车内那一面）反射成拉伸波，把背面崩下一整块碟形金属——连同板后
 * 脱落的高速碎片一起打进车内。所以它的杀伤判据从来不是"穿没穿"：
 *
 *   1. **板厚 / 弹径比（T/D）**：这是主开关。
 *      - 板太薄（T/D ≪ 1）：应力波还没反射完弹体先把板捅穿了，或者崩落块太小，
 *        能量顺孔洞泄出去——崩落效率低；
 *      - 板太厚（T/D ≫ 1）：应力波被板自身吸收，背面达不到崩落所需的拉伸强度——
 *        效率同样低；
 *      - 中间（T/D ≈ 1）最高。所以对碎甲弹来说，**"加厚装甲"不是唯一解，
 *        "薄板 + 间隙"反而更有效**——这正是二战后期普遍加装间隙板的原因。
 *   2. **装药量**：崩落能量的源头是炸药，不是弹丸动能。所以碎甲弹的杀伤
 *      跟"着速"几乎无关（远距离照样能崩），跟口径/装药走。
 *   3. **材料**：越硬越脆的板崩得越凶（高硬度钢、铝合金、软钢），
 *      陶瓷与夹层结构反而崩不出整块——碎裂把应力波耗散在层内了。
 *   4. **倾角钝感**：应力波沿板法向走，路径就是板厚；斜板只是让爆轰产物
 *      更容易从接触点沿板面泄漏，削弱有限。这里用 0.6 倍角度的 cos 修正，
 *      比 HEAT 的 0.5 倍更敏感一点、比动能弹的 cos 律钝得多。
 *
 * 全部是确定性算式：没有随机、没有时钟、没有外部依赖，同一个输入逐位同结果，
 * 不破 {@code resolve ≡ runToEnd} 的回放一致性。
 */
public final class Spall {

    /** TNT 爆热 MJ/kg（工程常用值，作崩落能量的换算基准）。 */
    public static final float TNT_HEAT_MJ_PER_KG = 4.6f;

    /**
     * 爆轰能量耦合进"崩落块 + 车内碎片"的比例。
     *
     * 大部分爆轰产物从接触点沿板面泄走了，真正变成板背动能与碎片的是少数；
     * 取 0.20 是工程量级（可核对：75 mm 弹 1.1 kg 装药，T/D ≈ 1 时崩落后效
     * ≈ 1.0 MJ，与"未击穿照样重创车内"的实战结论同量级）。
     */
    public static final float COUPLING = 0.20f;

    /** 崩落效率最高的板厚 / 弹径比（现实约在 1 附近）。 */
    public static final float TD_OPTIMAL = 1.0f;

    /** T/D 曲线的宽度（对数尺度；越大越"宽容"，越小越挑厚度）。 */
    public static final float TD_SIGMA = 0.60f;

    /** 倾角对崩落的削弱系数（有效角 = 入射角 × 本值，比 HEAT 的 0.5 略敏感）。 */
    public static final float ANGLE_EFFECT = 0.60f;

    /** 单发崩落后效能量的上限 MJ（防止大装药打出不合理的账）。 */
    public static final float MAX_SPALL_MJ = 3.0f;

    /** 是否走崩落这条路（口径在 {@link AmmoBehavior#hasSpall}，只有碎甲弹为真）。 */
    public static boolean applies(AmmoSpec a) {
        if (a == null || a.kind == null) {
            return false;
        }
        return AmmoBehaviors.of(a.kind).hasSpall(a);
    }

    /**
     * 板厚 / 弹径比带来的崩落效率（0~1，1.0 = 最优厚度）。
     *
     * 用对数尺度的单峰曲线：太薄崩不动、太厚崩不下，中间最高。单调、连续、
     * 无随机——曲线形状本身就是"间隙板为什么有用"的模型。
     */
    public static float tdFactor(float armorMm, float caliberMm) {
        if (armorMm <= 0f || caliberMm <= 0f) {
            return 0f;
        }
        double ratio = armorMm / caliberMm;
        double z = Math.log(ratio / TD_OPTIMAL) / TD_SIGMA;
        return (float) Math.exp(-0.5 * z * z);
    }

    /** 倾角对崩落的削弱（钝感：0° 为 1.0，60° 约 0.81，80° 约 0.70）。 */
    public static float angleFactor(float angleFromNormalDeg) {
        float eff = Math.max(0f, angleFromNormalDeg) * ANGLE_EFFECT;
        double cos = Math.cos(Math.toRadians(eff));
        if (cos < 0.1736) {   // 80°
            cos = 0.1736;
        }
        return (float) cos;
    }

    /**
     * 本次未击穿命中灌进车内的崩落后效能量 MJ（0 = 不崩落）。
     *
     * 口径：装药量 × 爆热 × 耦合率 × T/D 曲线 × 材料崩落敏感度 × 倾角钝感。
     * 材料为 null 时按均质钢（老 rig / 不写 mat 的路径不因此改变行为）。
     */
    public static float energyMJ(AmmoSpec a, ArmorMaterial m, float armorMm,
                                 float angleFromNormalDeg) {
        if (a == null || a.kind == null) {
            return 0f;
        }
        return AmmoBehaviors.of(a.kind).inflowMJ(a, m, armorMm, angleFromNormalDeg);
    }

    private Spall() { }
}
