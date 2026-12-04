package coft.sim;

/**
 * 载具物理数值（rig）：与渲染规格（body）完全独立的两套描述。
 *
 * 体量与单位一律走 SI（kg / N / m / s），角度只在对外的炮塔俯仰上用度——
 * 混单位的代价在 3 万行的物理里会以"莫名其妙的 9.8 倍"形式出现，不如一开始就钉死。
 * 每台车约 20 个数，164 台 ≈ 3300 个数，远小于"1~2 万个数"的上限估计，
 * 余量留给后续的传动曲线与穿深表。
 */
public final class RigSpec {

    /** 车名（内容层显示用，纯元数据，不进物理）；缺省 null = 显示 car-N。 */
    public String name = null;

    /** 质量 kg。 */
    public float mass = 30000f;
    /** 发动机功率 kW（目前只用于推导牵引力上限，M3 主体接传动后启用）。 */
    public float power = 500f;
    /** 前进极速 m/s。 */
    public float maxSpeedFwd = 15f;
    /** 倒车极速 m/s。 */
    public float maxSpeedRev = 5f;
    /** 最大牵引力 N（履带对地）。 */
    public float trackForce = 180000f;
    /** 最大制动力 N。 */
    public float brakeForce = 120000f;
    /** 悬挂刚度 N/m（每轮）。 */
    public float springK = 300000f;
    /** 悬挂阻尼 N·s/m（每轮）。 */
    public float damperC = 40000f;
    /** 悬挂行程 m。 */
    public float travelMax = 0.28f;
    /** 静态摩擦系数。 */
    public float frictionStatic = 1.1f;
    /** 滑动摩擦系数。 */
    public float frictionSlide = 0.7f;
    /** 重心高度 m（翻车与转向侧倾的敏感项）。 */
    public float comHeight = 0.9f;
    /** 转动惯量缩放（1.0 = 按几何估算值）。 */
    public float inertiaScale = 1.0f;
    /** 炮塔回转速度 deg/s。 */
    public float turretRate = 24f;
    /** 俯仰下限 deg。 */
    public float elevMin = -8f;
    /** 俯仰上限 deg。 */
    public float elevMax = 20f;
    /** 俯仰速度 deg/s。 */
    public float elevRate = 10f;
    /** 炮塔回转角加速度 deg/s²（电机炮塔现实 30~60：约 0.5 s 起转到全速）。 */
    public float turretAccelDeg = 40f;
    /** 俯仰角加速度 deg/s²（现实 15~30）。 */
    public float elevAccelDeg = 20f;
    /** 双向稳定器：二战车 0（炮塔随车体漂），现代车 1（世界系瞄准线稳定）。 */
    public boolean stabilizer = false;
    /** 炮口初速 m/s。 */
    public float muzzleSpeed = 790f;
    /** 弹重 kg。 */
    public float shellMass = 6.8f;
    /** 口径 mm。 */
    public float caliber = 75f;

    // ---- 炮口几何（T6：炮弹从哪儿出生，由车自己的炮管几何决定，不写全局"出生点"） ----
    /** 炮口水平前伸 m：炮塔回转中心 → 炮口沿炮管轴线（M4A3(75) 基准 ≈ 3.5）。 */
    public float barrelFwd = 3.5f;
    /** 炮口轴线高 m（车体参考面上，M4A3 基准 ≈ 座圈带 1.14）。 */
    public float muzzleH = 1.14f;

    // ---- 弹种与穿深（全口径动能弹；长杆/锥形装药是另外两套规律，留 M4 弹种表） ----
    /** 弹丸阻力系数 Cd（全口径钝头弹现实 0.25~0.35）。 */
    public float shellDragCd = 0.30f;
    /** 弹种品质系数（1.0 = 75mm M61 APCBC 水准；AP ≈ 0.8、APCR ≈ 1.4）。 */
    public float penCoeff = 1.0f;
    /** 转正角 deg（钝头被帽弹打倾斜装甲的实际转角，APCBC 现实 4~8°）。 */
    public float normalGainDeg = 5f;

