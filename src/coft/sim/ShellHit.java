package coft.sim;

/**
 * 命中解算：穿甲弹打到一块装甲上，结果只有四种（现实语义，不是血条）。
 *
 *   未穿   —— 等效厚度 ≥ 穿深能力；弹体留在装甲里或跳弹，车内无后效。
 *   击穿轻伤 / 重创 / 摧毁 —— 判定依据是**穿透后仍有用的动能**：
 *     打薄板和打临界厚度完全两回事，前者整发弹的动能都灌进车里，后者刚够钻个孔。
 *
 * 后效能量 E = ½·m·v² × (1 − 等效厚度 / 穿深能力)，其中 v 是**着速**：
 * 靶越厚，耗在破甲上的能量越多，穿过去剩下的越少——这条式子让它自然成立，
 * 不需要额外编"伤害系数"。注意是着速动能而不是炮口动能：远距离命中本来就弱，
 * 这一点必须如实反映。
 *
 * 分级阈值是工程标定值（现实参考：75mm 级动能弹击穿后的车内后效在 1 MJ 量级），
 * M4 接车体内部模块表后，这里换成分模块判定，阈值保留为总能量门槛。
 */
public final class ShellHit {

    /** 后效分级：只有这四档。 */
    public enum Severity {
        /** 未穿。 */
        NONE,
        /** 击穿，后效有限。 */
        LIGHT,
        /** 击穿，车内重创。 */
        HEAVY,
        /** 击穿，整车失能。 */
        KILL
    }

    /** 摧毁阈值 MJ（工程标定，见类注释）。 */
    public static final float KILL_MJ = 2.0f;
    /** 重创阈值 MJ。 */
    public static final float HEAVY_MJ = 0.6f;

    /** 是否穿透。 */
    public final boolean penetrated;
    /** 该着速的垂直穿深能力 mm。 */
    public final float penetrationMm;
    /** 靶的等效厚度 mm（已含倾角与转正）。 */
    public final float equivalentMm;
    /** 靶名义厚度 mm。 */
    public final float armorMm;
    /** 入射角 deg（与法线夹角）。 */
    public final float angleFromNormalDeg;
    /** 穿透余量 mm（未穿时 ≤ 0，含义为"还差多少"）。 */
    public final float residualMm;
    /** 后效能量 MJ（未穿恒为 0）。 */
    public final float residualEnergyMJ;
    /**
     * 板背崩落灌进车内的后效能量 MJ（只有碎甲弹未击穿时非 0）。
     *
     * 与 residualEnergyMJ 并列而不是合并，是为了守住老口径：
     * "未穿 → residualEnergyMJ = 0" 这条不变量一个字都不动，碎甲弹的账走独立字段。
     * 但语义上它和穿透后效是同一件事——**灌进车内的能量**，所以取用时统一走
     * {@link #inflowEnergyMJ()}，别在外面各写各的。
     */
    public final float spallEnergyMJ;
    /** 分级。 */
    public final Severity severity;

    /**
     * 是否跳弹（弹体被板面弹飞，没钻进装甲）。
     *
     * 与"厚度不够没打穿"是两回事：跳弹由入射角决定，哪怕穿深能力远超板厚也可能被弹飞；
     * 反过来，弹飞时车内绝无后效——所以在厚度比较之前就要独立判掉。
     */
    public final boolean ricochet;

    private ShellHit(boolean penetrated, float penMm, float eqMm, float armorMm,
                     float angle, float residualMm, float energyMj, float spallMj,
                     Severity sev, boolean ricochet) {
        this.penetrated = penetrated;
        this.penetrationMm = penMm;
        this.equivalentMm = eqMm;
        this.armorMm = armorMm;
        this.angleFromNormalDeg = angle;
        this.residualMm = residualMm;
        this.residualEnergyMJ = energyMj;
        this.spallEnergyMJ = spallMj;
        this.severity = sev;
        this.ricochet = ricochet;
    }

    /**
     * 本次命中真正灌进车内的能量 MJ。
     *
     * 击穿走穿透后效，未穿但有板背崩落走崩落能量——**车内后果只认这一个数**，
     * 于是"未击穿也可能重创车内"这件事在 {@link DamageModel} 里不需要第二套分支。
     * 老弹种（非 HESH）spallEnergyMJ 恒 0，返回值与旧的 residualEnergyMJ 逐位相同。
     */
    public float inflowEnergyMJ() {
        return penetrated ? residualEnergyMJ : spallEnergyMJ;
    }

    /** 是否造成板背崩落（"未击穿 ≠ 无害"就是这条）。 */
    public boolean hasSpall() {
        return spallEnergyMJ > 0f;
    }

