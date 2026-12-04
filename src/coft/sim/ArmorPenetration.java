package coft.sim;

/**
 * 弹道穿车：一发弹沿直线穿过整车，逐个部位解算。
 *
 * {@link ArmorHit} 回答的是"打中了哪一块板、穿不穿"——一发一板，够用但不够真。
 * 现实里弹体穿过车体是一串：撞上外壳 → 钻进战斗室 → 撞上对面/后部装甲 → 出去或停下。
 * 只有把这串走完，才能答出这几个真问题：
 *
 *   - 这发打断了履带、打在侧甲上，进得了战斗室吗？（先说清哪几层在弹道上）
 *   - 打穿正面之后还有没有余力打穿后甲？穿不出去就是"弹停在车内"，后效全留在车里。
 *   - 两侧侧甲被一发打穿的"对穿"，和只打穿一侧，车内后效差多少？
 *   - 间隙装甲的薄壳 + 主装，顺序对不对（薄壳会不会提前把弹弹飞）？
 *
 * 算法就三步，全是几何与既有物理，不引入新参数：
 *
 *   1. **排层序**：把所有装甲板的几何盒与弹道求交（slab 法），按进入距离排序——
 *      从车外往里数，谁先在弹道上谁先挨打。
 *   2. **逐层解**：每层先过 {@link Ricochet} 的跳弹判定（弹飞就地结束，后面全不挨打），
 *      再走 {@link ShellHit#resolve} 判穿。穿过去的速度由**后效能量反推**：
 *      v' = √(2E/m)——后效能量本来就是"钻进车里的那部分动能"，
 *      用它反推余速，跟弹道学里"穿透后存速"是一个意思，不需要再编一个衰减系数。
 *   3. **给结论**：贯穿整车 / 弹停车内 / 跳飞 / 未击穿，以及车内总后效能量。
 *
 * 起点的语义：**弹丸进入车体的位置**（车外壳上，或车外一点）。起点若落在板盒内，
 * 该板立刻算命中（t = 0），所以"从外壳内侧续算"也是对的。
 */
public final class ArmorPenetration {

    /** 一次解算最多走几层（车体两侧 + 若干内部件够用了，防重叠盒把层数刷爆）。 */
    public static final int MAX_LAYERS = 8;

    /** 余速低于此值就不再往下算（动能已经打光，后面的板没有意义）。 */
    public static final float MIN_SPEED_MPS = 1f;

    /** 一层：弹体在某个部位上发生了什么。 */
    public static final class Layer {

        /** 板在 rig 装甲表里的下标。 */
        public final int plateIndex;
        /** 板。 */
        public final ArmorPlateSpec plate;

        /**
         * 板内层号（层序 = 弹沿弹道实际穿过的顺序；单层板恒 0）。
         *
         * 复合板一块板要占好几个量子，靠它区分"打的是这块板的哪一层"；
         * 弹从背面打进来时层号递减，物理层栈本身不变。
         */
        public final int layerIndex;
        /** 本量子解算的那一层（单层板为按板合成的单层：材料 = material、厚度 = thicknessMm）。 */
        public final ArmorLayer layer;

        /** 沿弹道的进入距离 m（从起点算起，用于核对层序）。 */
        public final float enterM;
        /** 入射角 deg（弹道与法线夹角）。 */
        public final float angleFromNormalDeg;
        /** 本层是否跳弹。 */
        public final boolean ricochet;
        /** 本层解算结果。 */
        public final ShellHit hit;
        /** 打到本层时的着速 m/s。 */
        public final float speedInMps;
        /** 穿过本层后的余速 m/s（跳弹时为弹飞后的速度；未穿为 0）。 */
        public final float speedOutMps;