    // ---- 弹种表（每车 1~4 种弹；包不写 ammo 段时，由上面 6 个顶层火力字段合成默认弹） ----
    /** 单门炮最多可带的弹种数（现实中坦克最多 4~5 种，留 8 档足够）。 */
    public static final int MAX_AMMO = 8;
    /** 弹种数组，前 ammoCount 项有效，[0] 为默认弹。 */
    public final AmmoSpec[] ammo = new AmmoSpec[MAX_AMMO];
    /** 有效弹种数。 */
    public int ammoCount;
    /** 换弹种额外耗时 s（退出膛内弹 + 从弹位重新取弹，现实 2~5 s）。 */
    public float ammoSwitchSec = 3f;

    // ---- 车内部件表（打哪儿坏哪儿；不写 part 段时按 hull 尺寸合成现实中坦布局） ----
    /** 单台车最多部件数（现实中坦内部要害 12~20 个，留 32 档足够）。 */
    public static final int MAX_PART = 32;
    /** 部件/装甲是否来自包显式段（而不是缺包兜底）。 */
    public boolean partsFromPackage;
    public boolean armorFromPackage;

    /** 部件数组，前 partCount 项有效。 */
    public final PartSpec[] part = new PartSpec[MAX_PART];
    /** 有效部件数。 */
    public int partCount;

    // ---- 悬挂硬点几何（物理必需：轮位决定力臂；渲染的 body 规格不参与物理） ----
    /** 车体长 m。 */
    public float hullL = 6.5f;
    /** 车体宽 m。 */
    public float hullW = 3.0f;
    /** 车体高 m。 */
    public float hullH = 1.7f;
    /** 单侧轮数（< 2 时退化为前后两点支撑，保证四点着地不退化）。 */
    public int wheelsPerSide = 6;
    /** 车轮半径 m。 */
    public float wheelRadius = 0.44f;
    /** 履带接地长度 m（轮位沿它均布）。 */
    public float trackLength = 6.6f;

    // ---- 装甲板表（打哪儿多厚、倾多少，照现实资料填；不写 armor 段时按 hull 尺寸合成） ----
    /** 单台车最多装甲板数（现实中坦 10~20 块分区，留 24 档足够）。 */
    public static final int MAX_ARMOR = 24;
    /** 装甲板数组，前 armorCount 项有效。 */
    public final ArmorPlateSpec[] armor = new ArmorPlateSpec[MAX_ARMOR];
    /** 有效装甲板数。 */
    public int armorCount;

    /**
     * **逐层真转正开关**（P2 落地的物理改进，默认关）。
     *
     * 打开时 {@link ArmorWalk} 会在每层穿出后把弹道方向朝该层法线拧一点（转角与总量见
     * {@link AmmoBehavior#turnStep} / {@link AmmoBehavior#turnBudgetDeg}），并带着新方向
     * 重排剩余层序——大倾角板能把弹"掰直"，也可能让弹道从后面的板旁边擦过去。
     *
     * 为什么默认关：这是**行为变更**，不是补丁——打开后逐层入射角会变，穿深结果与旧口径
     * 不再逐位相同。老 rig（含全部黄金摘要对拍）不写这个字段，行为逐位不变；只有显式
     * 打开的车包才吃到新物理，方便新旧对照与回退。
     */
    public boolean dynamicTurn = false;

    /**
     * **损伤记忆开关**（P3 落地的物理改进，默认关）。
     *
     * <p>打开时每块装甲板上会挂一个**稀疏体素坑场**（{@link CraterField}）：打过的弹把坑
     * 留在板上，后面来的弹会真的落进这个坑里——坑道贯通就是通路（不耗能量），沾到卷边
     * 就是切边（吐二次破片），夹角被坑轴兜住就是**窝弹区**（强制不跳弹），残芯堵孔就得多
     * 啃一层碎芯。车被打过之后，几何就不再是当初那辆车了。
     *
     * <p>为什么默认关：这是**行为变更**，不是补丁——同一发弹打第二遍，结果会与第一遍不同
     * （这正是这个特性的意义）。老 rig（含全部黄金摘要对拍、无损伤状态的老自检）不写这个
     * 字段，解算路径里坑场那段一次都不执行，逐层物理与旧口径**逐位相同**。
     */
    public boolean damageMemory = false;

    /**
     * 每块装甲板的坑场（P3 损伤记忆）。懒建：板没挨过打就是 null，查询路径零成本。
     *
     * <p>坑场挂在车上、不在弹上，这是有意的：损伤是**车**的属性（现实里弹坑留在钢板上，
     * 不跟着下一发弹走）。想回到"崭新的车"就换一份新的 {@link RigSpec}，或者把
     * {@link #damageMemory} 关掉——坑场没有"清除"接口，因为战场上没有钣金修复。
     */
    public final CraterField[] craters = new CraterField[MAX_ARMOR];