    /** 解算一次命中：rig 决定穿深能力，speed 为着速，armorMm/angle 为靶（走默认弹）。 */
    public static ShellHit resolve(RigSpec rig, float speedMps, float armorMm, float angleFromNormalDeg) {
        return resolve(rig.defaultAmmo(), speedMps, armorMm, angleFromNormalDeg);
    }

    /** 解算一次命中：弹种 a 决定破甲机理与穿深，speed 为着速，armorMm/angle 为靶（按均质钢）。 */
    public static ShellHit resolve(AmmoSpec a, float speedMps, float armorMm, float angleFromNormalDeg) {
        return resolve(a, speedMps, null, armorMm, angleFromNormalDeg);
    }

    /**
     * 材料版：靶不是均质钢时走这条——等效厚度先折材料系数（RHA 时系数 1.0，
     * 与上面的老口径逐位相同），后续穿深、余量、后效能量的算法完全一样。
     *
     * 唯一的额外分支：**未击穿时**，若是碎甲弹则算一次板背崩落（{@link Spall}）。
     * 老弹种（含 HEAT / HE）走 {@code Spall.applies == false}，spallEnergyMJ 为 0，
     * 返回值与旧实现逐位相同。
     */
    public static ShellHit resolve(AmmoSpec a, float speedMps, ArmorMaterial m,
                                   float armorMm, float angleFromNormalDeg) {
        return resolve(a, speedMps, m, armorMm, angleFromNormalDeg, false);
    }

    /**
     * 材料版 + 真转正口径（P2 逐层真转正的接入位）。
     *
     * {@code turnAppliedGeometrically = true}：传进来的 {@code angleFromNormalDeg} 是弹体
     * 被逐层真拧过之后的**真实**入射角，归正能力已在几何上兑现，等效厚度不再减一遍
     * （详见 {@link AmmoBehavior#equivalentThicknessMm(AmmoSpec, ArmorMaterial, float, float, boolean)}）。
     * 除等效厚度以外的分支（后效、崩落、跳弹记账）与老口径完全一致。
     */
    public static ShellHit resolve(AmmoSpec a, float speedMps, ArmorMaterial m,
                                   float armorMm, float angleFromNormalDeg,
                                   boolean turnAppliedGeometrically) {
        float pen = Ballistics.penetrationMm(a, speedMps);
        float eq = Ballistics.equivalentThicknessMm(a, m, armorMm, angleFromNormalDeg,
                turnAppliedGeometrically);
        float residual = pen - eq;
        if (residual <= 0f || pen <= 0f) {
            float spall = Spall.energyMJ(a, m, armorMm, angleFromNormalDeg);
            return new ShellHit(false, pen, eq, armorMm, angleFromNormalDeg, residual, 0f,
                    spall, Severity.NONE, false);
        }
        float energy = Ballistics.kineticEnergyMJ(a, speedMps) * (float) (1.0 - eq / pen);
        Severity sev;
        if (energy >= KILL_MJ) {
            sev = Severity.KILL;
        } else if (energy >= HEAVY_MJ) {
            sev = Severity.HEAVY;
        } else {
            sev = Severity.LIGHT;
        }
        return new ShellHit(true, pen, eq, armorMm, angleFromNormalDeg, residual, energy, 0f,
                sev, false);
    }

    /**
     * 跳弹解算：弹体被板面弹飞，钻进装甲的部分为零。
     *
     * 传进来的 angleFromNormalDeg 应与等效厚度用同一个口径（已含弹种转正角修正）。
     * 穿深与等效厚度照常算出，好让日志能说清"这发明明打得穿，却被角度弹飞了"。
     * 注意跳弹判定权在 {@link Ricochet}，本方法只负责把结论记成一次未穿。
     */
    public static ShellHit ricochet(AmmoSpec a, float speedMps, float armorMm,
                                    float angleFromNormalDeg) {
        return ricochet(a, speedMps, null, armorMm, angleFromNormalDeg);
    }

    /** 材料版跳弹解算（等效厚度按材料折，判定权仍在 {@link Ricochet}）。 */
    public static ShellHit ricochet(AmmoSpec a, float speedMps, ArmorMaterial m,
                                    float armorMm, float angleFromNormalDeg) {
        return ricochet(a, speedMps, m, armorMm, angleFromNormalDeg, false);
    }