        /** 本层与已有弹坑的关系（P3，见 {@link CraterHit}；无坑 rig 恒为 NONE）。 */
        public final CraterHit craterHit;
        /** 打到本层时，落点那个坑**已有**的深度 mm（0 = 坑外 / 首次挨打）。 */
        public final float craterDepthMm;
        /**
         * 本层解算真正用的入口角 deg（P3）。
         *
         * 坑外时恒等于 {@link #angleFromNormalDeg}；沾坑时由坑壁法线（唇口命中）或坑轴
         * （窝弹区 / 残芯）定——**它才是喂给跳弹判定、等效厚度与切向损失的那个角**，
         * 所以单独留一个字段，别去猜。
         */
        public final float wallAngleDeg;
        /** 本层坑口切边吐出的**二次破片**能量 MJ（只算唇口/残芯命中，已并入总后效账）。 */
        public final float secondaryFragMJ;

        /** 层与坑的关系：决定这一层"入口角从哪来、料还剩多少"。 */
        public enum CraterHit {
            /** 坑外：没沾到任何坑，走老口径（无坑 rig 恒为此档）。 */
            NONE,
            /** 坑内通路：整体落在已有坑道里、沿孔道穿过去（不耗能量、不折间隙、不转向）。 */
            VOID,
            /** 坑口切边：打中口外的翻边/坑壁（入口角由坑壁法线定，会吐二次破片）。 */
            LIP,
            /** 窝弹区：落点在坑内、夹角又被坑轴兜住（强制不跳弹，能量就地全灌进车内）。 */
            POCKET,
            /** 残芯堵孔：孔道被碎芯堵着，后续弹先打到残芯（次口径硬芯弹的招牌）。 */
            PLUG
        }

        /** 旧口径构造（单层板）：等价于"这块板的第 0 层"，不带坑。 */
        Layer(int plateIndex, ArmorPlateSpec plate, float enterM,
                      float angle, boolean ricochet, ShellHit hit,
                      float speedInMps, float speedOutMps) {
            this(plateIndex, plate, 0, plate.layerAt(0), enterM, angle, ricochet, hit,
                    speedInMps, speedOutMps, CraterHit.NONE, 0f, angle, 0f);
        }

        /** 层口径构造：复合板的每一层各占一个量子。包内可见，逐层推进器按同一字段口径落账。 */
        Layer(int plateIndex, ArmorPlateSpec plate, int layerIndex, ArmorLayer layer,
                      float enterM, float angle, boolean ricochet, ShellHit hit,
                      float speedInMps, float speedOutMps) {
            this(plateIndex, plate, layerIndex, layer, enterM, angle, ricochet, hit,
                    speedInMps, speedOutMps, CraterHit.NONE, 0f, angle, 0f);
        }

        /**
         * 坑口径构造（P3）：多带"这一层沾了哪个坑、原有坑深多少、真入口角多少、吐了多少破片"。
         *
         * 前两个构造把后四项填成"无坑"（NONE / 0 / 同入射角 / 0），所以老口径的落账与
         * 老读法一个字都不用改。
         */
        Layer(int plateIndex, ArmorPlateSpec plate, int layerIndex, ArmorLayer layer,
                      float enterM, float angle, boolean ricochet, ShellHit hit,
                      float speedInMps, float speedOutMps,
                      CraterHit craterHit, float craterDepthMm, float wallAngleDeg,
                      float secondaryFragMJ) {
            this.plateIndex = plateIndex;
            this.plate = plate;
            this.layerIndex = layerIndex;
            this.layer = layer;
            this.enterM = enterM;
            this.angleFromNormalDeg = angle;
            this.ricochet = ricochet;
            this.hit = hit;
            this.speedInMps = speedInMps;
            this.speedOutMps = speedOutMps;
            this.craterHit = craterHit;
            this.craterDepthMm = craterDepthMm;
            this.wallAngleDeg = wallAngleDeg;
            this.secondaryFragMJ = secondaryFragMJ;
        }

