package coft.sim;

/**
 * 弹种行为：一个弹种的"破甲机理"全部收在这一个类里。
 *
 * 为什么要有这层：以前"怎么穿甲"这件事散在五个地方——{@link Ballistics#penetrationMm} 的
 * switch、{@link Ballistics#equivalentThicknessMm} 里 HE / HESH 的特例、
 * {@link Ricochet#isKinetic}、{@link Spall#applies}、{@link ArmorWalk} 里的碎甲弹早停。
 * 于是每加一个新机理（爆反、串联战斗部）都要在五个文件里各找一处改，改漏一处就是
 * "某弹种在某个环节又变回旧行为"的隐性 bug——这就是"改不动、只能重写"的根。
 *
 * 现在换成**数据字段找行为、行为管自己**：
 *   - 核心（弹道、跳弹、逐层推进、命中解算）只调 {@link AmmoBehaviors#of(AmmoKind)}
 *     拿到的这个接口，**一个弹种名都不许出现在核心代码里**；
 *   - 新机理 = 新写一个子类 + 注册一行，核心零改动（P4 爆反就是按这条验收的）。
 *
 * 铁律（与 sim 层同规矩）：
 *   - **纯函数、无状态**：所有方法不读字段、不写字段，同输入必同位同结果；
 *   - **不碰 GL / 时钟 / 随机 / 文件 / 网络**——全靠参数与常量里的现实数值算；
 *   - 数值口径一律用 {@link Ballistics} / {@link Spall} 里的标定常量，不在子类里另立一套。
 *
 * 未覆写的方法给出"什么都不做"的默认（不衰减、不额外转向、无崩落），
 * 让新弹种只需要写自己真正独特的那些条。
 */
public abstract class AmmoBehavior {

    /**
     * 坑形态（弹种形态学表，P3 坑场接入位）。
     *
     * 打出来的坑长什么样由机理决定：动能弹钻的是窄深孔、破甲弹是喇叭口漏斗、
     * 碎甲弹正面只留浅凹（料都崩到背面去了）。P1 只定这个枚举，几何在 P3 落。
     */
    public enum CraterForm {
        /** 不留坑（尚未建模）。 */
        NONE,
        /** 窄深孔 + 卷边翻唇（动能弹钻入）。 */
        NARROW_DEEP,
        /** 浅孔 + 碎芯堵孔（次口径硬芯）。 */
        SHALLOW_PLUG,
        /** 喇叭口漏斗 + 熔融喷溅唇（金属射流）。 */
        FUNNEL,
        /** 正面浅凹 + 背面剥落（贴附爆炸）。 */
        SPALL_CONCAVE,
        /** 大口浅坑 + 大翻边（爆轰）。 */
        WIDE_SHALLOW
    }

    /** 本行为对应的弹种（注册表按它入座，必须与注册的槽位一致）。 */
    public abstract AmmoKind kind();

    /**
     * 某着速下的垂直穿深 mm（RHA，0°）。
     *
     * 各弹种的公式与标定基准见 {@link Ballistics} 类注释：公式管随弹重/初速/口径缩放，
     * 包里的实测穿深经 penCoeff 反解管绝对锚定。
     */
    public abstract float penetrationMm(AmmoSpec a, float speedMps);

