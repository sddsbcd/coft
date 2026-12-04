package coft.sim;

/**
 * 装甲材料：决定"同样名义厚度能抗多少弹"，而不是决定厚度。
 *
 * 现实里装甲不是只有钢一种：同样 100 mm，轧制均质钢、表面硬化钢、高硬度钢、
 * 铝合金、陶瓷夹层、非爆炸反应夹层（NERA）的抗弹完全不是一回事，而且
 * **对不同弹种的相对强弱还会换位**——
 *
 *   - 陶瓷对金属射流极狠（heatFactor 高），对高速长杆却因碎裂效率下降而没那么神；
 *   - 高硬度钢对全口径弹更抗，对长杆的优势就明显收窄（硬度悖论）；
 *   - 铝合金同厚度抗弹差得多，但密度只有钢的 0.35，堆厚之后质量效率反而高。
 *
 * 这些规律要是压成一个"材料系数"，复合装甲就只能靠调厚度假装，那不是现实参数。
 * 所以这里按材料如实分开：**先把名义厚度折成"钢当量厚度"，再走 {@link Ballistics}
 * 的 cos 律**——材料归材料、倾角归倾角，两步不揉在一起。
 *
 * 系数口径（全部相对 RHA，1.0 = 轧制均质钢）：
 *   keFull       对全口径动能弹（AP / APCBC）的等效厚度系数
 *   subcalMul    对次口径硬芯弹的修正（乘在 keFull 上）
 *   longrodMul   对长杆弹的修正（乘在 keFull 上）
 *   heatFactor   对化学能弹（HEAT）的等效厚度系数
 *   heshFactor   崩落敏感度（HESH 专用，**越大越容易被崩下碎块**，不是"抗弹系数"）
 *   ricochetDeltaDeg  跳弹临界角修正（叠在板的 ricochetDeg 上）
 *
 * heshFactor 单列的理由：碎甲弹不是靠"等效厚度"输赢的，它吃的是板背能不能被
 * 应力波崩下一整块。所以这一项在 {@link Spall} 里用，**不进 {@code factorAgainst}**
 * ——同为"钢材"，越硬越脆的崩得越凶，软钢和铝板更糟，而陶瓷虽然抗穿透不弱，
 * 却因为碎裂耗散应力波、反而很难崩出整块（NERA 的夹层界面同理）。
 *
 * 数值按公开资料里各材料的**量级**取（各家配方差异比这大得多，不作精确复现），
 * 密度取工程常用值。
 */
public enum ArmorMaterial {

    /** 轧制均质钢：所有系数的基准。 */
    RHA("轧制均质钢", 7.85f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 0f,
            "基准材料：同厚度抗弹就是它，板背崩落也是它的招牌弱点"),

    /** 表面硬化钢：外层淬硬，对全口径弹更抗。 */
    FHA("表面硬化钢", 7.85f, 1.15f, 1.00f, 0.97f, 1.05f, 1.00f, 0f,
            "硬化面层挡全口径弹，对长杆优势收窄；背面仍是韧性钢，崩落照旧"),

    /** 高硬度钢。 */
    HHA("高硬度钢", 7.85f, 1.20f, 0.95f, 0.90f, 1.10f, 1.15f, 2f,
            "更硬更脆：打全口径更抗、打长杆优势有限，更容易把弹弹飞；脆则崩落更凶"),

    /** 结构钢 / 软钢（非装甲钢）。 */
    STRUCTURAL("结构钢", 7.85f, 0.75f, 1.00f, 1.00f, 0.90f, 1.25f, -10f,
            "民用钢：同厚度抗弹只有装甲钢的七八成，软、不易弹飞，崩落更严重"),

    /** 铝合金装甲（7039 / 5083 一类）。 */
    ALUMINUM("铝合金", 2.77f, 0.55f, 1.00f, 1.00f, 0.60f, 1.35f, -5f,
            "同厚度抗弹差得多，靠密度低堆厚度换质量效率；板背崩落最凶"),