        /** 人话结果，供日志与自检输出。 */
        public String describe() {
            String head = String.format("%s %.0f mm @ %.0f°倾，%.0f°入射，着速 %.0f m/s",
                    plate.label(), plate.thicknessMm, plate.slopeDeg,
                    angleFromNormalDeg, speedInMps);
            if (plate.composite()) {
                head = head + String.format("（第 %d/%d 层：%s）",
                        layerIndex + 1, plate.layerCount(), layer.label());
            }
            if (craterHit != CraterHit.NONE) {
                head = head + String.format("【%s%s】", craterName(),
                        craterDepthMm > 0f ? String.format("，坑深 %.1f mm", craterDepthMm) : "");
            }
            if (ricochet) {
                return head + String.format(" → 跳弹，弹飞后 %.0f m/s", speedOutMps);
            }
            if (craterHit == CraterHit.VOID) {
                return head + String.format(" → 坑内通路，余速 %.0f m/s（不耗能量）", speedOutMps);
            }
            if (!hit.penetrated) {
                String tail = hit.describe().replaceFirst("^未穿：", " → 未穿：");
                if (craterHit == CraterHit.POCKET && hit.hasSpall()) {
                    tail = tail + String.format("；窝弹区兜住：剩余动能 %.3f MJ 全灌进车内", hit.spallEnergyMJ);
                }
                return head + tail;
            }
            return head + String.format(" → 击穿，余速 %.0f m/s%s", speedOutMps,
                    secondaryFragMJ > 0f ? String.format("，口部二次破片 %.3f MJ", secondaryFragMJ) : "");
        }

        /** 坑档位的人话名。 */
        private String craterName() {
            switch (craterHit) {
                case VOID:
                    return "坑内通路";
                case LIP:
                    return "坑口切边";
                case POCKET:
                    return "窝弹区";
                case PLUG:
                    return "残芯堵孔";
                default:
                    return "坑外";
            }
        }
    }

    /** 解算用的车。 */
    public final RigSpec rig;
    /** 用的弹。 */
    public final AmmoSpec ammo;
    /** 进入车体时的着速 m/s。 */
    public final float entrySpeedMps;
    /** 逐层结果（按弹道顺序）。 */
    public final Layer[] layers;
    /** 实际层数。 */
    public final int layerCount;

    /** 弹道上有几块板（未经截断的原始层数）。 */
    public final int platesOnPath;
    /** 是否半路被弹飞（弹飞的那一层之后，后面的板全没挨打）。 */
    public final boolean ricocheted;
    /** 是否打穿了外壳（至少击穿弹道上第一块板）——即弹体进了车。 */
    public final boolean penetratedHull;
    /** 打穿外壳但被后面的板挡住，弹体停在车内。 */
    public final boolean stoppedInHull;
    /** 贯穿整车飞出去了。 */
    public final boolean throughAndThrough;
    /** 弹体留在车内还是飞出去了（贯穿时为 false）。 */
    public final boolean spentInside;
    /** 进入车内的总后效能量 MJ（各击穿层之和；未进车为 0）。 */
    public final float residualEnergyMJ;
    /** 出车余速 m/s（没出去为 0）。 */
    public final float exitSpeedMps;
    /** 层数是否被 {@link #MAX_LAYERS} 截断。 */
    public final boolean truncated;

    /** 包内可见：逐层推进器跑完后按同一构造口径汇总。 */
    ArmorPenetration(RigSpec rig, AmmoSpec ammo, float entrySpeedMps,
                             Layer[] layers, int layerCount, int platesOnPath,
                             boolean ricocheted, boolean penetratedHull, boolean stoppedInHull,
                             boolean throughAndThrough, float residualEnergyMJ,
                             float exitSpeedMps, boolean truncated) {
        this.rig = rig;
        this.ammo = ammo;
        this.entrySpeedMps = entrySpeedMps;
        this.layers = layers;
        this.layerCount = layerCount;
        this.platesOnPath = platesOnPath;
        this.ricocheted = ricocheted;
        this.penetratedHull = penetratedHull;
        this.stoppedInHull = stoppedInHull;
        this.throughAndThrough = throughAndThrough;
        this.spentInside = penetratedHull && !throughAndThrough;
        this.residualEnergyMJ = residualEnergyMJ;
        this.exitSpeedMps = exitSpeedMps;
        this.truncated = truncated;
    }

    /** 用车的默认弹解算。 */
    public static ArmorPenetration resolve(RigSpec rig, float speedMps,
                                           float px, float py, float pz,
                                           float dx, float dy, float dz) {
        return resolve(rig, rig.defaultAmmo(), speedMps, px, py, pz, dx, dy, dz);
    }

