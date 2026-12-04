package coft.sim;

/**
 * 弹道与穿深：把 rig 的三个火力数（初速 / 弹重 / 口径）接到"打得到吗、打得穿吗"上。
 *
 * 全口径动能弹的现实规律，三件事分开算：
 *   1. 外弹道 —— 初速 + 空气阻力 + 重力，固定子步积分（确定性，与 SimClock 同源）；
 *   2. 穿深   —— de Marre 关系 P ∝ m^0.5 · v^1.43 / d^1.07，以 75mm M61 APCBC
 *               （6.8 kg / 792 m/s / 0° 垂直 100 mm RHA）为标定基准，任意弹按 m/v/d 缩放；
 *   3. 倾角   —— 等效厚度 = t / cos(θ − 转正角)，转正角是钝头被帽弹的现实行为。
 *
 * 4. 弹种分派 —— 五类破甲机理各走各的公式。**公式本身不在这里**：本类是"弹道与
 *    现实标定常量"的家，机理挂在 {@link AmmoBehavior} 的行为子类上，用
 *    {@link AmmoBehaviors#of(AmmoKind)} 取。加弹种 = 加一个行为类 + 注册一行，
 *    本文件零改动（核心不许再出现弹种名，这是 M3B 的护栏）。
 *
 * 本类不做任何随机：同输入必同弹道（联机可复现）。
 */
public final class Ballistics {

    /** 空气密度 kg/m³（20℃ 海平面，与 TrackDrive 同一常量，避免两处漂移）。 */
    public static final float AIR_DENSITY = TrackDrive.AIR_DENSITY;
    /** 重力加速度 m/s²。 */
    public static final float G = 9.81f;

    /** 标定基准弹：75mm M61 APCBC。 */
    public static final float REF_MASS = 6.8f;
    /** 基准初速 m/s（M3 炮实测 792）。 */
    public static final float REF_SPEED = 792f;
    /** 基准口径 mm。 */
    public static final float REF_CALIBER = 75f;
    /** 基准穿深 mm（0 m / 0° 垂直 / RHA，实测约 100）。 */
    public static final float REF_PEN_MM = 100f;

    /** de Marre 指数：弹重 0.5 次幂。 */
    public static final float EXP_MASS = 0.5f;
    /** de Marre 指数：着速 1.43 次幂（动能穿甲的现实拟合指数）。 */
    public static final float EXP_SPEED = 1.43f;
    /** de Marre 指数：口径 −1.07 次幂（同弹重下口径越大越吃亏）。 */
    public static final float EXP_CALIBER = 1.07f;

    /** 次口径硬芯弹的着速指数（比全口径更陡：近距强、远距衰减快，这是它的现实特征）。 */
    public static final float EXP_SPEED_SUBCAL = 1.60f;
    /** 次口径弹的口径指数（穿甲体是细芯，炮口名义口径的影响远小于全口径弹）。 */
    public static final float EXP_CALIBER_SUBCAL = 0.35f;
    /** HEAT 穿深 ∝ 口径的系数（二战锥形装药现实约 1.0~1.5 倍口径）。 */
    public static final float HEAT_CALIBER_FACTOR = 1.2f;
    /** 榴弹"穿深"∝ 口径的系数（不靠动能，只有弹体厚度量级）。 */
    public static final float HE_CALIBER_FACTOR = 0.3f;
    /**
     * 碎甲弹"穿深"∝ 口径的系数。
     *
     * 它不是穿甲弹：弹体被压扁贴在板面上，动能全用在把板"拍"出应力波，
     * 真正捅穿薄板靠冲塞，量级远低于同口径榴弹。取 0.25 意味着 75 mm 弹
     * 对 19 mm 以上的板就算"未击穿"——而**未击穿才是它的常态**，
     * 后效改走 {@link Spall} 的崩落账（见 {@link ShellHit#spallEnergyMJ}）。
     */
    public static final float HESH_CALIBER_FACTOR = 0.25f;
    /** 长杆弹速度效应的参考速度 m/s（低于它穿深掉得快，高于它趋于饱和）。 */
    public static final float LONGROD_VREF = 1200f;
    /** 靶材参考密度 kg/m³（均质轧压钢）。 */
    public static final float STEEL_DENSITY = 7850f;

    /** 弹道积分子步数（每个 SimClock 步内部再细分，保证 13 m/步 不至于积成折线）。 */
    public static final int SUBSTEPS = 8;
    /** 单发最长飞行时间 s（防止打飞后无限积分的兜底）。 */
    public static final float MAX_FLIGHT_S = 30f;

    public final RigSpec rig;