    /** 陶瓷夹层（氧化铝 / 碳化硅，夹在背板前）。 */
    CERAMIC("陶瓷夹层", 3.30f, 0.65f, 0.90f, 0.80f, 2.20f, 0.35f, -20f,
            "对射流极狠、对长杆效率下降；脆性碎裂耗散应力波，崩不出整块"),

    /** 非爆炸反应夹层（NERA）：抛板扰动射流。 */
    NERA("非爆炸反应夹层", 4.50f, 0.60f, 0.85f, 0.90f, 2.00f, 0.45f, -15f,
            "抛板扰动射流；对动能弹只是一层轻壳，夹层界面还会切断崩落的应力波");

    /** RHA 密度 g/cm³（质量系数与面密度的基准）。 */
    public static final float RHA_DENSITY_GCM3 = 7.85f;

    /** 中文名（日志与自检用）。 */
    public final String label;
    /** 密度 g/cm³。 */
    public final float densityGcm3;
    /** 对全口径动能弹的等效厚度系数。 */
    public final float keFull;
    /** 对次口径硬芯弹的修正（乘 keFull）。 */
    public final float subcalMul;
    /** 对长杆弹的修正（乘 keFull）。 */
    public final float longrodMul;
    /** 对化学能弹（HEAT）的等效厚度系数。 */
    public final float heatFactor;
    /** 崩落敏感度（HESH 专用：>1 更易崩落，<1 更耐崩落；不是抗弹系数）。 */
    public final float heshFactor;
    /** 跳弹临界角修正 deg（负值 = 更不容易把弹弹飞）。 */
    public final float ricochetDeltaDeg;
    /** 一句话口吻说明。 */
    public final String note;

    ArmorMaterial(String label, float densityGcm3, float keFull, float subcalMul,
                  float longrodMul, float heatFactor, float heshFactor,
                  float ricochetDeltaDeg, String note) {
        this.label = label;
        this.densityGcm3 = densityGcm3;
        this.keFull = keFull;
        this.subcalMul = subcalMul;
        this.longrodMul = longrodMul;
        this.heatFactor = heatFactor;
        this.heshFactor = heshFactor;
        this.ricochetDeltaDeg = ricochetDeltaDeg;
        this.note = note;
    }

    /**
     * 某弹种下，本材料的等效厚度系数（1.0 = 轧制均质钢）。
     *
     * 本方法只负责**报数字**：本材料带的那一身系数（keFull / subcalMul / longrodMul /
     * heatFactor）该取哪一项、怎么组合，是弹种机理的一部分，由
     * {@link AmmoBehaviors#of(AmmoKind)} 的行为类决定——所以这里转问行为表，
     * 材料侧不再出现弹种分支（加弹种不用改本文件）。
     *
     * kind 为 null 时按 1.0 处理，保证"没写弹种"的老路径与旧行为逐位一致。
     * 榴弹不靠穿透、碎甲弹的材料效应走崩落敏感度，两者的行为类都不覆写材料系数，
     * 结果同样是 1.0。
     */
    public float factorAgainst(AmmoKind kind) {
        if (kind == null) {
            return 1f;
        }
        return AmmoBehaviors.of(kind).materialFactor(null, this);
    }