    /**
     * 打一发：着速 speedMps，进入点 (px,py,pz)，弹道方向 (dx,dy,dz)（会被归一化）。
     *
     * 方向零向量按"从天而降"处理（与 {@link ArmorHit} 同规矩）。
     */
    public static ArmorPenetration resolve(RigSpec rig, AmmoSpec a, float speedMps,
                                           float px, float py, float pz,
                                           float dx, float dy, float dz) {
        return resolve(rig, a, speedMps, px, py, pz, dx, dy, dz, 0f, 0f, 0f);
    }

    public static ArmorPenetration resolve(RigSpec rig, AmmoSpec a, float speedMps,
                                           float px, float py, float pz,
                                           float dx, float dy, float dz,
                                           float turretYawDeg, float pivotX, float pivotZ) {
        // 一次性解算 = 逐层推进器跑到底。逐层物理只有 ArmorWalk 一份实现，
        // 于是"分帧跑"与"一次跑完"必然逐位一致，不存在两套公式漂移的可能。
        ArmorWalk w = new ArmorWalk(rig, a, speedMps, px, py, pz, dx, dy, dz,
                turretYawDeg, pivotX, pivotZ);
        w.runToEnd();
        return w.toResult();
    }

    /** 由后效能量反推余速 m/s（E 为"钻进车里的那部分动能"）。 */
    public static float speedFromEnergyMJ(float massKg, float energyMJ) {
        if (massKg <= 0f || energyMJ <= 0f) {
            return 0f;
        }
        return (float) Math.sqrt(2.0 * energyMJ * 1.0e6 / massKg);
    }

    /**
     * 未击穿时灌进车内的**板背崩落**能量 MJ（碎甲弹；其它弹种恒 0）。
     *
     * 与 {@link #residualEnergyMJ}（击穿后效）并列，合起来才是"车内后效总量"的
     * 完整口径：一个管打穿，一个管崩落。分开两个字段是为了不破坏老弹种
     * "未穿 → residualEnergyMJ = 0" 的既有不变量。
     */
    public float spallInflowMJ() {
        float s = 0f;
        for (int i = 0; i < layerCount; i++) {
            if (layers[i].hit != null) {
                s += layers[i].hit.spallEnergyMJ;
            }
        }
        return s;
    }

    /**
     * 排层序：弹道上所有板的进入距离升序写入 ts/ids，返回板数（纯几何，不解物理）。
     *
     * 命中帧的即时定位就是这一步：只与板盒求交、排序，成本与板数同阶（现实中坦
     * 10~20 块板），不解厚度、不判跳弹——那些留给逐层推进器按帧预算逐步做。
     */
    public static int planLayers(RigSpec rig, float ox, float oy, float oz,
                                 float ux, float uy, float uz, float[] ts, int[] ids) {
        return planLayers(rig, ox, oy, oz, ux, uy, uz, ts, ids, 0f, 0f, 0f);
    }

    /** 炮塔角感知的排层：TURRET_* / GUN_MANTLET 板先把射线变到板局部。 */
    public static int planLayers(RigSpec rig, float ox, float oy, float oz,
                                 float ux, float uy, float uz, float[] ts, int[] ids,
                                 float turretYawDeg, float pivotX, float pivotZ) {
        int n = rig.armorCount;
        int found = 0;
        float[] lp = new float[3];
        float[] ld = new float[3];
        for (int i = 0; i < n; i++) {
            ArmorPlateSpec p = rig.armorAt(i);
            p.pointToLocal(ox, oy, oz, turretYawDeg, pivotX, pivotZ, lp);
            p.dirToLocal(ux, uy, uz, turretYawDeg, ld);
            float t = rayEnterT(p, lp[0], lp[1], lp[2], ld[0], ld[1], ld[2]);
            if (!Float.isNaN(t)) {
                ts[found] = t;
                ids[found] = i;
                found++;
            }
        }
        sortByT(ts, ids, found);
        return found;
    }