    /** 材料版跳弹解算 + 真转正口径（等效厚度口径与判定口径必须一致）。 */
    public static ShellHit ricochet(AmmoSpec a, float speedMps, ArmorMaterial m,
                                    float armorMm, float angleFromNormalDeg,
                                    boolean turnAppliedGeometrically) {
        float pen = Ballistics.penetrationMm(a, speedMps);
        float eq = Ballistics.equivalentThicknessMm(a, m, armorMm, angleFromNormalDeg,
                turnAppliedGeometrically);
        return new ShellHit(false, pen, eq, armorMm, angleFromNormalDeg, pen - eq, 0f,
                0f, Severity.NONE, true);
    }

    /**
     * 坑内通路解算（P3）：弹体整体落在已有坑道里、沿孔道穿过去。
     *
     * 不是"击穿"也不是"跳弹"：这一层根本没挡弹——不耗能量、不折间隙、不转向，弹体带着
     * 全部动能穿过去。为了让它能顺着既有管线流动，仍报成 penetrated = true（几何上确实
     * 过了这一层），但 **residualEnergyMJ = 0**：没料可啃就没有后效可灌，车内账不能因为
     * "走的是洞"而白记一笔（{@link ArmorWalk} 的分帧推进与后效记账都押在这个 0 上）。
     */
    public static ShellHit voidPass(AmmoSpec a, float speedMps, float armorMm) {
        float pen = Ballistics.penetrationMm(a, speedMps);
        return new ShellHit(true, pen, 0f, armorMm, 0f, pen, 0f, 0f, Severity.LIGHT, false);
    }

    /**
     * 窝弹兜底解算（P3）：弹体被坑壁兜住，没能打穿坑底那点剩料。
     *
     * 与"干净未穿"的区别就在**能量去了哪**：干净未穿是弹体停在板里、动能变成板料变形；
     * 窝弹区是坑壁把弹兜在坑里、剩余动能**全部就地灌进车内**（现实里是弹体在坑底炸开/
     * 碎裂，加上坑壁料飞进来）。所以 residualEnergyMJ 仍然恒为 0（守住"未穿 = 0"的老
     * 不变量），灌进来的能量走 spallEnergyMJ 这条独立账——口径与碎甲弹的板背崩落同一个，
     * 取用的地方统一走 {@link #inflowEnergyMJ()}。
     */
    public static ShellHit captured(AmmoSpec a, float speedMps, float armorMm,
                                    float angleFromNormalDeg) {
        return captured(a, speedMps, null, armorMm, angleFromNormalDeg, false);
    }

    /** 窝弹兜底解算 + 真转正口径（等效厚度口径与判定口径必须一致）。 */
    public static ShellHit captured(AmmoSpec a, float speedMps, ArmorMaterial m,
                                    float armorMm, float angleFromNormalDeg,
                                    boolean turnAppliedGeometrically) {
        float pen = Ballistics.penetrationMm(a, speedMps);
        float eq = Ballistics.equivalentThicknessMm(a, m, armorMm, angleFromNormalDeg,
                turnAppliedGeometrically);
        float dump = Ballistics.kineticEnergyMJ(a, speedMps);
        return new ShellHit(false, pen, eq, armorMm, angleFromNormalDeg, pen - eq, 0f,
                dump, Severity.NONE, false);
    }

    /** 人话结果，供日志与自检输出。 */
    public String describe() {
        if (ricochet) {
            return String.format("跳弹：靶 %.1f mm / %.1f°，等效 %.1f mm，着速穿深 %.1f mm（角度不够，弹体被弹飞）",
                    armorMm, angleFromNormalDeg, equivalentMm, penetrationMm);
        }
        String head = penetrated ? "击穿" : "未穿";
        String tail;
        if (penetrated) {
            tail = String.format("余量 %.1f mm，后效 %.3f MJ → %s",
                    residualMm, residualEnergyMJ, severityName());
        } else if (hasSpall()) {
            // 碎甲弹的招牌：没穿，但板背崩了一块进来
            tail = String.format("差 %.1f mm（穿深 %.1f < 等效 %.1f），板背崩落 %.3f MJ 灌入车内",
                    -residualMm, penetrationMm, equivalentMm, spallEnergyMJ);
        } else {
            tail = String.format("差 %.1f mm（穿深 %.1f < 等效 %.1f）",
                    -residualMm, penetrationMm, equivalentMm);
        }
        return String.format("%s：靶 %.1f mm / %.1f°，等效 %.1f mm，着速穿深 %.1f mm，%s",
                head, armorMm, angleFromNormalDeg, equivalentMm, penetrationMm, tail);
    }

    private String severityName() {
        switch (severity) {
            case LIGHT:
                return "轻伤";
            case HEAVY:
                return "重创";
            case KILL:
                return "摧毁";
            default:
                return "未穿";
        }
    }
}
