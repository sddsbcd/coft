package coft.sim;

/**
 * 弹坑形态：一个弹种打出来的坑"长什么样"（P3 坑场几何的**形态学表**）。
 *
 * <p>为什么形态要按弹种分：坑不是"一个圆洞"，它是破甲机理的化石。动能弹把弹体挤进板里，
 * 留下一个**接近弹径的窄深孔**，孔口周围被挤出的料卷起来形成翻唇；次口径硬芯弹的弹芯
 * 比口径小得多，钻出来的是**比口径细的浅孔**，而且弹芯碎了之后会**把孔堵上**；破甲弹的
 * 金属射流在入口摊出一个**大口漏斗**，但往里收成一根细道；碎甲弹不在正面钻孔，它把背面
 * 崩掉一块，正面只留一个**浅凹**；榴弹靠爆轰，是**大口浅坑 + 大翻边**——最典型的窝弹区。
 *
 * <p>本类只描述**形态与口径**（几何量，全部由口径派生），不带任何"伤害倍率"：
 *   - {@link #mouthRadiusMm}：坑口半径——决定了"后续弹落多近才算沾坑"；
 *   - {@link #lipBandMm}：坑口外的翻边带宽度——落在这一圈里算**唇口命中**（切边）；
 *   - {@link #lipWallDeg}：坑壁/翻边的法线相对板法线的角度——唇口命中的入口角由它定；
 *   - {@link #wallFriction}：坑壁摩擦系数（0~1）——兜弹时按 sin 夹角折切向动能；
 *   - {@link #fragFrac}：唇口被切中时吐出的**二次破片**占当次动能的比；
 *   - {@link #plugged} / {@link #plugResidualMm}：孔道是否被**残芯**堵住，以及残芯厚度；
 *   - {@link #pocketMaxDeg}：进入**窝弹区**的最大夹角（弹道与坑轴）；
 *   - {@link #axisTolDeg}：准直孔道的判定阈值——夹角小于它才算"这条路真通了"。
 *
 * <p><b>标定来源</b>：口半径按实测弹孔径/口径比给（全口径穿甲弹开出接近弹径的孔 ≈ 0.5 d；
 * 次口径硬芯弹的孔 ≈ 0.3 d；射流漏斗口 ≈ 0.9 d；榴弹爆轰坑 ≈ 1.1 d；碎甲浅凹 ≈ 0.6 d），
 * 翻边带取 0.2~0.7 d，摩擦与破片比是工程标定值。**没有一个是"为了手感"编的**：
 * 改一个值就等于改一类弹的坑几何，会被 P3 自检的黄金摘要当场抓住。
 *
 * <p>纯数据、不可变、无状态：同输入必同位同结果（sim 层铁律）。
 */
public final class CraterProfile {

    /** 本形态对应的弹种形态（见 {@link AmmoBehavior.CraterForm}）。 */
    public final AmmoBehavior.CraterForm form;

    /** 坑口半径 mm（落点横向距离 ≤ 它 = 打在坑膛里）。 */
    public final float mouthRadiusMm;
    /** 翻边带宽度 mm（口半径外这一圈 = 唇口命中）。 */
    public final float lipBandMm;
    /** 坑壁/翻边法线相对板法线的角度 deg（唇口命中的入口角由它定）。 */
    public final float lipWallDeg;
    /** 坑壁摩擦系数（0 ~ 1，兜弹的切向动能损失比 = 它 × sin 夹角）。 */
    public final float wallFriction;
    /** 唇口切中时吐出的二次破片能量占当次动能之比（0 ~ 1）。 */
    public final float fragFrac;
    /** 孔道是否被残芯堵住（次口径硬芯弹）。 */
    public final boolean plugged;
    /** 残芯厚度 mm（堵孔的碎芯沿弹道方向的厚度；不堵孔时为 0）。 */
    public final float plugResidualMm;
    /** 窝弹区的最大夹角 deg（弹道与坑轴夹角小于它 = 被兜住，强制不跳弹）。 */
    public final float pocketMaxDeg;
    /** 准直孔道判定阈值 deg（夹角小于它 = 沿孔道自由穿过）。 */
    public final float axisTolDeg;
    /** 人话标签，供日志与自检。 */
    public final String label;