    /** 射线与板几何盒相交的进入距离 m；无交返回 NaN。起点在盒内时为 0。 */
    public static float rayEnterT(ArmorPlateSpec p, float ox, float oy, float oz,
                           float ux, float uy, float uz) {
        float tmin = -Float.MAX_VALUE;
        float tmax = Float.MAX_VALUE;
        float[] s = new float[2];
        if (!slab(ox, ux, p.x - p.hw, p.x + p.hw, s)) {
            return Float.NaN;
        }
        tmin = Math.max(tmin, s[0]);
        tmax = Math.min(tmax, s[1]);
        if (!slab(oy, uy, p.y - p.hh, p.y + p.hh, s)) {
            return Float.NaN;
        }
        tmin = Math.max(tmin, s[0]);
        tmax = Math.min(tmax, s[1]);
        if (!slab(oz, uz, p.z - p.hd, p.z + p.hd, s)) {
            return Float.NaN;
        }
        tmin = Math.max(tmin, s[0]);
        tmax = Math.min(tmax, s[1]);

        if (tmax < tmin || tmax < 0f) {
            return Float.NaN;   // 要么不相交，要么整段在射线背后
        }
        return tmin > 0f ? tmin : 0f;
    }

    /** 单轴 slab：与 [lo,hi] 的相交参数区间写入 out[0..1]；轴平行且在区间外返回 false。 */
    private static boolean slab(float o, float u, float lo, float hi, float[] out) {
        if (Math.abs(u) < 1e-8f) {
            if (o < lo || o > hi) {
                return false;
            }
            out[0] = -Float.MAX_VALUE;
            out[1] = Float.MAX_VALUE;
            return true;
        }
        float t0 = (lo - o) / u;
        float t1 = (hi - o) / u;
        if (t0 > t1) {
            float tmp = t0;
            t0 = t1;
            t1 = tmp;
        }
        out[0] = t0;
        out[1] = t1;
        return true;
    }

    /** 按进入距离升序排（found 很小，插入排序足够且稳定）。 */
    static void sortByT(float[] ts, int[] ids, int found) {
        for (int i = 1; i < found; i++) {
            float tv = ts[i];
            int iv = ids[i];
            int j = i - 1;
            while (j >= 0 && ts[j] > tv) {
                ts[j + 1] = ts[j];
                ids[j + 1] = ids[j];
                j--;
            }
            ts[j + 1] = tv;
            ids[j + 1] = iv;
        }
    }

    /** 结论一句话。 */
    public String verdict() {
        if (!penetratedHull && ricocheted) {
            return "跳弹：弹体被装甲弹飞，车内无后效";
        }
        if (!penetratedHull) {
            // 未击穿 ≠ 车内无后效：碎甲弹把板背崩落灌进来，走的是崩落账
            float spall = spallInflowMJ();
            if (spall > 0f) {
                return String.format("未击穿，但板背崩落：车内后效 %.3f MJ（碎甲弹）", spall);
            }
            return "未击穿：车内无后效";
        }
        if (ricocheted) {
            return String.format("击穿 %d 层后跳弹飞走，车内后效 %.3f MJ",
                    layerCount - 1, residualEnergyMJ);
        }
        if (throughAndThrough) {
            return String.format("贯穿整车：穿过 %d 层，出车余速 %.0f m/s，车内后效 %.3f MJ",
                    layerCount, exitSpeedMps, residualEnergyMJ);
        }
        if (stoppedInHull || truncated) {
            return String.format("弹体停在车内：击穿 %d 层，车内后效 %.3f MJ",
                    layerCount, residualEnergyMJ);
        }
        return String.format("击穿，车内后效 %.3f MJ", residualEnergyMJ);
    }

    /** 逐层 + 结论，供日志与自检输出。 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("弹道穿车（%s，着速 %.0f m/s）：弹道上有 %d 块板%n",
                ammo == null ? "默认弹" : ammo.name, entrySpeedMps, platesOnPath));
        for (int i = 0; i < layerCount; i++) {
            sb.append(String.format("  %d. %s%n", i + 1, layers[i].describe()));
        }
        sb.append("结论：").append(verdict());
        return sb.toString();
    }
}