    /** 弹丸位置 m（y 向上；x/z 与 RigBody 同一水平面）。 */
    public float x;
    public float y;
    public float z;
    /** 速度分量 m/s。 */
    public float vx;
    public float vy;
    public float vz;
    /** 合速度 m/s。 */
    public float speed;
    /** 已飞行时间 s。 */
    public float flightTime;
    /** 发射时的方位角 / 仰角 deg（记录用，回报火控）。 */
    public float azimuthDeg;
    public float elevationDeg;
    /** 是否在飞（落地/命中后由上层置 false）。 */
    public boolean live;
    /** 当前装填的弹种（默认弹起步，上层按 AmmoRack 的选择调 load）。 */
    public AmmoSpec ammo;

    public Ballistics(RigSpec rig) {
        this.rig = rig;
        this.ammo = rig.defaultAmmo();
    }

    /** 换弹种（装填完成后由上层调用；传 null 保持当前弹种）。 */
    public void load(AmmoSpec a) {
        if (a != null) {
            this.ammo = a;
        }
    }

    /** 弹丸横截面积 m²。 */
    public static float shellAreaM2(AmmoSpec a) {
        float d = a.caliber / 1000f;
        return (float) (Math.PI * d * d / 4.0);
    }

    /** 兼容旧签名：走默认弹。 */
    public static float shellAreaM2(RigSpec rig) {
        return shellAreaM2(rig.defaultAmmo());
    }

    /** 阻力系数 k = ½ρ·Cd·A / m，单位 1/m，用于 a = −k·v·v⃗。 */
    public static float dragFactor(AmmoSpec a) {
        return 0.5f * AIR_DENSITY * a.dragCd * shellAreaM2(a) / a.mass;
    }

    /** 兼容旧签名：走默认弹。 */
    public static float dragFactor(RigSpec rig) {
        return dragFactor(rig.defaultAmmo());
    }

    /** 炮口动能 MJ。 */
    public static float muzzleEnergyMJ(AmmoSpec a) {
        return 0.5f * a.mass * a.speed * a.speed / 1e6f;
    }

    /** 兼容旧签名：走默认弹。 */
    public static float muzzleEnergyMJ(RigSpec rig) {
        return muzzleEnergyMJ(rig.defaultAmmo());
    }

    /**
     * 着速 v 下弹丸的动能 MJ。**车内后效用这个，不用炮口动能**——
     * 弹丸飞到 1500 m 时着速掉到 500 m/s 上下，动能只剩炮口的三分之一，
     * 拿炮口动能去估车内后效会高估到离谱。
     */
    public static float kineticEnergyMJ(AmmoSpec a, float speedMps) {
        return 0.5f * a.mass * speedMps * speedMps / 1e6f;
    }

    /** 兼容旧签名：走默认弹。 */
    public static float kineticEnergyMJ(RigSpec rig, float speedMps) {
        return kineticEnergyMJ(rig.defaultAmmo(), speedMps);
    }

    /**
     * 该着速下的垂直穿深 mm（RHA，0°），按弹种分派破甲机理。
     *
     * 各弹种公式的"锚点"都固定（75mm M61 = 100 mm），任意弹只按自身参数缩放；
     * 包里给了实测穿深，就把 penCoeff 设成"实测 ÷ 模型值"反解对齐——公式管缩放，实测管锚定。
     *
     * 机理不写在这里：见 {@link AmmoBehaviors#of(AmmoKind)} 指向的行为类。
     */
    public static float penetrationMm(AmmoSpec a, float speedMps) {
        if (a == null || a.kind == null) {
            return 0f;
        }
        return AmmoBehaviors.of(a.kind).penetrationMm(a, speedMps);
    }

    /** 兼容旧签名：走默认弹（全口径动能弹，M3 行为不变）。 */
    public static float penetrationMm(RigSpec rig, float speedMps) {
        return penetrationMm(rig.defaultAmmo(), speedMps);
    }

    /**
     * 装甲等效厚度 mm：θ 为入射角（与法线夹角，0° = 正对）。
     *
     * 倾角律按弹种走：动能弹"先转正再 cos 律"、破甲弹半角近似、榴弹与碎甲弹
     * 不适用（碎甲弹吃的是板法向应力波路径，倾角削弱另走崩落账）。
     * 具体口径见 {@link AmmoBehavior#equivalentThicknessMm}。
     */
    public static float equivalentThicknessMm(AmmoSpec a, float armorMm, float angleFromNormalDeg) {
        if (a == null || a.kind == null) {
            return armorMm;
        }
        return AmmoBehaviors.of(a.kind).equivalentThicknessMm(a, null, armorMm, angleFromNormalDeg);
    }

