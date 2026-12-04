package coft.sim;

/**
 * 一次"弹打车身"的完整解算：先定位打中了哪块装甲板，再算入射角，最后交给
 * {@link ShellHit} 判穿透。
 *
 * 这一步把 M3 火力从"弹打靶"补成"弹打车"：
 *   之前 —— ShellHit.resolve(rig, 着速, armorMm, angle) 里那块装甲的厚度和倾角
 *           是调用方随手传的，车自己不带装甲数据，打谁都是同一块靶；
 *   现在 —— 车带着自己的 {@link ArmorPlateSpec} 表，命中点一进去，厚度与倾角
 *           从表里如实取出，同一门炮打 M4 首上和打侧后是两个结果。
 *
 * 入射角的定义与 {@link ShellHit} 一致：**弹道方向与板面法线的夹角**。
 * 于是"正前方水平打 56° 首上"自然算出 56° 入射角，等效厚度随之加厚——
 * 倾角的现实意义（让弹走更长的路、更容易被弹飞）不需要额外编规则。
 *
 * 坐标是**车体局部系**（x 右、y 上、z 前），与 part / armor 段同一套原点。
 * 世界系到局部系的换算由调用方（rig 位姿）负责，本类不碰位姿。
 *
 * 还没做的：弹丸击穿一层后继续飞、打第二块板——那是"弹道穿车"，属于 M4 的事，
 * 这里一发一判，不提前揉进来。
 */
public final class ArmorHit {

    /** 命中点判定容差 m：车体外壳点常正好压在板盒面上，不吃容差会误判到邻板。 */
    public static final float PLATE_TOL = 0.08f;

    /** 出事的车。 */
    public final RigSpec rig;
    /** 命中的板下标（-1 表示 rig 没有装甲数据）。 */
    public final int plateIndex;
    /** 命中的板。 */
    public final ArmorPlateSpec plate;

    /** 命中点（车体局部系）m。 */
    public final float px;
    public final float py;
    public final float pz;

    /** 命中点是否真落在该板几何盒内（false = 附近兜底取的最近板）。 */
    public final boolean insidePlate;
    /** 弹道是否从板的外侧打进来（false = 从背面，如从车内往外打）。 */
    public final boolean fromOutside;

    /** 入射角 deg（弹道方向与板面法线夹角，0 = 正打）。 */
    public final float angleFromNormalDeg;
    /** 穿透解算结果。 */
    public final ShellHit hit;

    private ArmorHit(RigSpec rig, int plateIndex, ArmorPlateSpec plate,
                     float px, float py, float pz, boolean insidePlate, boolean fromOutside,
                     float angle, ShellHit hit) {
        this.rig = rig;
        this.plateIndex = plateIndex;
        this.plate = plate;
        this.px = px;
        this.py = py;
        this.pz = pz;
        this.insidePlate = insidePlate;
        this.fromOutside = fromOutside;
        this.angleFromNormalDeg = angle;
        this.hit = hit;
    }

    /** 打一发：着速 speedMps，命中车体局部点 (px,py,pz)，弹道方向 (dx,dy,dz)（会被归一化）。 */
    public static ArmorHit resolve(RigSpec rig, float speedMps,
                                   float px, float py, float pz,
                                   float dx, float dy, float dz) {
        return resolve(rig, rig.defaultAmmo(), speedMps, px, py, pz, dx, dy, dz);
    }

    /** 打一发（指定弹种）：弹种的破甲机理与转正系数决定最终穿深与等效厚度。 */
    public static ArmorHit resolve(RigSpec rig, AmmoSpec a, float speedMps,
                                   float px, float py, float pz,
                                   float dx, float dy, float dz) {
        return resolve(rig, a, speedMps, px, py, pz, dx, dy, dz, 0f, 0f, 0f);
    }