    /**
     * **孔壁拖拽系数**（逐层真转正用）：弹体在穿孔里被拽向孔轴（= 板法线）的能力，1.0 = 均质钢。
     *
     * 机理：弹体穿孔时被唇口与孔壁"蹭"一下，切向速度掉一截、方向被拽向孔轴。拖拽来自
     * 材料的**延展性**而不是硬度——软而韧的板卷边卷得凶，把弹兜着走；硬而脆的板直接崩碎，
     * 孔壁几乎不拖；陶瓷碎成粉，拖拽最小。所以它与"抗弹系数"是两件事，单独给一列。
     *
     * 排序照现实材料性质分档（不掺手感）：
     *   ALUMINUM 1.25（最软最厚，卷边最凶） > STRUCTURAL 1.15（软钢） > RHA 1.00（基准）
     *   > FHA 0.90 > HHA 0.80（面硬化 / 高硬度，脆） > CERAMIC 0.35（碎裂）。
     * NERA 取 1.30：夹层抛板对弹体的横向扰动本来最大（不是摩擦，是整层板被推着走）。
     *
     * 与 {@link #spallFactor()} 同族但不同口径：那一列管"板背崩不崩"，这一列管"弹被拽多少"。
     */
    public float dragTurnFactor() {
        switch (this) {
            case RHA:
                return 1.00f;
            case FHA:
                return 0.90f;
            case HHA:
                return 0.80f;
            case STRUCTURAL:
                return 1.15f;
            case ALUMINUM:
                return 1.25f;
            case CERAMIC:
                return 0.35f;
            case NERA:
                return 1.30f;
            default:
                return 1f;
        }
    }

    /**
     * 崩落敏感度（HESH 用，1.0 = 均质钢）。
     *
     * 刻意**不并入 {@code factorAgainst}**：碎甲弹的胜负不在"等效厚度"，
     * 而在板背能不能被应力波崩下整块。这块口径归 {@link Spall}，材料只报自己的脾性。
     */
    public float spallFactor() {
        return heshFactor;
    }

    /** 密度相对钢的比值。 */
    public float massFactor() {
        return densityGcm3 / RHA_DENSITY_GCM3;
    }

    /**
     * 面密度 kg/m²（1 m² 面积、thicknessMm 厚）。
     *
     * 1 mm 厚 × 1 m² = 1e-3 m³；密度 g/cm³ 数值上等于 t/m³，于是
     * mm × 密度 就直接是 kg/m²——复合装甲比质量效率时用得到。
     */
    public float arealDensityKgM2(float thicknessMm) {
        return thicknessMm * densityGcm3;
    }

    /** 材料名 → 枚举；不认识返回 null（调用方负责带行号报错，不静默兜底）。 */
    public static ArmorMaterial parse(String s) {
        if (s == null) {
            return null;
        }
        String raw = s.trim();
        if (raw.isEmpty()) {
            return null;
        }
        String v = raw.toUpperCase(java.util.Locale.ROOT)
                .replace("_", "").replace("-", "").replace(" ", "");
        for (ArmorMaterial m : values()) {
            if (m.name().equals(v)) {
                return m;
            }
        }
        // 口语 / 简称
        if ("STEEL".equals(v) || "ARMORSTEEL".equals(v) || "RHASTEEL".equals(v)
                || "均质钢".equals(raw) || "钢".equals(raw) || "装甲钢".equals(raw)) {
            return RHA;
        }
        if ("HARDSTEEL".equals(v) || "HHASTEEL".equals(v) || "高硬度钢".equals(raw)) {
            return HHA;
        }
        if ("FACESTEEL".equals(v) || "表面硬化钢".equals(raw)) {
            return FHA;
        }
        if ("AL".equals(v) || "ALUMINIUM".equals(v) || "ALUMG".equals(v) || "铝合金".equals(raw)) {
            return ALUMINUM;
        }
        if ("AL2O3".equals(v) || "SIC".equals(v) || "ALUMINA".equals(v) || "陶瓷".equals(raw)) {
            return CERAMIC;
        }
        if ("MILD".equals(v) || "MILDSTEEL".equals(v) || "SOFTSTEEL".equals(v)
                || "结构钢".equals(raw) || "软钢".equals(raw)) {
            return STRUCTURAL;
        }
        return null;
    }

    /** 所有材料名（报错提示用）。 */
    public static String names() {
        StringBuilder sb = new StringBuilder();
        for (ArmorMaterial m : values()) {
            if (sb.length() > 0) {
                sb.append(" / ");
            }
            sb.append(m.name());
        }
        return sb.toString();
    }
}