    /**
     * 真转正口径：{@code turnAppliedGeometrically = true} 表示入射角是弹体被逐层
     * 真拧过之后的真实角度，行为层不再把归正能力当折扣减一遍（P2 逐层真转正走这条）。
     */
    public static float equivalentThicknessMm(AmmoSpec a, float armorMm,
                                              float angleFromNormalDeg,
                                              boolean turnAppliedGeometrically) {
        if (a == null || a.kind == null) {
            return armorMm;
        }
        return AmmoBehaviors.of(a.kind).equivalentThicknessMm(
                a, null, armorMm, angleFromNormalDeg, turnAppliedGeometrically);
    }

    /** 兼容旧签名：走默认弹。 */
    public static float equivalentThicknessMm(RigSpec rig, float armorMm, float angleFromNormalDeg) {
        return equivalentThicknessMm(rig.defaultAmmo(), armorMm, angleFromNormalDeg);
    }

    /**
     * 某弹种下，材料的等效厚度系数（1.0 = 轧制均质钢）。
     *
     * 弹种为 null（老路径没写弹种）或材料为 null 时恒 1.0——保证不写新字段的
     * 老 rig 走的分支与旧实现逐位相同。
     */
    public static float materialFactor(AmmoSpec a, ArmorMaterial m) {
        if (m == null || a == null || a.kind == null) {
            return 1f;
        }
        return AmmoBehaviors.of(a.kind).materialFactor(a, m);
    }

