package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.DamageModel;
import coft.sim.PartKind;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;

/**
 * M3 车内损伤自检：击穿之后，车内发生了什么。
 *
 * 验三件现实的事：
 *   1. 打哪儿坏哪儿 —— 发动机在后、乘员各就各位、左右履带分居两侧，命中点定位到部件；
 *   2. 后果是能力，不是血条 —— 装填手没了车长顶上（装填变慢）、炮手没了回转腰斩、
 *      炮闩废了彻底不能打、断一条履带还能直行但不能转向；
 *   3. 殉爆与起火是确定性的 —— 弹药架吃够后效就殉爆，油箱吃够就起火，
 *      不掷骰子，回放一定复现。
 */
public final class M3DamageSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 大后效着速：500 m/s 打 1 mm 薄板，整发弹动能几乎全灌进车里。 */
    private static final float V_BIG = 500f;
    /** 小后效着速：同样着速打 45 mm 临界板，刚够钻孔，车内没多少东西可伤。 */
    private static final float V_SMALL = 500f;
    /** 小后效用的临界靶厚 mm（接近该着速的穿深能力）。 */
    private static final float ARMOR_EDGE = 45f;

    public static void main(String[] args) {
        testParse();
        testDefaultLayout();
        testLocate();
        testCrew();
        testAmmoDetonation();
        testFuelFire();
        testCapability();
        testCommonSense();
        testDeterminism();
        testBudget();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 车内损伤自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    private static void testParse() {
        System.out.println("\n[1] part 段解析与种类别名");
        RigSpec r = RigParser.parse(rigText(
                "part.0.kind = ENGINE\n"
                        + "part.0.name = 主机\n"
                        + "part.0.x = 0\n"
                        + "part.0.y = -0.2\n"
                        + "part.0.z = -2.0\n"
                        + "part.0.radius = 0.45\n"
                        + "part.0.hpMJ = 0.8\n"
                        + "part.1.kind = ammo\n"
                        + "part.1.x = 0.4\n"
                        + "part.1.y = -0.2\n"
                        + "part.1.z = 0\n"));
        check("显式 part 段覆盖默认布局（2 个部件）", r.partCount == 2, "实际 " + r.partCount);
        check("kind = ENGINE", r.part[0].kind == PartKind.ENGINE);
        check("name = 主机", "主机".equals(r.part[0].name));
        check("z = -2.0（后部）", close(r.part[0].z, -2f, 1e-4f), "实际 " + r.part[0].z);
        check("kind 别名 ammo → AMMO_RACK", r.part[1].kind == PartKind.AMMO_RACK);
        check("未写 radius/hpMJ 时有默认值", r.part[1].radius > 0f && r.part[1].hpMJ > 0f);
        check("未知 part 字段计入 unknownFields 而非报错",
                RigParser.parse(rigText("part.0.kind = ENGINE\npart.0.zzz = 1\n")).unknownFields >= 1);

        check("kind = warpdrive 被拒", parseFails(rigText("part.0.kind = warpdrive\n")));
        check("part.99 下标越界被拒", parseFails(rigText("part.99.kind = ENGINE\n")));
        check("radius = 0 被拒", parseFails(rigText("part.0.kind = ENGINE\npart.0.radius = 0\n")));
        check("hpMJ = -1 被拒", parseFails(rigText("part.0.kind = ENGINE\npart.0.hpMJ = -1\n")));
    }

    private static void testDefaultLayout() {
        System.out.println("\n[2] 不写 part 段时的默认布局：位置得像台真车");
        RigSpec r = RigParser.parse(rigText(""));
        check("部件数 ≥ 15（现实中坦内部要害数量级）", r.partCount >= 15, "实际 " + r.partCount);
        check("四个乘员席位齐全",
                hasKind(r, PartKind.CREW_DRIVER) && hasKind(r, PartKind.CREW_GUNNER)
                        && hasKind(r, PartKind.CREW_LOADER) && hasKind(r, PartKind.CREW_COMMANDER));

        int eng = indexOf(r, PartKind.ENGINE, 0);
        int trs = indexOf(r, PartKind.TRANSMISSION, 0);
        int drv = indexOf(r, PartKind.CREW_DRIVER, 0);
        int ammo = indexOf(r, PartKind.AMMO_RACK, 0);
        int ring = indexOf(r, PartKind.TURRET_RING, 0);
        check("发动机在车体后部（z < 0）", r.part[eng].z < 0f, "z = " + r.part[eng].z);
        check("变速箱在发动机前方（-hullL/2 < z < 0）",
                r.part[trs].z < 0f && r.part[trs].z > r.part[eng].z,
                String.format("变速箱 z = %.2f，发动机 z = %.2f", r.part[trs].z, r.part[eng].z));
        check("驾驶员在车体前部（z > 0）", r.part[drv].z > 0f, "z = " + r.part[drv].z);
        check("弹药架在车体中心线以下（y < 0）", r.part[ammo].y < 0f, "y = " + r.part[ammo].y);
        check("炮塔环在中心线以上（y > 0）", r.part[ring].y > 0f, "y = " + r.part[ring].y);

        int left = 0;
        int right = 0;
        for (int i = 0; i < r.partCount; i++) {
            if (r.part[i].kind == PartKind.TRACK) {
                if (r.part[i].x > 0f) {
                    right++;
                } else {
                    left++;
                }
            }
        }
        check("履带分居左右两侧（每侧 ≥ 2 片）", left >= 2 && right >= 2,
                "左 " + left + " / 右 " + right);
    }

    private static void testLocate() {
        System.out.println("\n[3] 命中定位：打哪儿算哪儿");
        RigSpec r = RigParser.parse(rigText(""));
        DamageModel dm = new DamageModel(r);
        int eng = indexOf(r, PartKind.ENGINE, 0);
        check("打发动机中心 → 命中发动机",
                dm.nearestPartIndex(r.part[eng].x, r.part[eng].y, r.part[eng].z) == eng);

        int drv = indexOf(r, PartKind.CREW_DRIVER, 0);
        check("打驾驶员席位 → 命中驾驶员",
                dm.nearestPartIndex(r.part[drv].x, r.part[drv].y, r.part[drv].z) == drv);

        check("车体外部 100 m 处 → 过穿（-1）", dm.nearestPartIndex(0f, 0f, 100f) == -1);

        DamageModel.HitEvent ev = dm.applyHit(0f, 0f, 100f, hitAt(r, V_BIG, 1f));
        check("过穿事件不伤任何东西", ev.partIndex == -1 && !ev.partDestroyed && ev.overflowMJ > 0f);
        check("过穿仍计一次车内解算（车确实被打穿了）", dm.hitsTaken() == 1, "实际 " + dm.hitsTaken());
    }

    private static void testCrew() {
        System.out.println("\n[4] 乘员：0.03 MJ 就失能，这就是人体和钢的区别");
        RigSpec r = RigParser.parse(rigText(""));
        DamageModel dm = new DamageModel(r);
        int drv = indexOf(r, PartKind.CREW_DRIVER, 0);
        ShellHit hit = hitAt(r, V_BIG, 1f);
        DamageModel.HitEvent ev = dm.applyHit(r.part[drv].x, r.part[drv].y, r.part[drv].z, hit);
        System.out.println("       " + ev.describe() + String.format("（后效 %.3f MJ）", hit.residualEnergyMJ));
        check("驾驶员失能", dm.isDead(drv));
        check("命中计数 +1", dm.hitsTaken() == 1);
        check("整车未报废（打个驾驶员不等于整车没了）", !dm.destroyed());
        check("吸收的能量 = 后效能量", close(dm.energyAbsorbedMJ(), hit.residualEnergyMJ, 1e-4f));
    }

    private static void testAmmoDetonation() {
        System.out.println("\n[5] 弹药架：吃够后效就殉爆，不够就只是坏个架子");
        RigSpec r = RigParser.parse(rigText(""));
        int ammo = indexOf(r, PartKind.AMMO_RACK, 0);

        DamageModel weak = new DamageModel(r);
        ShellHit small = hitAt(r, V_SMALL, ARMOR_EDGE);
        DamageModel.HitEvent ev1 = weak.applyHit(r.part[ammo].x, r.part[ammo].y, r.part[ammo].z, small);
        System.out.printf("       小后效 %.3f MJ（门槛 %.1f MJ）：%s%n",
                small.residualEnergyMJ, DamageModel.AMMO_DETONATE_MJ, ev1.describe());
        check("后效不足 → 不殉爆", !ev1.ammoDetonated && !weak.destroyed());
        check("弹药架仍受损（耐久下降）", weak.hpOf(ammo) < r.part[ammo].hpMJ);

        DamageModel strong = new DamageModel(r);
        ShellHit big = hitAt(r, V_BIG, 1f);
        DamageModel.HitEvent ev2 = strong.applyHit(r.part[ammo].x, r.part[ammo].y, r.part[ammo].z, big);
        System.out.printf("       大后效 %.3f MJ：%s%n", big.residualEnergyMJ, ev2.describe());
        check("后效够 → 殉爆", ev2.ammoDetonated);
        check("殉爆 → 整车报废", strong.destroyed());
        check("殉爆 → 所有能力归零", strong.mobilityFactor() == 0f && strong.turretRateFactor() == 0f
                && !strong.canFire() && strong.enginePowerFactor() == 0f);
        check("报废后不再受理命中", strong.applyHit(0f, 0f, -1.8f, big).partIndex == -1);
    }

    private static void testFuelFire() {
        System.out.println("\n[6] 油箱：起火后有 25 s 处置窗口，灭火器每车一次");
        RigSpec r = RigParser.parse(rigText(""));
        int fuel = indexOf(r, PartKind.FUEL_TANK, 0);
        ShellHit big = hitAt(r, V_BIG, 1f);

        DamageModel burn = new DamageModel(r);
        DamageModel.HitEvent ev = burn.applyHit(r.part[fuel].x, r.part[fuel].y, r.part[fuel].z, big);
        check("后效够 → 起火", ev.fuelIgnited && burn.isBurning());
        check("起火当时整车未报废", !burn.destroyed());
        for (int i = 0; i < 520; i++) {
            burn.step(0.05f);
        }
        check("烧到 25 s → 整车报废", burn.destroyed(), "已烧 " + burn.burnSec() + " s");

        DamageModel save = new DamageModel(r);
        save.applyHit(r.part[fuel].x, r.part[fuel].y, r.part[fuel].z, big);
        check("第一次灭火成功", save.extinguish() && !save.isBurning());
        for (int i = 0; i < 1000; i++) {
            save.step(0.05f);
        }
        check("灭火后烧不毁", !save.destroyed());
        check("灭火器每车只有一次", !save.extinguish());
    }

    private static void testCapability() {
        System.out.println("\n[7] 后果折算成能力倍率");
        RigSpec r = RigParser.parse(rigText(""));
        ShellHit big = hitAt(r, V_BIG, 1f);

        DamageModel d1 = new DamageModel(r);
        int eng = indexOf(r, PartKind.ENGINE, 0);
        ShellHit mid = hitAt(r, V_SMALL, ARMOR_EDGE);
        d1.applyHit(r.part[eng].x, r.part[eng].y, r.part[eng].z, mid);
        float expect = (r.part[eng].hpMJ - mid.residualEnergyMJ) / r.part[eng].hpMJ;
        System.out.printf("       发动机吃 %.3f MJ / 耐久 %.2f MJ → 功率 %.3f%n",
                mid.residualEnergyMJ, r.part[eng].hpMJ, d1.enginePowerFactor());
        check("发动机功率 = 剩余耐久比例", close(d1.enginePowerFactor(), expect, 1e-3f),
                "实际 " + d1.enginePowerFactor() + " 期望 " + expect);

        DamageModel d2 = new DamageModel(r);
        int loader = indexOf(r, PartKind.CREW_LOADER, 0);
        d2.applyHit(r.part[loader].x, r.part[loader].y, r.part[loader].z, big);
        check("装填手阵亡 → 装填 ×1.6（车长接替）",
                close(d2.reloadTimeFactor(), DamageModel.LOADER_DEAD_RELOAD_MUL, 1e-4f),
                "实际 " + d2.reloadTimeFactor());
        check("装填手阵亡仍能装填、仍能击发", d2.canReload() && d2.canFire());

        DamageModel d3 = new DamageModel(r);
        int gunner = indexOf(r, PartKind.CREW_GUNNER, 0);
        d3.applyHit(r.part[gunner].x, r.part[gunner].y, r.part[gunner].z, big);
        check("炮手阵亡 → 回转腰斩",
                close(d3.turretRateFactor(), DamageModel.GUNNER_DEAD_TURRET_MUL, 1e-4f),
                "实际 " + d3.turretRateFactor());

        // 群里其它乘员在同一发里会被碎片带走，所以单独用一台"只有车长"的车验岗位独立性
        RigSpec solo = RigParser.parse(rigText("part.0.kind = COMMANDER\npart.0.x = 0\n"
                + "part.0.y = 0\npart.0.z = 0\n"));
        DamageModel d4 = new DamageModel(solo);
        d4.applyHit(0f, 0f, 0f, hitAt(solo, V_BIG, 1f));
        check("车长阵亡不拖慢回转与装填（各岗独立）",
                close(d4.turretRateFactor(), 1f, 1e-4f) && close(d4.reloadTimeFactor(), 1f, 1e-4f),
                d4.summary());

        DamageModel d5 = new DamageModel(r);
        int breech = indexOf(r, PartKind.GUN_BREECH, 0);
        d5.applyHit(r.part[breech].x, r.part[breech].y, r.part[breech].z, big);
        check("炮闩报废 → 不能击发", !d5.canFire());
        check("炮闩报废 → 装填时间正无穷", Float.isInfinite(d5.reloadTimeFactor()));

        DamageModel d6 = new DamageModel(r);
        int optics = indexOf(r, PartKind.OPTICS, 0);
        d6.applyHit(r.part[optics].x, r.part[optics].y, r.part[optics].z, big);
        check("观瞄报废 → 散布放大到 0.4°", close(d6.aimSpreadDeg(), 0.4f, 1e-4f),
                "实际 " + d6.aimSpreadDeg());

        DamageModel d7 = new DamageModel(r);
        int track = indexOf(r, PartKind.TRACK, 1);
        d7.applyHit(r.part[track].x, r.part[track].y, r.part[track].z, big);
        System.out.printf("       断一侧履带 → 机动 %.3f（%s）%n", d7.mobilityFactor(), d7.summary());
        check("断一条履带 → 该侧判为断", d7.rightTrackBroken() != d7.leftTrackBroken());
        check("断一条履带 → 还能走直线（倍率 0.6 × 履带剩余耐久）",
                close(d7.mobilityFactor(), 0.6f * (1.25f / 1.5f), 1e-3f),
                "实际 " + d7.mobilityFactor());
        check("断一条履带 ≠ 不能行驶", d7.canDrive());

        int other = indexOf(r, PartKind.TRACK, 0);
        d7.applyHit(r.part[other].x, r.part[other].y, r.part[other].z, big);
        if (d7.rightTrackBroken() != d7.leftTrackBroken()) {
            // 第一次可能打在同一侧，补一刀另一侧
            d7.applyHit(r.part[other].x * -1f, r.part[other].y, r.part[other].z, big);
        }
        check("两侧履带都断 → 停车", close(d7.mobilityFactor(), 0f, 1e-4f)
                && !d7.canDrive(), "实际 " + d7.mobilityFactor());
    }

    private static void testCommonSense() {
        System.out.println("\n[8] 常识边界");
        RigSpec r = RigParser.parse(rigText(""));
        DamageModel dm = new DamageModel(r);
        ShellHit noPen = ShellHit.resolve(r, 700f, 300f, 0f);
        check("参考：300 mm 靶打不穿", !noPen.penetrated, noPen.describe());
        DamageModel.HitEvent ev = dm.applyHit(0f, -0.2f, -1.8f, noPen);
        check("未穿 → 车内零后效", ev.partIndex == -1 && dm.hitsTaken() == 0);
        check("完好车初始能力全满",
                close(dm.enginePowerFactor(), 1f, 1e-4f) && close(dm.mobilityFactor(), 1f, 1e-4f)
                        && close(dm.turretRateFactor(), 1f, 1e-4f) && dm.canFire()
                        && close(dm.reloadTimeFactor(), 1f, 1e-4f));
    }

    private static void testDeterminism() {
        System.out.println("\n[9] 确定性：同输入两台车结果逐位一致（回放可复现）");
        RigSpec r = RigParser.parse(rigText(""));
        DamageModel a = new DamageModel(r);
        DamageModel b = new DamageModel(r);
        ShellHit big = hitAt(r, V_BIG, 1f);
        for (int i = 0; i < r.partCount; i++) {
            a.applyHit(r.part[i].x, r.part[i].y, r.part[i].z, big);
            b.applyHit(r.part[i].x, r.part[i].y, r.part[i].z, big);
        }
        boolean same = true;
        for (int i = 0; i < r.partCount; i++) {
            same &= a.hpOf(i) == b.hpOf(i) && a.isDead(i) == b.isDead(i);
        }
        check("打遍全部件后逐位一致", same);
        check("summary 一致", a.summary().equals(b.summary()));
        System.out.println("       " + a.summary());
    }

    private static void testBudget() {
        System.out.println("\n[10] 每次击穿的车内解算 CPU 预算");
        RigSpec r = RigParser.parse(rigText(""));
        DamageModel dm = new DamageModel(r);
        ShellHit big = hitAt(r, V_BIG, 1f);
        int n = 20 * r.partCount;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            dm.applyHit(r.part[i % r.partCount].x, r.part[i % r.partCount].y,
                    r.part[i % r.partCount].z, big);
        }
        long ns = System.nanoTime() - t0;
        double perHitUs = ns / 1e3 / n;
        System.out.printf("       %d 次解算 = %.3f ms，单次 %.2f µs%n", n, ns / 1e6, perHitUs);
        check("单次 ≤ 20 µs（每帧命中数极少，可忽略）", perHitUs <= 20.0, "实际 " + perHitUs);
    }

    // ---- 基础设施 ----

    private static ShellHit hitAt(RigSpec rig, float speedMps, float armorMm) {
        return ShellHit.resolve(rig, speedMps, armorMm, 0f);
    }

    private static boolean hasKind(RigSpec r, PartKind k) {
        return indexOf(r, k, 0) >= 0;
    }

    private static int indexOf(RigSpec r, PartKind k, int nth) {
        int seen = 0;
        for (int i = 0; i < r.partCount; i++) {
            if (r.part[i].kind == k) {
                if (seen == nth) {
                    return i;
                }
                seen++;
            }
        }
        return -1;
    }

    private static String rigText(String extra) {
        return "hullL = 6.5\n"
                + "hullW = 3.0\n"
                + "hullH = 1.8\n"
                + "mass = 30400\n"
                + "power = 500\n"
                + "maxSpeedFwd = 15.5\n"
                + "maxSpeedRev = 5.2\n"
                + "trackForce = 185000\n"
                + "brakeForce = 120000\n"
                + "springK = 310000\n"
                + "damperC = 42000\n"
                + "travelMax = 0.28\n"
                + "frictionStatic = 1.1\n"
                + "frictionSlide = 0.7\n"
                + "comHeight = 0.92\n"
                + "turretRate = 24\n"
                + "turretAccelDeg = 40\n"
                + "elevMin = -8\n"
                + "elevMax = 20\n"
                + "elevRate = 10\n"
                + "elevAccelDeg = 20\n"
                + "stabilizer = 1\n"
                + "muzzleSpeed = 792\n"
                + "shellMass = 6.8\n"
                + "caliber = 75\n"
                + "shellDragCd = 0.30\n"
                + "penCoeff = 1.0\n"
                + "normalGainDeg = 5\n"
                + extra;
    }

    private static boolean parseFails(String text) {
        try {
            RigParser.parse(text);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static void check(String name, boolean ok) {
        check(name, ok, null);
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [通过] " + name);
        } else {
            fail++;
            String msg = name + (detail == null ? "" : " -> " + detail);
            failures.add(msg);
            System.out.println("  [失败] " + msg);
        }
    }

    private static boolean close(float a, float b, float tol) {
        return Math.abs(a - b) <= tol;
    }

    private M3DamageSelfTest() { }
}