    /** 炮塔角感知版：TURRET_* / GUN_MANTLET 板按炮塔角绕枢轴旋转后再定位。 */
    public static ArmorHit resolve(RigSpec rig, AmmoSpec a, float speedMps,
                                   float px, float py, float pz,
                                   float dx, float dy, float dz,
                                   float turretYawDeg, float pivotX, float pivotZ) {
        if (rig == null) {
            throw new IllegalArgumentException("rig 为 null：没有车就没有装甲");
        }
        if (rig.armorCount <= 0) {
            throw new IllegalStateException("rig 没有装甲板数据：先调 defaultArmor() 或写 armor 段");
        }

        int idx = locate(rig, px, py, pz, turretYawDeg, pivotX, pivotZ);
        ArmorPlateSpec p = rig.armorAt(idx);
        float[] tp = new float[3];
        float[] td = new float[3];
        plateLocal(p, px, py, pz, dx, dy, dz, turretYawDeg, pivotX, pivotZ, tp, td);
        boolean inside = p.contains(tp[0], tp[1], tp[2], PLATE_TOL);

        // 弹道方向归一化（零向量当正打处理，不抛——调用方偶尔会传个零向量表示"正面命中"）
        float len = (float) Math.sqrt(td[0] * td[0] + td[1] * td[1] + td[2] * td[2]);
        float ux = 0f, uy = 0f, uz = 0f;
        if (len > 1e-6f) {
            ux = td[0] / len;
            uy = td[1] / len;
            uz = td[2] / len;
        } else {
            uy = -1f;   // 零向量：按"从天而降正打顶甲"的退化情形处理，角度自然算到法线上
        }

        float[] n = new float[3];
        p.normal(n);
        float dot = ux * n[0] + uy * n[1] + uz * n[2];
        float c = Math.min(1f, Math.abs(dot));
        float angle = (float) Math.toDegrees(Math.acos(c));

        ShellHit h;
        if (Ricochet.rollsOff(p, a, angle)) {
            // 角度太大，弹体在板面上滑走——判定优先级高于厚度比较：
            // 现实里"打得穿却被弹飞"就是这种情况，不能拿等效厚度去覆盖它。
            h = ShellHit.ricochet(a, speedMps, p.thicknessMm, angle);
        } else {
            h = ShellHit.resolve(a, speedMps, p.thicknessMm, angle);
        }
        // 弹道方向与"朝外法线"反向 = 从车外打进来；同向 = 从车内往外打
        return new ArmorHit(rig, idx, p, px, py, pz, inside, dot < 0f, angle, h);
    }

    /**
     * 命中点定位：先找盒内含命中点的板（多块重叠时取中心最近的那块），
     * 一块都没含（打在车外一点点）就取最近的板兜底——口径 75 mm 的弹不会
     * 因为差 3 cm 就判"没打中车"。
     */
    public static int locate(RigSpec rig, float px, float py, float pz) {
        return locate(rig, px, py, pz, 0f, 0f, 0f);
    }

    /** 炮塔角感知的板定位：只有 turretMounted() 的板做逆变换。 */
    public static int locate(RigSpec rig, float px, float py, float pz,
                             float turretYawDeg, float pivotX, float pivotZ) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        float[] tp = new float[3];
        float[] td = new float[3];
        for (int i = 0; i < rig.armorCount; i++) {
            ArmorPlateSpec p = rig.armorAt(i);
            plateLocal(p, px, py, pz, 0f, 0f, 0f, turretYawDeg, pivotX, pivotZ, tp, td);
            if (p.contains(tp[0], tp[1], tp[2], PLATE_TOL)) {
                float d = p.centerDistance(tp[0], tp[1], tp[2]);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
        }
        if (best >= 0) {
            return best;
        }
        for (int i = 0; i < rig.armorCount; i++) {
            ArmorPlateSpec p = rig.armorAt(i);
            plateLocal(p, px, py, pz, 0f, 0f, 0f, turretYawDeg, pivotX, pivotZ, tp, td);
            float d = p.boxDistance(tp[0], tp[1], tp[2]);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /** 世界/车体局部点与方向 -> 某块板的局部系（炮塔板绕枢轴逆旋转）。 */
    private static void plateLocal(ArmorPlateSpec p, float px, float py, float pz,
                                   float dx, float dy, float dz,
                                   float yawDeg, float pivotX, float pivotZ,
                                   float[] outP, float[] outD) {
        if (!p.turretMounted() || yawDeg == 0f) {
            outP[0] = px; outP[1] = py; outP[2] = pz;
            outD[0] = dx; outD[1] = dy; outD[2] = dz;
            return;
        }
        double a = Math.toRadians(-yawDeg);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        float rx = px - pivotX, rz = pz - pivotZ;
        outP[0] = c * rx - s * rz + pivotX;
        outP[1] = py;
        outP[2] = s * rx + c * rz + pivotZ;
        outD[0] = c * dx - s * dz;
        outD[1] = dy;
        outD[2] = s * dx + c * dz;
    }

    /** 人话结果，供日志与自检输出。 */
    public String describe() {
        String where = plate.label() + "（" + plate.thicknessMm + " mm @ " + plate.slopeDeg
                + "° 倾、" + String.format("%.0f", angleFromNormalDeg) + "° 入射）";
        String note = insidePlate ? "" : "，命中点略在车外，按最近板判定";
        return where + note + " → " + hit.describe();
    }

    /** 这一发打进去之后车内该不该有后效：只有击穿才有。 */
    public boolean shouldDamageCrew() {
        return hit.penetrated;
    }
}