    /** 取（必要时新建）第 index 号板的坑场。 */
    public CraterField craterAt(int index) {
        if (craters[index] == null) {
            craters[index] = new CraterField();
        }
        return craters[index];
    }

    /** 第 index 号板坑场的 checkpoint 快照（空板返回 null）。 */
    public CraterField craterSnapshot(int index) {
        CraterField f = craters[index];
        return f == null ? null : f.deepCopy();
    }

    /** 回滚：把第 index 号板坑场整体复原到快照（含"当时是空板"的 null）。 */
    public void restoreCraters(int index, CraterField snap) {
        craters[index] = snap == null ? null : snap.deepCopy();
    }

    /**
     * 全车坑场摘要（黄金摘要对拍用）：按板序把每块非空板的坑场摘要混进来。
     *
     * 空板不进混，所以"一辆没挨过打的车"摘要恒为定值——P3 自检拿它盯"打了几发之后坑态
     * 到底变没变"，也拿它盯"同样几发打两遍，坑态逐位一致"。
     */
    public long craterDigest() {
        long h = 0xcbf29ce484222325L;
        h ^= armorCount;
        h *= 0x100000001b3L;
        for (int i = 0; i < armorCount; i++) {
            if (craters[i] == null) {
                continue;
            }
            h ^= i;
            h *= 0x100000001b3L;
            h ^= craters[i].digest();
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** 车上有几块板已经挨过打（坑场非空）。 */
    public int crateredPlateCount() {
        int n = 0;
        for (int i = 0; i < armorCount; i++) {
            if (craters[i] != null && !craters[i].isEmpty()) {
                n++;
            }
        }
        return n;
    }

    /**
     * 车上有几块板贴了爆反药片（P4；0 = 整辆车没有爆反，弹道逻辑一次都不碰它）。
     */
    public int eraPlateCount() {
        int n = 0;
        for (int i = 0; i < armorCount; i++) {
            if (armor[i] != null && armor[i].hasEra()) {
                n++;
            }
        }
        return n;
    }

    /** 车上有没有爆反药片（P4：没有则"爆反整段不执行"，与没写这套逻辑的老车逐位相同）。 */
    public boolean armorHasEra() {
        return eraPlateCount() > 0;
    }

    /** 已经爆过几片药（自检看；一片都没爆 = 0）。 */
    public int eraFiredCount() {
        int n = 0;
        for (int i = 0; i < armorCount; i++) {
            if (armor[i] != null && armor[i].eraFired()) {
                n++;
            }
        }
        return n;
    }

    /**
     * 已引爆药片的**板位图**（自检与黄金摘要用；bit i = 第 i 块板，最多看 32 块）。
     *
     * 与 {@link #craterDigest()} 同一个作用：盯"药片是一次性的、炸过的不再炸"这条不变量。
     */
    public int eraFiredMask() {
        int m = 0;
        for (int i = 0; i < armorCount && i < 32; i++) {
            if (armor[i] != null && armor[i].eraFired()) {
                m |= (1 << i);
            }
        }
        return m;
    }

    /** 取（必要时新建）第 index 号装甲板，并把 armorCount 顶到 index + 1。 */
    public ArmorPlateSpec armorAt(int index) {
        if (armor[index] == null) {
            armor[index] = new ArmorPlateSpec();
        }
        if (index + 1 > armorCount) {
            armorCount = index + 1;
        }
        return armor[index];
    }

    /**
     * 包不写 armor 段时合成一份"M4A3(75)"现实装甲布局：车体 6 块 + 炮塔 6 块。
     *
     * 数值全部来自该车现实资料，不做任何"为了好玩"的调整：
     *   首上 51 mm @ 56°、首下 51 mm、侧甲 38 mm、后甲 38 mm、顶甲 19 mm、底甲 13 mm；
     *   炮塔正面 76 mm @ 30°、炮塔侧面/后部 51 mm、炮塔顶部 25 mm、炮盾 51 mm。
     * 厚度是名义厚度，倾角是 from vertical——等效加厚由弹道解算当场算，这里不预揉。
     *
     * 几何位置按 hull 尺寸等比缩放：换车体尺寸（虎式更宽更长、T-34 更斜），
     * 分区依旧落在该在的地方；但**厚度与倾角不会跟着缩放**——那是现实数据，
     * 大车就是更厚，这必须由车包自己写 armor 段，兜底布局不替它编。
     *
     * 这是**兜底**，不是"写死"：正式车包应当自己带 armor 段。
     */
    public void defaultArmor() {
        if (armorCount > 0) {
            return;
        }
        float hx = hullW * 0.5f;
        float hy = hullH * 0.5f;
        float hz = hullL * 0.5f;

        // 车体：首上（大倾角）/ 首下 / 两侧 / 后部 / 顶部 / 底部
        addArmor(ArmorPlateSpec.of("GLACIS_UPPER", 0f, 0.52f * hy, 0.86f * hz,
                0.98f * hx, 0.48f * hy, 0.14f * hz, 51f, 56f, 0f));
        addArmor(ArmorPlateSpec.of("GLACIS_LOWER", 0f, -0.55f * hy, 0.90f * hz,
                0.98f * hx, 0.45f * hy, 0.10f * hz, 51f, 0f, 0f));
        for (int side = -1; side <= 1; side += 2) {
            addArmor(ArmorPlateSpec.of(side < 0 ? "HULL_SIDE_L" : "HULL_SIDE_R",
                    side * hx, 0f, 0f, 0.04f, 0.95f * hy, 0.98f * hz, 38f, 0f, side * 90f));
        }
        addArmor(ArmorPlateSpec.of("HULL_REAR", 0f, 0f, -hz,
                0.98f * hx, 0.95f * hy, 0.04f, 38f, 0f, 180f));
        addArmor(ArmorPlateSpec.of("HULL_TOP", 0f, hy, 0f,
                0.98f * hx, 0.03f, 0.98f * hz, 19f, 90f, 0f));
        addArmor(ArmorPlateSpec.of("HULL_BOTTOM", 0f, -hy, 0f,
                0.98f * hx, 0.03f, 0.98f * hz, 13f, -90f, 0f));

        // 炮塔：坐在车体顶甲上，半径/高度按车体宽度与高度等比推
        float tr = 0.30f * hullW;      // 炮塔半径（M4 炮塔直径 ≈ 1.75 m，车宽 3.0 m）
        float th = 0.34f * hullH;      // 炮塔高度
        float ty = hy + 0.5f * th;
        float tz = 0.05f * hz;
        addArmor(ArmorPlateSpec.of("TURRET_FRONT", 0f, ty, tz + 0.86f * tr,
                0.62f * tr, 0.50f * th, 0.14f * tr, 76f, 30f, 0f));
        for (int side = -1; side <= 1; side += 2) {
            addArmor(ArmorPlateSpec.of(side < 0 ? "TURRET_SIDE_L" : "TURRET_SIDE_R",
                    side * 0.86f * tr, ty, tz, 0.14f * tr, 0.50f * th, 0.62f * tr,
                    51f, 0f, side * 90f));
        }
        addArmor(ArmorPlateSpec.of("TURRET_REAR", 0f, ty, tz - 0.86f * tr,
                0.62f * tr, 0.50f * th, 0.14f * tr, 51f, 0f, 180f));
        addArmor(ArmorPlateSpec.of("TURRET_TOP", 0f, ty + 0.50f * th, tz,
                0.80f * tr, 0.03f, 0.80f * tr, 25f, 90f, 0f));
        addArmor(ArmorPlateSpec.of("GUN_MANTLET", 0f, ty, tz + 1.02f * tr,
                0.34f * tr, 0.42f * th, 0.06f, 51f, 0f, 0f));
    }

    /** 往默认布局里追加一块装甲板（仅 defaultArmor 内部使用）。 */
    private void addArmor(ArmorPlateSpec p) {
        if (armorCount < MAX_ARMOR) {
            armor[armorCount] = p;
            armorCount++;
        }
    }

    // ---- 传动与附着（全为现实参数，不掺手感） ----
    /** 履带滚动阻力系数（现实：硬路面 0.03~0.05、土路 0.06~0.10）。 */
    public float rollingResist = 0.06f;
    /** 等效迎面阻力面积 Cd·A m²（坦克正面 ≈ 7 m²、Cd ≈ 1.0）。 */
    public float dragAreaCd = 7.2f;
    /** 原地转向能力占比（双流传动可中性转向，但比行进转向慢）。 */
    public float neutralSteerFrac = 0.35f;
    /** 满舵偏航角速度上限 deg/s（履带车现实 20~30）。 */
    public float turnRate = 25f;
    /** 达到满转向能力所需速度 m/s。 */
    public float turnFullAt = 4f;
    /** 左右履带差速转向开关（默认关；关闭时旧路径逐位不变）。 */
    public boolean differentialSteer = false;
    /** 左右履带中心距 m（差速力矩的力臂）。 */
    public float trackGauge = 2.5f;
    /** 偏航惯量缩放（1.0 = 按车体矩形估算）。 */
    public float yawInertiaScale = 1.0f;
    /** 单侧履带等效质量 kg（滑移动力学用；默认约整车质量的 15%）。 */
    public float trackMass = 4500f;
    /** 左右履带独立速度状态开关（默认关；关闭时沿用需求-滑移模型）。 */
    public boolean trackSpeedDynamics = false;
    /** 功率折算的低速下限 m/s（P/v 在近静止时的起步牵引折算）。 */
    public float powerFloorV = 1.0f;
    /** 滑移速度上限 m/s。 */
    public float slipMax = 4.0f;
    /** 滑移速度回落速率 1/s。 */
    public float slipRelax = 8.0f;
    /** 静摩擦向滑动摩擦过渡的滑移参考速度 m/s。 */
    public float slipRef = 1.5f;

    /** 取（必要时新建）第 index 号部件，并把 partCount 顶到 index + 1。 */
    public PartSpec partAt(int index) {
        if (part[index] == null) {
            part[index] = new PartSpec();
        }
        if (index + 1 > partCount) {
            partCount = index + 1;
        }
        return part[index];
    }

    /**
     * 包不写 part 段时合成一份"现实中坦"布局：发动机与变速箱在后、弹药架在炮塔下、
     * 油箱在另一侧、四个乘员各就各位、两条履带分居两侧（每侧三片，任一片断 = 该侧断）。
     * 位置全部按 hull 尺寸等比缩放 —— 换车体尺寸，布局依旧合理（大车件更分散）。
     *
     * 这是**兜底**，不是"写死"：正式车包应当自己带 part 段，数值照样来自现实布局。
     */
    public void defaultParts() {
        if (partCount > 0) {
            return;
        }
        float hx = hullW * 0.5f;
        float hy = hullH * 0.5f;
        float hz = hullL * 0.5f;

        addPart(PartSpec.of(PartKind.CREW_DRIVER, -0.36f * hx, -0.20f * hy, 0.72f * hz, 0.30f, 0.03f));
        addPart(PartSpec.of(PartKind.CREW_GUNNER, -0.20f * hx, 0.20f * hy, 0.10f * hz, 0.30f, 0.03f));
        addPart(PartSpec.of(PartKind.CREW_LOADER, 0.20f * hx, 0.20f * hy, 0.10f * hz, 0.30f, 0.03f));
        addPart(PartSpec.of(PartKind.CREW_COMMANDER, 0f, 0.38f * hy, -0.08f * hz, 0.30f, 0.03f));

        addPart(PartSpec.of(PartKind.GUN_BREECH, 0f, 0.18f * hy, 0.22f * hz, 0.28f, 0.50f));
        addPart(PartSpec.of(PartKind.TURRET_RING, 0f, 0.30f * hy, 0.02f * hz, 0.45f, 0.45f));
        addPart(PartSpec.of(PartKind.GUN_BARREL, 0f, 0.18f * hy, 0.48f * hz, 0.20f, 0.35f));
        addPart(PartSpec.of(PartKind.OPTICS, 0f, 0.46f * hy, 0.16f * hz, 0.15f, 0.08f));

        addPart(PartSpec.of(PartKind.ENGINE, 0f, -0.22f * hy, -0.56f * hz, 0.45f, 0.80f));
        addPart(PartSpec.of(PartKind.TRANSMISSION, 0f, -0.26f * hy, -0.36f * hz, 0.35f, 0.60f));
        addPart(PartSpec.of(PartKind.AMMO_RACK, 0.30f * hx, -0.32f * hy, -0.04f * hz, 0.32f, 0.30f));
        addPart(PartSpec.of(PartKind.FUEL_TANK, -0.30f * hx, -0.32f * hy, -0.20f * hz, 0.32f, 0.50f));

        for (int side = -1; side <= 1; side += 2) {
            for (int i = -1; i <= 1; i++) {
                addPart(PartSpec.of(PartKind.TRACK, side * 0.94f * hx, -0.46f * hy,
                        i * 0.32f * hz, 0.30f, 0.25f));
            }
        }
    }

    /** 往默认布局里追加一个部件（仅 defaultParts 内部使用）。 */
    private void addPart(PartSpec p) {
        if (partCount < MAX_PART) {
            part[partCount] = p;
            partCount++;
        }
    }

    /** 前向兼容：忽略但不丢的字段数（与 body 同一套规矩）。 */
    public int unknownFields;

    /** 返回 null 表示合法，否则返回人话原因。 */
    public String check() {
        if (mass < 1000f || mass > 200000f) {
            return "mass 越界（1e3~2e5 kg）：" + mass;
        }
        if (power <= 0f) {
            return "power 必须 > 0：" + power;
        }
        if (trackForce <= 0f || brakeForce < 0f) {
            return "trackForce 必须 > 0、brakeForce 必须 ≥ 0";
        }
        if (maxSpeedFwd <= 0f || maxSpeedRev <= 0f) {
            return "极速必须 > 0";
        }
        if (springK <= 0f || damperC < 0f) {
            return "悬挂刚度必须 > 0、阻尼必须 ≥ 0";
        }
        if (travelMax <= 0.02f || travelMax > 1f) {
            return "travelMax 越界（0.02~1 m）：" + travelMax;
        }
        if (frictionSlide <= 0f || frictionStatic < frictionSlide) {
            return "摩擦系数非法：静态 " + frictionStatic + " 不得小于滑动 " + frictionSlide;
        }
        if (comHeight <= 0f || comHeight > 3f) {
            return "comHeight 越界（0~3 m）：" + comHeight;
        }
        if (inertiaScale <= 0f) {
            return "inertiaScale 必须 > 0：" + inertiaScale;
        }
        if (turretRate <= 0f || elevRate <= 0f) {
            return "炮塔/俯仰速度必须 > 0";
        }
        if (turretAccelDeg <= 0f || elevAccelDeg <= 0f) {
            return "炮塔/俯仰角加速度必须 > 0";
        }
        if (turretAccelDeg > 400f || elevAccelDeg > 400f) {
            return "角加速度越界（≤ 400 deg/s²）：" + turretAccelDeg + " / " + elevAccelDeg;
        }
        if (elevMin >= elevMax) {
            return "俯仰区间非法：min " + elevMin + " >= max " + elevMax;
        }
        if (muzzleSpeed <= 0f || shellMass <= 0f || caliber <= 0f) {
            return "火力参数必须 > 0";
        }
        if (shellDragCd <= 0f || shellDragCd > 2f) {
            return "shellDragCd 越界（0~2）：" + shellDragCd;
        }
        if (penCoeff <= 0f || penCoeff > 5f) {
            return "penCoeff 越界（0~5，1.0 = M61 水准）：" + penCoeff;
        }
        if (normalGainDeg < 0f || normalGainDeg > 30f) {
            return "normalGainDeg 越界（0~30 deg）：" + normalGainDeg;
        }
        if (ammoSwitchSec < 0f || ammoSwitchSec > 30f) {
            return "ammoSwitchSec 越界（0~30 s）：" + ammoSwitchSec;
        }
        for (int i = 0; i < ammoCount; i++) {
            String bad = ammo[i].check();
            if (bad != null) {
                return "第 " + i + " 号弹种（" + ammo[i].name + "）非法：" + bad;
            }
        }
        if (hullL <= 0f || hullW <= 0f || hullH <= 0f) {
            return "车体尺寸必须 > 0";
        }
        if (wheelsPerSide < 0 || wheelsPerSide > 24) {
            return "wheelsPerSide 越界（0~24）：" + wheelsPerSide;
        }
        if (wheelRadius <= 0f || wheelRadius > 1.5f) {
            return "wheelRadius 越界（0~1.5 m）：" + wheelRadius;
        }
        if (trackLength <= 0f || trackLength > hullL * 1.5f) {
            return "trackLength 非法（须 > 0 且不超过车长 1.5 倍）：" + trackLength;
        }
        if (rollingResist < 0f || rollingResist > 0.3f) {
            return "rollingResist 越界（0~0.3，现实硬路 0.03、土路 0.06~0.10）：" + rollingResist;
        }
        if (dragAreaCd <= 0f || dragAreaCd > 60f) {
            return "dragAreaCd 越界（0~60 m²）：" + dragAreaCd;
        }
        if (barrelFwd <= 0f || barrelFwd > hullL * 1.5f) {
            return "barrelFwd 非法（须 > 0 且不超过车长 1.5 倍）：" + barrelFwd;
        }
        if (muzzleH <= 0f || muzzleH > hullH + 1.5f) {
            return "muzzleH 非法（须 > 0 且不超过车高 + 1.5 m）：" + muzzleH;
        }
        if (neutralSteerFrac < 0f || neutralSteerFrac > 1f) {
            return "neutralSteerFrac 越界（0~1）：" + neutralSteerFrac;
        }
        if (turnRate <= 0f || turnRate > 120f) {
            return "turnRate 越界（0~120 deg/s）：" + turnRate;
        }
        if (turnFullAt <= 0f) {
            return "turnFullAt 必须 > 0：" + turnFullAt;
        }
        if (trackGauge <= 0f || trackGauge > hullW * 1.5f) {
            return "trackGauge 非法（须 > 0 且不超过车宽 1.5 倍）：" + trackGauge;
        }
        if (yawInertiaScale <= 0f || yawInertiaScale > 5f) {
            return "yawInertiaScale 越界（0~5）：" + yawInertiaScale;
        }
        if (trackMass <= 0f || trackMass > mass) {
            return "trackMass 非法（须 > 0 且不超过整车质量）：" + trackMass;
        }
        if (powerFloorV <= 0f || powerFloorV > maxSpeedFwd) {
            return "powerFloorV 非法（须 > 0 且不超过前进极速）：" + powerFloorV;
        }
        if (slipMax <= 0f || slipMax > 50f) {
            return "slipMax 越界（0~50 m/s）：" + slipMax;
        }
        if (slipRelax <= 0f) {
            return "slipRelax 必须 > 0：" + slipRelax;
        }
        if (slipRef <= 0f) {
            return "slipRef 必须 > 0：" + slipRef;
        }
        for (int i = 0; i < partCount; i++) {
            String bad = part[i].check();
            if (bad != null) {
                return "part." + i + "（" + part[i].kind + "）：" + bad;
            }
        }
        for (int i = 0; i < armorCount; i++) {
            String bad = armor[i].check();
            if (bad != null) {
                return "armor." + i + "（" + armor[i].zone + "）：" + bad;
            }
            for (int j = 0; j < i; j++) {
                if (armor[i].zone.equals(armor[j].zone)) {
                    return "armor." + i + " 与 armor." + j + " 区域名重复（"
                            + armor[i].zone + "）：同名分区会让命中定位无意义";
                }
            }
        }
        return null;
    }

    /** 取（按需创建）第 index 号弹种。 */
    public AmmoSpec ammoAt(int index) {
        if (ammo[index] == null) {
            ammo[index] = new AmmoSpec();
        }
        if (index + 1 > ammoCount) {
            ammoCount = index + 1;
        }
        return ammo[index];
    }

    /**
     * 默认弹（下标 0）。包没写 ammo 段时，用顶层火力字段合成一发全口径动能弹——
     * 老 rig 文本零改动，行为与 M3 完全一致。
     */
    public AmmoSpec defaultAmmo() {
        if (ammoCount == 0) {
            AmmoSpec d = ammoAt(0);
            d.name = "default";
            d.kind = AmmoKind.KE_FULL;
            d.speed = muzzleSpeed;
            d.mass = shellMass;
            d.caliber = caliber;
            d.dragCd = shellDragCd;
            d.penCoeff = penCoeff;
            d.normalGainDeg = normalGainDeg;
        }
        return ammo[0];
    }

    public boolean isValid() {
        return check() == null;
    }

    /** 静摩擦起步门槛 N：驱动力低于它，车不动（否则油门一点就"滑行"，手感发飘）。 */
    public float staticBreakawayN() {
        return mass * 9.81f * frictionStatic * 0.12f;
    }
}