    /**
     * 等效厚度 mm：θ 为入射角（与法线夹角，0° = 正对）。
     *
     * 默认**不走倾角律**、原样返回名义厚度——这是榴弹与碎甲弹的口径：
     * 前者不靠穿透，后者吃的是板法向的应力波路径（倾角对它的削弱由
     * {@link #inflowMJ} 单独按钝感处理）。动能弹与破甲弹各自覆写。
     */
    public float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m,
                                       float armorMm, float angleFromNormalDeg) {
        return armorMm;
    }

    /**
     * 同上，多一个"归正角是否已由几何转正兑现"的开关（P2 逐层真转正的接入位）。
     *
     * {@code turnAppliedGeometrically = true} 表示入射角是弹体被逐层真拧过之后的
     * **真实**角度：本弹种的归正能力已经在几何上花掉，行为层不许再把
     * {@link AmmoSpec#normalGainDeg} 当等效厚度折扣减一遍——同一个物理效应只在
     * 一处兑现，两边都算就是双计。默认实现直接转老口径，所以不动它的弹种
     * （榴弹 / 碎甲弹 / 破甲弹）天然不受影响。
     */
    public float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m, float armorMm,
                                       float angleFromNormalDeg,
                                       boolean turnAppliedGeometrically) {
        return equivalentThicknessMm(a, m, armorMm, angleFromNormalDeg);
    }

    /**
     * 本弹种下材料的等效厚度系数（1.0 = 轧制均质钢）。
     *
     * 材料自己带一身系数（{@link ArmorMaterial} 的 keFull / subcalMul / longrodMul /
     * heatFactor），**由弹种决定该取哪一个、怎么组合**：全口径取 keFull、次口径再乘
     * subcalMul、长杆乘 longrodMul、破甲弹取 heatFactor。这个"取法"是机理的一部分，
     * 所以归行为类管，材料那边只报数字。
     *
     * 默认恒 1.0：材料不对本机理的等效厚度构成额外阻力（榴弹不靠穿透；碎甲弹的
     * 材料效应走崩落敏感度 {@link ArmorMaterial#spallFactor()}，不走这里）。材料为
     * null（老 rig 不写 mat 字段）同样 1.0，与旧行为逐位一致。
     */
    public float materialFactor(AmmoSpec a, ArmorMaterial m) {
        return 1f;
    }

    /** 是不是靠弹体动能破甲的弹种（只有这类会跳弹、会有逐层转向）。 */
    public abstract boolean isKinetic(AmmoSpec a);

    /**
     * 间隙（层间空气）对弹体的衰减系数（1.0 = 不衰减）。
     *
     * 默认恒 1.0。只有化学能弹覆写：金属射流穿过间隔会被拉伸离散，间隙装甲正是靠它挡破甲弹；
     * 动能弹是一整块弹体在空气里飞，空气拦不住它。
     */
    public float gapAttenuation(AmmoSpec a, float gapMm) {
        return 1f;
    }

    /** 是否在**接触的那一面**就终止（弹体压扁引爆，不逐层钻、不折间隙）。 */
    public boolean stopsAtFirstLayer(AmmoSpec a) {
        return false;
    }

    /** 未击穿时是否还有板背崩落（"未击穿 ≠ 车内无后效"）。 */
    public boolean hasSpall(AmmoSpec a) {
        return false;
    }

    /**
     * 未击穿时灌进车内的后效能量 MJ（0 = 无后效）。
     *
     * {@link ShellHit#inflowEnergyMJ()} 在"未击穿"分支取的就是这个数——车内后果只认一个账。
     * 默认 0，碎甲弹覆写成板背崩落。
     */
    public float inflowMJ(AmmoSpec a, ArmorMaterial m, float armorMm, float angleFromNormalDeg) {
        return 0f;
    }

    /**
     * P2 接入位：穿层后是否按法向/切向分解**真转向**（切向损失由材料 × 弹种给）。
     * 默认跟随 {@link #isKinetic}——动能弹靠弹体挤装甲，会转；射流与爆轰不转。
     */
    public boolean turnsLayerByLayer(AmmoSpec a) {
        return isKinetic(a);
    }

    /**
     * 本弹种**一发弹**总共能把方向拧回来多少度（转正预算 deg，0 = 不转）。
     *
     * 为什么要有预算：转正不是每层白送——弹体在孔里被拽一下，方向就固定下来，
     * 后面再挨板也是"带着已经转过的方向"打。总量必须有上限，否则大倾角斜板叠几层
     * 就能把弹的弹道掰成法线方向，等于凭空造能量。预算的物理来源就是本弹种的
     * 归正能力（{@link AmmoSpec#normalGainDeg}：全口径 75 mm 弹一枚 5°、硬芯 2°、
     * 长杆与化学能弹 0°），与等效厚度里那一档**同源**：老口径把这份能力当等效厚度折扣
     * 按每层白送；开真转正时则把它花在几何转向上一处兑现（等效厚度那边不再减），
     * 免得一鱼两吃。
     *
     * 默认 0：不转的弹（射流、爆轰、长杆的归正能力本来就是 0）。
     */
    public float turnBudgetDeg(AmmoSpec a) {
        return 0f;
    }

    /**
     * P2 接入位：穿出一层后方向朝该层法线转多少度（0 = 不转）。
     *
     * 转角 = 转正能力 × 孔壁拖拽（{@link ArmorMaterial#dragTurnFactor()}）× sin 入射角：
     *   - 正入射（0°）没有切向分量，无从转起 → 0；
     *   - 斜角越大切向分量越大、被拽得越狠，到 90° 达到该弹的能力上限；
     *   - 软而韧的板卷边凶，拽得多；陶瓷碎裂几乎不拽。
     *
     * **这是"想要转多少"**，还不是最终转角：真转角还要过总预算与单层封顶
     * （见 {@link ArmorWalk}）。默认 0，只有动能弹覆写。
     */
    public float turnStep(AmmoSpec a, ArmorMaterial m, float armorMm, float angleFromNormalDeg) {
        return 0f;
    }

    /** P3 接入位：本弹种打出的坑形态（几何在 P3 落，P1 只报形态）。 */
    public CraterForm craterForm(AmmoSpec a) {
        return CraterForm.NONE;
    }

    /**
     * P3 接入位：本弹种打出这个坑的**几何**（口半径 / 翻边 / 壁角 / 摩擦 / 破片 / 堵孔 / 容差）。
     *
     * 默认实现直接按 {@link #craterForm(AmmoSpec)} 的形态与口径派生（{@link CraterProfile#of}）——
     * 所以各弹种**只要申报了形态就自动有几何**，不必各写一份；形态为 NONE 的机理返回 null，
     * 调用方据此整段走老口径（不留坑 = 老行为逐位不变）。
     *
     * <p>参数只在"需要一个更细的判据"时才有用（比如按材料改摩擦），默认实现不读；
     * 留这三个口子是为了以后不必改签名。
     */
    public CraterProfile craterProfile(AmmoSpec a, ArmorMaterial m, float armorMm,
                                      float angleFromNormalDeg) {
        return CraterProfile.of(craterForm(a), a == null ? 0f : a.caliber);
    }

    /**
     * P4 接入位：本弹种吃不吃**爆炸反应装甲**的账（默认不吃）。
     *
     * <p>爆反的机理是**独立的一档**，既不是加厚、也不是跳弹：迎弹面上的药片被命中后爆轰，
     * 把面板（抛板）朝外甩出去，这块高速飞出的金属板在极短距离内横向切进来袭弹体——
     * 对金属射流是**剪切离散**（射流被切成一串断续的段，等效多穿一截钢），对长杆是
     * **强制偏转 + 冲量拖慢**（杆被推歪、速度掉一截，甚至折断），对低速厚弹体的影响则明显更弱
     * （大直径弹体抗侧向冲量、本身穿深也低）。
     *
     * <p>所以"吃不吃、吃多少"只能由弹种自己报，核心不判弹种。默认 false：爆轰弹（HE / HESH）
     * 与药片是同类东西，多一块抛板对爆轰没意义——**药片照样被引爆，但折算不出等效阻力**。
     */
    public boolean eraAware(AmmoSpec a) {
        return false;
    }

    /**
     * P4 接入位：药片折算的**额外等效厚度** mm（0 = 不构成等效阻力）。
     *
     * <p>这是"要穿过去还得多啃多少均质钢"的那一档，与材料系数、坑场减料同一个量纲、
     * 同一处账（核心把墙上的数字相加，机理只报数）。默认 0。
     */
    public float eraEquivAddMm(AmmoSpec a, float chargeMm) {
        return 0f;
    }

    /**
     * P4 接入位：抛板把弹体**掰离法线**的角度 deg（0 = 不掰）。
     *
     * <p>注意方向与转正**相反**：转正把弹拧向法线（穿深变好），爆反把弹推离法线
     * （入射角变大、等效厚度涨、后续层序也变差）——这就是它削弱穿深的几何来源。
     * 核心侧另有单层封顶（{@link ArmorWalk#MAX_ERA_TURN_DEG}）。默认 0。
     */
    public float eraTurnDeg(AmmoSpec a, float chargeMm) {
        return 0f;
    }

    /**
     * P4 接入位：抛板的偏转会**改变弹体方向**吗（决定弹道要不要重排剩余装甲）。
     *
     * <p>默认按"偏转系数非零"判：报得出角度就是要掰方向，核心据此打开位置推进与层序重排；
     * 只会被"多穿一截料"削弱的机理（金属射流被切散，见 {@link HeatBehavior}）报 0 度，
     * 于是它们的层序与老口径一条路走到底，逐位不变。
     */
    public boolean eraTurnsBody(AmmoSpec a) {
        return eraTurnDeg(a, 1f) > 0f;
    }

    /**
     * P4 接入位：抛板带走动能后的**保留系数**（1 = 一点都不掉）。
     *
     * <p>药片爆轰的动量传给抛板再传给弹体，弹体的轴向速度按这个系数折一次
     * （核心侧只做"能量 × 系数 → 反推速度"，不掉进动能的一分钱就去别处，账是平的）。
     * 默认 1：不吃爆反的弹种速度一分不动。
     */
    public float eraEnergyKeep(AmmoSpec a, float chargeMm) {
        return 1f;
    }

    /** 共用的 cos 律加厚：cos 降到 85° 以下就截断（斜到打不中是几何，不是无穷厚）。 */
    protected static float cosLawMm(float armorMm, float effAngleDeg) {
        double cos = Math.cos(Math.toRadians(effAngleDeg));
        if (cos < 0.0872) {   // 85°
            cos = 0.0872;
        }
        return (float) (armorMm / cos);
    }
}