    /**
     * 单层的等效厚度 mm：**先按材料折成钢当量，再走 cos 律**（含转正 / HEAT 半角）。
     *
     * 顺序不能颠倒：材料决定"同样厚度算多少钢"，倾角决定"这份钢被斜着打要加多少厚"，
     * 两件事互不相干。RHA 时系数 1.0，等价于旧口径。
     */
    public static float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m,
                                              float armorMm, float angleFromNormalDeg) {
        float steelEq = armorMm * materialFactor(a, m);
        return equivalentThicknessMm(a, steelEq, angleFromNormalDeg);
    }

    /** 材料版 + 真转正口径（{@code turnAppliedGeometrically} 见上面的重载）。 */
    public static float equivalentThicknessMm(AmmoSpec a, ArmorMaterial m,
                                              float armorMm, float angleFromNormalDeg,
                                              boolean turnAppliedGeometrically) {
        float steelEq = armorMm * materialFactor(a, m);
        return equivalentThicknessMm(a, steelEq, angleFromNormalDeg, turnAppliedGeometrically);
    }

    /**
     * 间隙（空气间隔）对弹体的衰减系数（1.0 = 不衰减）。
     *
     * 只有化学能弹吃这条：金属射流穿过空气间隔会被拉伸、离散，穿透力掉一截——
     * 间隙装甲正是靠这个挡破甲弹。动能弹是一整块弹体在空气里飞，空气拦不住它，
     * 所以恒 1.0（薄面板失去背板支撑导致的抗弹下降，由"面板 + 厚背板"的层材选择体现，
     * 不在这里重复扣速度）。
     *
     * 标定值：现实定性是"射流在十倍口径级的间隔内衰减可观、再拉大趋缓"，
     * 这里取 300 mm 间隔保留 65%、线性插值、封顶，标在常量里便于核对。
     */
    public static float gapAttenuation(AmmoSpec a, float gapMm) {
        if (gapMm <= 0f || a == null || a.kind == null) {
            return 1f;
        }
        return AmmoBehaviors.of(a.kind).gapAttenuation(a, gapMm);
    }

    /** 间隙衰减"打满"所需的间隔 mm（标定值：射流离散的工程尺度）。 */
    public static final float GAP_FULL_MM = 300f;

    /** 间隔打满时损失的穿透动能比例（标定值）。 */
    public static final float GAP_MAX_LOSS = 0.35f;

    /** 从炮口按方位/仰角发射（度），用当前装填的弹种。 */
    public void fire(float azimuthDeg, float elevationDeg) {
        fire(azimuthDeg, elevationDeg, this.ammo);
    }

    /** 从炮口按方位/仰角发射（度），并指定弹种。 */
    public void fire(float azimuthDeg, float elevationDeg, AmmoSpec shot) {
        this.ammo = shot == null ? rig.defaultAmmo() : shot;
        this.azimuthDeg = azimuthDeg;
        this.elevationDeg = elevationDeg;
        double az = Math.toRadians(azimuthDeg);
        double el = Math.toRadians(elevationDeg);
        float v = this.ammo.speed;
        float horiz = (float) (Math.cos(el) * v);
        vx = (float) (Math.sin(az) * horiz);
        vz = (float) (Math.cos(az) * horiz);
        vy = (float) (Math.sin(el) * v);
        x = 0f;
        y = 0f;
        z = 0f;
        speed = v;
        flightTime = 0f;
        live = true;
    }

    /** 推进一个仿真步长（内部固定 SUBSTEPS 细分，半隐式欧拉，确定性）。 */
    public void step(float dt) {
        if (!live || dt <= 0f) {
            return;
        }
        float h = dt / SUBSTEPS;
        float k = dragFactor(ammo);
        for (int i = 0; i < SUBSTEPS; i++) {
            float v = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
            float kv = k * v;
            vx -= kv * vx * h;
            vy -= (kv * vy + G) * h;
            vz -= kv * vz * h;
            x += vx * h;
            y += vy * h;
            z += vz * h;
            flightTime += h;
        }
        speed = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    /**
     * 解算命中水平距离 rangeM 所需的仰角 deg（割线法 + 夹逼，最多 14 轮，必收敛）。
     * 火控要用它：硬核里炮口不该有"魔法自动抬炮"，抬多少得由弹道算出来。
     */
    public float solveElevationDeg(float rangeM) {
        if (rangeM <= 0f) {
            return 0f;
        }
        float v0sq = ammo.speed * ammo.speed;
        float guess = (float) Math.toDegrees(G * rangeM / (2.0 * v0sq));
        float a = Math.max(0.01f, guess * 0.5f);
        float b = guess * 2f + 0.05f;
        float fa = impactY(a, rangeM);
        float fb = impactY(b, rangeM);
        float best = b;
        for (int i = 0; i < 14; i++) {
            if (Math.abs(fa) < 0.005f) {
                return a;
            }
            if (Math.abs(fb) < 0.005f) {
                return b;
            }
            if (fb == fa) {
                break;
            }
            float c = b - fb * (b - a) / (fb - fa);
            if (c <= 0f) {
                c = (a + b) * 0.5f;
            }
            if (c > rig.elevMax) {
                c = rig.elevMax;
            }
            float fc = impactY(c, rangeM);
            a = b;
            fa = fb;
            b = c;
            fb = fc;
            best = b;
            if (Math.abs(b - a) < 1e-4f) {
                break;
            }
        }
        return best;
    }

    /** 该水平距离上的 {着速 m/s, 飞行时间 s}（默认弹，按解算仰角发射）。 */
    public static float[] speedTimeAtRange(RigSpec rig, float rangeM) {
        return speedTimeAtRange(rig.defaultAmmo(), rig, rangeM);
    }

    /** 该水平距离上的 {着速 m/s, 飞行时间 s}（指定弹种，供火控与自检）。 */
    public static float[] speedTimeAtRange(AmmoSpec a, RigSpec rig, float rangeM) {
        AmmoSpec shot = a == null ? rig.defaultAmmo() : a;
        Ballistics probe = new Ballistics(rig);
        probe.load(shot);
        float el = probe.solveElevationDeg(rangeM);
        double elRad = Math.toRadians(el);
        float v0 = shot.speed;
        float lvx = (float) (Math.cos(elRad) * v0);
        float lvy = (float) (Math.sin(elRad) * v0);
        float px = 0f;
        float k = dragFactor(shot);
        float h = SimClock.STEP / SUBSTEPS;
        float t = 0f;
        while (px < rangeM && t < MAX_FLIGHT_S) {
            float v = (float) Math.sqrt(lvx * lvx + lvy * lvy);
            float kv = k * v;
            lvx -= kv * lvx * h;
            lvy -= (kv * lvy + G) * h;
            px += lvx * h;
            t += h;
        }
        float v = (float) Math.sqrt(lvx * lvx + lvy * lvy);
        return new float[] { v, t };
    }

    /** 只用于解算：给定仰角飞完 rangeM 时的高度 m（> 0 打高，< 0 打低）。 */
    private float impactY(float elevationDeg, float rangeM) {
        double elRad = Math.toRadians(elevationDeg);
        float v0 = ammo.speed;
        float lvx = (float) (Math.cos(elRad) * v0);
        float lvy = (float) (Math.sin(elRad) * v0);
        float px = 0f;
        float py = 0f;
        float k = dragFactor(ammo);
        float h = SimClock.STEP / SUBSTEPS;
        float t = 0f;
        while (px < rangeM && t < MAX_FLIGHT_S) {
            float v = (float) Math.sqrt(lvx * lvx + lvy * lvy);
            float kv = k * v;
            lvx -= kv * lvx * h;
            lvy -= (kv * lvy + G) * h;
            px += lvx * h;
            py += lvy * h;
            t += h;
        }
        return py;
    }
}