    private CraterProfile(AmmoBehavior.CraterForm form, float mouthRadiusMm, float lipBandMm,
                          float lipWallDeg, float wallFriction, float fragFrac,
                          boolean plugged, float plugResidualMm,
                          float pocketMaxDeg, float axisTolDeg, String label) {
        this.form = form;
        this.mouthRadiusMm = mouthRadiusMm;
        this.lipBandMm = lipBandMm;
        this.lipWallDeg = lipWallDeg;
        this.wallFriction = wallFriction;
        this.fragFrac = fragFrac;
        this.plugged = plugged;
        this.plugResidualMm = plugResidualMm;
        this.pocketMaxDeg = pocketMaxDeg;
        this.axisTolDeg = axisTolDeg;
        this.label = label;
    }

    /**
     * 按形态与口径派生几何（口径单位 mm，见 {@link AmmoSpec#caliber}）。
     *
     * 形态为 {@link AmmoBehavior.CraterForm#NONE} 或口径非法时返回 null——**不留坑的机理
     * 就不该在场上留坑**，调用方据此直接走老口径（无坑 rig 逐位不变）。
     */
    public static CraterProfile of(AmmoBehavior.CraterForm form, float caliberMm) {
        if (form == null || form == AmmoBehavior.CraterForm.NONE || caliberMm <= 0f) {
            return null;
        }
        float d = caliberMm;
        switch (form) {
            case NARROW_DEEP:
                // 全口径/长杆动能弹：孔 ≈ 弹径，卷边翻唇，壁比较陡（约 70°），卷边咬弹凶
                return new CraterProfile(form, 0.50f * d, 0.35f * d, 70f, 0.45f, 0.10f,
                        false, 0f, 35f, 12f, "窄深孔 + 卷边翻唇");
            case SHALLOW_PLUG:
                // 次口径硬芯：孔比口径细（≈0.3 d）、浅，弹芯碎在孔里把孔堵上
                return new CraterProfile(form, 0.30f * d, 0.20f * d, 65f, 0.55f, 0.12f,
                        true, 0.50f * d, 30f, 12f, "浅孔 + 碎芯堵孔");
            case FUNNEL:
                // 破甲弹射流：入口摊成大漏斗（≈0.9 d），但往里收成细道（准直阈值最紧）
                return new CraterProfile(form, 0.90f * d, 0.50f * d, 45f, 0.25f, 0.06f,
                        false, 0f, 45f, 15f, "喇叭口漏斗 + 熔融喷溅唇");
            case SPALL_CONCAVE:
                // 碎甲弹：正面浅凹（≈0.6 d），背面剥落，坑壁最陡（≈80°）、摩擦最小
                return new CraterProfile(form, 0.60f * d, 0.30f * d, 80f, 0.15f, 0.05f,
                        false, 0f, 30f, 12f, "正面浅凹 + 背面剥落");
            case WIDE_SHALLOW:
            default:
                // 榴弹爆轰：大口浅坑（≈1.1 d）+ 大翻边——最典型的窝弹区（容差最宽）
                return new CraterProfile(form, 1.10f * d, 0.70f * d, 50f, 0.20f, 0.08f,
                        false, 0f, 50f, 15f, "大口浅坑 + 大翻边");
        }
    }

    /**
     * 存档重建工厂（P6 持久化用）：按存储的全字段直接重建，不重新派生。
     *
     * <p>为什么不能走 {@link #of}：体素只记 prof 引用、不记造坑口径，而几何是
     * (form, caliber) 的函数——口径丢了就只能把几何结果原样存下来。本方法值必须
     * 来自 {@link SaveBlob} 的编码输出，不允许用来"手搓"形态表。
     */
    public static CraterProfile fromStored(AmmoBehavior.CraterForm form, float mouthRadiusMm, float lipBandMm,
                                           float lipWallDeg, float wallFriction, float fragFrac,
                                           boolean plugged, float plugResidualMm,
                                           float pocketMaxDeg, float axisTolDeg, String label) {
        if (form == null) {
            throw new IllegalArgumentException("form 不许为空");
        }
        return new CraterProfile(form, mouthRadiusMm, lipBandMm, lipWallDeg, wallFriction, fragFrac,
                plugged, plugResidualMm, pocketMaxDeg, axisTolDeg, label);
    }

    /** 人话一行。 */
    public String describe() {
        return String.format("%s：口半径 %.1f mm、翻边 %.1f mm、壁 %.0f°、摩擦 %.2f%s",
                label, mouthRadiusMm, lipBandMm, lipWallDeg, wallFriction,
                plugged ? String.format("、残芯 %.1f mm", plugResidualMm) : "");
    }
}
