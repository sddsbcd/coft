package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoKind;
import coft.sim.AmmoSpec;
import coft.sim.ArmorHit;
import coft.sim.ArmorPlateSpec;
import coft.sim.Ballistics;
import coft.sim.DamageModel;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;

/**
 * M3 装甲自检：车自己带装甲数据之后，"弹打车"是不是按现实走。
 *
 * 验四件现实的事：
 *   1. 数据照现实填 —— M4A3(75) 的首上 51 mm @ 56°、侧甲 38 mm、炮塔正面 76 mm @ 30°、
 *      顶甲 19 mm、底甲 13 mm，一条条钉死，谁把它改成"手感值"这里就红；
 *   2. 打哪儿算哪儿 —— 命中点定位到正确的装甲分区，法线方向决定入射角，
 *      正打侧甲是 0°、正打首上是 56°（倾角自动生效，不需要额外规则）；
 *   3. 大倾角真的有用 —— 同一门炮，打 56° 首上的等效厚度被抬到远超 51 mm，
 *      而打侧甲只有 38 mm；顶甲从水平方向根本打不到（等效厚度极大）；
 *   4. 分弹种 —— HEAT 吃倾角弱（半角近似）、榴弹不看等效厚度，机理不同不混用。
 */
public final class M3ArmorSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** M4A3(75) 炮口初速 m/s。 */
    private static final float V_MUZZLE = 792f;

    public static void main(String[] args) {
        testParse();
        testDefaultLayout();
        testRealityValues();
        testNormals();
        testLocate();
        testAngle();
        testPenetration();
        testAmmoKind();
        testRealityCompare();
        testDamageLink();
        testFallback();
        testReject();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 装甲自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] armor 段解析 ----

    private static void testParse() {
        System.out.println("\n[1] armor 段解析");
        RigSpec r = RigParser.parse(rigText(
                "armor.0.zone = GLACIS_UPPER\n"
                        + "armor.0.x = 0\n"
                        + "armor.0.y = 0.47\n"
                        + "armor.0.z = 2.79\n"
                        + "armor.0.hw = 1.47\n"
                        + "armor.0.hh = 0.43\n"
                        + "armor.0.hd = 0.46\n"
                        + "armor.0.thicknessMm = 51\n"
                        + "armor.0.slopeDeg = 56\n"
                        + "armor.0.facingDeg = 0\n"));
        check("显式 armor 段覆盖默认布局（1 块）", r.armorCount == 1, "实际 " + r.armorCount);
        check("zone = GLACIS_UPPER", "GLACIS_UPPER".equals(r.armor[0].zone));
        check("thicknessMm = 51", close(r.armor[0].thicknessMm, 51f, 1e-4f));
        check("slopeDeg = 56", close(r.armor[0].slopeDeg, 56f, 1e-4f));
        check("facingDeg = 0", close(r.armor[0].facingDeg, 0f, 1e-4f));
        check("几何半尺寸入位", close(r.armor[0].hw, 1.47f, 1e-4f) && close(r.armor[0].hd, 0.46f, 1e-4f));

        RigSpec alias = RigParser.parse(rigText("armor.0.zone = SIDE\narmor.0.thickness = 38\n"));
        check("字段别名 thickness → thicknessMm", close(alias.armor[0].thicknessMm, 38f, 1e-4f));

        RigSpec bare = RigParser.parse(rigText("armor.0.zone = SIDE\n"));
        check("只写 zone 时其余字段有默认值",
                bare.armor[0].thicknessMm > 0f && bare.armor[0].hw > 0f);

        RigSpec unk = RigParser.parse(rigText("armor.0.zone = SIDE\narmor.0.zzz = 1\n"));
        check("未知 armor 字段计入 unknownFields 而非报错", unk.unknownFields >= 1);
    }

    // ---- [2] 默认布局 ----

    private static void testDefaultLayout() {
        System.out.println("\n[2] 默认布局（不写 armor 段）");
        RigSpec r = RigParser.parse(rigText(""));
        check("默认布局有 13 块装甲板", r.armorCount == 13, "实际 " + r.armorCount);
        check("车体正面分区齐全",
                plate(r, "GLACIS_UPPER") != null && plate(r, "GLACIS_LOWER") != null);
        check("两侧分区齐全",
                plate(r, "HULL_SIDE_L") != null && plate(r, "HULL_SIDE_R") != null);
        check("顶底后分区齐全",
                plate(r, "HULL_TOP") != null && plate(r, "HULL_BOTTOM") != null
                        && plate(r, "HULL_REAR") != null);
        check("炮塔分区齐全",
                plate(r, "TURRET_FRONT") != null && plate(r, "TURRET_REAR") != null
                        && plate(r, "TURRET_TOP") != null);
        check("炮盾存在", plate(r, "GUN_MANTLET") != null);
        check("装甲板数不超上限", r.armorCount <= RigSpec.MAX_ARMOR);

        boolean unique = true;
        for (int i = 0; i < r.armorCount && unique; i++) {
            for (int j = 0; j < i; j++) {
                if (r.armor[i].zone.equals(r.armor[j].zone)) {
                    unique = false;
                    break;
                }
            }
        }
        check("区域名不重复（重名会让命中定位无意义）", unique);

        float hy = r.hullH * 0.5f;
        float hz = r.hullL * 0.5f;
        check("首上在车体前上部（z 靠前、y 在中线以上）",
                plate(r, "GLACIS_UPPER").z > 0.7f * hz && plate(r, "GLACIS_UPPER").y > 0f);
        check("首下在首上之下", plate(r, "GLACIS_LOWER").y < plate(r, "GLACIS_UPPER").y);
        check("发动机舱段（后甲）在车尾", plate(r, "HULL_REAR").z < -0.9f * hz);
        check("炮塔在车体顶甲之上", plate(r, "TURRET_FRONT").y > hy);
        check("炮盾比炮塔正面更靠前",
                plate(r, "GUN_MANTLET").z > plate(r, "TURRET_FRONT").z);

        // 换车体尺寸，分区跟着放大，但厚度/倾角不许跟着缩放
        RigSpec big = RigParser.parse(rigText(""));
        big.hullL = 8.45f;
        big.hullW = 3.7f;
        big.hullH = 2.0f;
        big.armorCount = 0;
        big.defaultArmor();
        check("换车体尺寸后分区位置跟着缩放",
                plate(big, "HULL_SIDE_R").x > plate(r, "HULL_SIDE_R").x);
        check("换车体尺寸后厚度不跟着缩放（厚度是现实数据，由车包自己写）",
                close(plate(big, "GLACIS_UPPER").thicknessMm, 51f, 1e-4f));
    }

    // ---- [3] 现实数值钉死 ----

    private static void testRealityValues() {
        System.out.println("\n[3] 现实数值（M4A3(75) 资料值，谁手调谁红）");
        RigSpec r = RigParser.parse(rigText(""));
        checkThk(r, "GLACIS_UPPER", 51f, 56f);
        checkThk(r, "GLACIS_LOWER", 51f, 0f);
        checkThk(r, "HULL_SIDE_R", 38f, 0f);
        checkThk(r, "HULL_SIDE_L", 38f, 0f);
        checkThk(r, "HULL_REAR", 38f, 0f);
        checkThk(r, "HULL_TOP", 19f, 90f);
        checkThk(r, "HULL_BOTTOM", 13f, -90f);
        checkThk(r, "TURRET_FRONT", 76f, 30f);
        checkThk(r, "TURRET_SIDE_R", 51f, 0f);
        checkThk(r, "TURRET_REAR", 51f, 0f);
        checkThk(r, "TURRET_TOP", 25f, 90f);
        checkThk(r, "GUN_MANTLET", 51f, 0f);

        check("侧甲朝向 = 车右（+x，90°）", close(plate(r, "HULL_SIDE_R").facingDeg, 90f, 1e-4f));
        check("左侧甲朝向 = 车左（-x，-90°）", close(plate(r, "HULL_SIDE_L").facingDeg, -90f, 1e-4f));
        check("后甲朝向 = 车尾（-z，180°）", close(plate(r, "HULL_REAR").facingDeg, 180f, 1e-4f));
        check("首上朝向 = 车头（+z，0°）", close(plate(r, "GLACIS_UPPER").facingDeg, 0f, 1e-4f));
        check("顶甲是水平板（slope 90°）", close(plate(r, "HULL_TOP").slopeDeg, 90f, 1e-4f));
        check("首上倾角比首下大（56° vs 0°，这正是 M4 的现实形状）",
                plate(r, "GLACIS_UPPER").slopeDeg > plate(r, "GLACIS_LOWER").slopeDeg + 50f);
        check("炮塔正面比车体侧甲厚（76 vs 38）",
                plate(r, "TURRET_FRONT").thicknessMm > plate(r, "HULL_SIDE_R").thicknessMm);
    }

    // ---- [4] 法线几何 ----

    private static void testNormals() {
        System.out.println("\n[4] 法线几何");
        RigSpec r = RigParser.parse(rigText(""));
        boolean unit = true;
        for (int i = 0; i < r.armorCount; i++) {
            float[] n = new float[3];
            r.armor[i].normal(n);
            float len = (float) Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            if (!close(len, 1f, 1e-4f)) {
                unit = false;
                break;
            }
        }
        check("所有板法线都是单位向量", unit);

        float[] n = new float[3];
        plate(r, "HULL_SIDE_R").normal(n);
        check("右侧甲法线指向 +x", close(n[0], 1f, 1e-4f) && close(n[2], 0f, 1e-4f));

        plate(r, "HULL_TOP").normal(n);
        check("顶甲法线指向 +y（朝天）", close(n[1], 1f, 1e-4f));

        plate(r, "HULL_BOTTOM").normal(n);
        check("底甲法线指向 -y（朝地）", close(n[1], -1f, 1e-4f));

        plate(r, "GLACIS_UPPER").normal(n);
        check("首上法线前倾 56°（y 分量 = sin56°）",
                close(n[1], (float) Math.sin(Math.toRadians(56)), 1e-4f));
        check("首上法线水平分量 = cos56°",
                close(n[2], (float) Math.cos(Math.toRadians(56)), 1e-4f));
    }

    // ---- [5] 命中定位 ----

    private static void testLocate() {
        System.out.println("\n[5] 命中定位（每块板正打，都要认到自己头上）");
        RigSpec r = RigParser.parse(rigText(""));
        int ok = 0;
        for (int i = 0; i < r.armorCount; i++) {
            ArmorPlateSpec p = r.armor[i];
            float[] n = new float[3];
            p.normal(n);
            // 从板中心外侧沿法线反向射入：正打
            ArmorHit h = ArmorHit.resolve(r, V_MUZZLE, p.x, p.y, p.z, -n[0], -n[1], -n[2]);
            if (h.plateIndex == i && h.insidePlate) {
                ok++;
            }
        }
        check("13 块板逐个正打，全部定位正确", ok == r.armorCount,
                "正确 " + ok + " / " + r.armorCount);

        ArmorHit front = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f,
                0f, 0f, 1f);
        check("从正前方平打 → 首上", "GLACIS_UPPER".equals(front.plate.zone),
                "实际 " + front.plate.zone);

        ArmorHit right = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("从右侧平打 → 右侧甲", "HULL_SIDE_R".equals(right.plate.zone),
                "实际 " + right.plate.zone);

        ArmorHit left = ArmorHit.resolve(r, V_MUZZLE, -1.5f, 0f, 0f, 1f, 0f, 0f);
        check("从左侧平打 → 左侧甲", "HULL_SIDE_L".equals(left.plate.zone),
                "实际 " + left.plate.zone);

        ArmorHit rear = ArmorHit.resolve(r, V_MUZZLE, 0f, 0f, -3.25f, 0f, 0f, -1f);
        check("从正后方平打 → 车体后甲", "HULL_REAR".equals(rear.plate.zone),
                "实际 " + rear.plate.zone);

        ArmorHit up = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, -1f, 0f);
        check("从正上方垂直落 → 车体顶甲", "HULL_TOP".equals(up.plate.zone),
                "实际 " + up.plate.zone);

        ArmorHit mantlet = ArmorHit.resolve(r, V_MUZZLE, 0f, 1.206f, 1.08f, 0f, 0f, 1f);
        check("打炮塔正面凸出部 → 炮盾（不是炮塔正面板）",
                "GUN_MANTLET".equals(mantlet.plate.zone), "实际 " + mantlet.plate.zone);
    }

    // ---- [6] 入射角 ----

    private static void testAngle() {
        System.out.println("\n[6] 入射角（由弹道方向与板法线算，倾角自动生效）");
        RigSpec r = RigParser.parse(rigText(""));

        ArmorHit side = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("正打垂直侧甲：入射角 0°", close(side.angleFromNormalDeg, 0f, 0.5f),
                "实际 " + side.angleFromNormalDeg);

        ArmorHit glacis = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        check("正前方平打 56° 首上：入射角 56°（不是 0°）",
                close(glacis.angleFromNormalDeg, 56f, 0.5f), "实际 " + glacis.angleFromNormalDeg);

        ArmorHit lower = ArmorHit.resolve(r, V_MUZZLE, 0f, -0.495f, 2.925f, 0f, 0f, 1f);
        check("正前方平打首下：入射角 0°（垂直板）",
                close(lower.angleFromNormalDeg, 0f, 0.5f), "实际 " + lower.angleFromNormalDeg);

        ArmorHit turret = ArmorHit.resolve(r, V_MUZZLE, 0f, 1.206f, 0.90f, 0f, 0f, 1f);
        check("正前方平打炮塔正面（30°）：入射角 30°",
                close(turret.angleFromNormalDeg, 30f, 0.5f), "实际 " + turret.angleFromNormalDeg);

        ArmorHit top = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, -1f, 0f);
        check("垂直落顶甲：入射角 0°", close(top.angleFromNormalDeg, 0f, 0.5f),
                "实际 " + top.angleFromNormalDeg);

        ArmorHit topFlat = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, 0f, 1f);
        check("水平平打顶甲：入射角 90°（等效厚度会被夹到极大）",
                topFlat.angleFromNormalDeg > 89f, "实际 " + topFlat.angleFromNormalDeg);

        ArmorHit back = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, 1f, 0f, 0f);
        check("从车内往外打（背面命中）角度同样算得出",
                back.insidePlate && !back.fromOutside, "fromOutside=" + back.fromOutside);

        ArmorHit zero = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, 0f, 0f);
        check("零向量方向不抛异常（退化为落顶甲）", Float.isFinite(zero.angleFromNormalDeg));
    }

    // ---- [7] 等效厚度与穿透 ----

    private static void testPenetration() {
        System.out.println("\n[7] 等效厚度与穿透（倾角带来的加厚必须算出来）");
        RigSpec r = RigParser.parse(rigText(""));
        float flat = 51f;
        float expectGlacis = flat / (float) Math.cos(Math.toRadians(56f - 5f));

        ArmorHit glacis = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        check("首上等效厚度 = 51/cos(56-5) ≈ 81 mm",
                close(glacis.hit.equivalentMm, expectGlacis, 0.5f),
                "实际 " + glacis.hit.equivalentMm);
        check("首上等效厚度显著大于名义厚度（倾角真在起作用）",
                glacis.hit.equivalentMm > flat * 1.4f);

        ArmorHit side = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("侧甲正打等效厚度 = 38 mm（垂直板不加厚）",
                close(side.hit.equivalentMm, 38f, 0.5f), "实际 " + side.hit.equivalentMm);

        float pen = Ballistics.penetrationMm(r, V_MUZZLE);
        check("75 mm M61 在 792 m/s 的垂直穿深在现实量级（70~130 mm）",
                pen > 70f && pen < 130f, "实际 " + pen);
        check("打侧甲 38 mm 必然击穿", side.hit.penetrated);
        check("打首下 51 mm 也击穿（等效 51 < 穿深）",
                ArmorHit.resolve(r, V_MUZZLE, 0f, -0.495f, 2.925f, 0f, 0f, 1f).hit.penetrated);

        ArmorHit topFlat = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, 0f, 1f);
        check("水平打不到的顶甲：等效厚度被夹到极大", topFlat.hit.equivalentMm > 150f,
                "实际 " + topFlat.hit.equivalentMm);
        check("水平打不到的顶甲：判未穿", !topFlat.hit.penetrated);

        ArmorHit topDown = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, -1f, 0f);
        check("垂直落顶甲 19 mm：等效 19 mm、击穿", topDown.hit.penetrated
                && close(topDown.hit.equivalentMm, 19f, 0.5f));

        ArmorHit farGlacis = ArmorHit.resolve(r, 400f, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        check("远距着速 400 m/s 打首上：等效厚度不变（厚度是靶的，不是弹的）",
                close(farGlacis.hit.equivalentMm, expectGlacis, 0.5f));
        check("远距着速 400 m/s 打首上：穿深下降", farGlacis.hit.penetrationMm < pen,
                "400 m/s 穿深 " + farGlacis.hit.penetrationMm + " vs 炮口 " + pen);

        ArmorHit farSide = ArmorHit.resolve(r, 400f, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("400 m/s 打侧甲：穿深掉到 38 mm 量级（M61 远距威力衰减，现实如此）",
                farSide.hit.penetrationMm > 30f && farSide.hit.penetrationMm < 50f,
                "实际 " + farSide.hit.penetrationMm);
        ArmorHit midSide = ArmorHit.resolve(r, 600f, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("600 m/s 打侧甲：仍击穿", midSide.hit.penetrated,
                "600 m/s 穿深 " + midSide.hit.penetrationMm);
    }

    // ---- [8] 弹种分派 ----

    private static void testAmmoKind() {
        System.out.println("\n[8] 弹种分派（机理不同，等效厚度算法不同）");
        RigSpec r = RigParser.parse(rigText(""));
        AmmoSpec heat = new AmmoSpec();
        heat.name = "HEAT";
        heat.kind = AmmoKind.HEAT;
        heat.caliber = 75f;
        heat.penCoeff = 1f;

        AmmoSpec he = new AmmoSpec();
        he.name = "HE";
        he.kind = AmmoKind.HE;
        he.caliber = 75f;
        he.penCoeff = 1f;

        ArmorHit apGlacis = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        ArmorHit heatGlacis = ArmorHit.resolve(r, heat, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        ArmorHit heGlacis = ArmorHit.resolve(r, he, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);

        check("HEAT 吃倾角更弱：等效厚度显著低于动能弹",
                heatGlacis.hit.equivalentMm < apGlacis.hit.equivalentMm - 20f,
                "HEAT " + heatGlacis.hit.equivalentMm + " vs 动能弹 " + apGlacis.hit.equivalentMm);
        check("HEAT 等效 = 51/cos(56/2) ≈ 58 mm",
                close(heatGlacis.hit.equivalentMm, 51f / (float) Math.cos(Math.toRadians(28f)), 0.5f),
                "实际 " + heatGlacis.hit.equivalentMm);
        check("榴弹不看等效厚度：原样返回 51 mm",
                close(heGlacis.hit.equivalentMm, 51f, 0.5f),
                "实际 " + heGlacis.hit.equivalentMm);
        check("HEAT 穿深与着速无关（射流不看速度）",
                close(Ballistics.penetrationMm(heat, 800f), Ballistics.penetrationMm(heat, 200f), 0.1f));
        check("HEAT 打 51 mm 首上是击穿（射流硬钻）", heatGlacis.hit.penetrated);
    }

    // ---- [9] 现实对比 ----

    private static void testRealityCompare() {
        System.out.println("\n[9] 现实对比（同一门炮，打不同部位结果必须不同）");
        RigSpec r = RigParser.parse(rigText(""));

        float side = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, -1f, 0f, 0f).hit.equivalentMm;
        float glacis = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f).hit.equivalentMm;
        float lower = ArmorHit.resolve(r, V_MUZZLE, 0f, -0.495f, 2.925f, 0f, 0f, 1f).hit.equivalentMm;
        float turret = ArmorHit.resolve(r, V_MUZZLE, 0f, 1.206f, 0.90f, 0f, 0f, 1f).hit.equivalentMm;

        check("首上比侧甲难打（81 vs 38，比值 > 2）", glacis / side > 2f,
                glacis + " / " + side);
        check("首下比首上好打（垂直的 51 比 56° 的 51 薄）", lower < glacis,
                lower + " vs " + glacis);
        check("炮塔正面比首下难打（76@30 等效 > 51）", turret > lower,
                turret + " vs " + lower);
        check("侧甲是整车最薄的方向之一（打侧翼划算）", side <= lower,
                side + " vs " + lower);

        // 同一块首上，从斜前方打比正前方打更厚
        ArmorHit head = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f, 0f, 0f, 1f);
        float d = 0.5f;
        ArmorHit oblique = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 2.795f,
                d, 0f, (float) Math.sqrt(1 - d * d));
        check("斜着打首上比正打更厚（入射角更大）",
                oblique.hit.equivalentMm > head.hit.equivalentMm,
                oblique.hit.equivalentMm + " vs " + head.hit.equivalentMm);
    }

    // ---- [10] 与车内损伤衔接 ----

    private static void testDamageLink() {
        System.out.println("\n[10] 与车内损伤衔接（击穿才有后效，未穿一滴能量都不给）");
        RigSpec r = RigParser.parse(rigText(""));

        ArmorHit side = ArmorHit.resolve(r, V_MUZZLE, 1.5f, 0f, 0f, -1f, 0f, 0f);
        check("侧甲击穿，后效能量 > 0", side.hit.penetrated && side.hit.residualEnergyMJ > 0f);
        check("击穿判定应该产生车内后效", side.shouldDamageCrew());

        DamageModel dm1 = new DamageModel(r);
        DamageModel.HitEvent ev1 = dm1.applyHit(0.45f, -0.288f, -0.13f, side.hit);
        check("击穿后 applyHit 真的动了车内状态", dm1.hitsTaken() == 1);
        check("弹从右侧甲进来打在弹药架上 → 殉爆（现实里侧翼击穿最致命的一条）",
                ev1.ammoDetonated, "partName=" + ev1.partName + " overflow=" + ev1.overflowMJ);

        DamageModel dm3 = new DamageModel(r);
        DamageModel.HitEvent ev3 = dm3.applyHit(1.4f, 0f, 0f, side.hit);
        check("击穿位置附近没有部件 → 能量如实溢出，不虚报损伤",
                ev3.partIndex < 0 && ev3.overflowMJ > 0f,
                "partIndex=" + ev3.partIndex + " overflow=" + ev3.overflowMJ);

        DamageModel dm2 = new DamageModel(r);
        ArmorHit topFlat = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.9f, 0f, 0f, 0f, 1f);
        check("顶甲未穿", !topFlat.hit.penetrated);
        check("未穿不该有后效", !topFlat.shouldDamageCrew());
        DamageModel.HitEvent ev2 = dm2.applyHit(0f, 0.9f, 0f, topFlat.hit);
        check("未穿时车内状态不变（hitsTaken 仍为 0）", dm2.hitsTaken() == 0);
        check("未穿时不定位任何部件", ev2.partIndex < 0);

        check("describe() 能说人话（含区域名与入射角）",
                side.describe().contains("右侧") && side.describe().contains("入射"));
    }

    // ---- [11] 兜底 ----

    private static void testFallback() {
        System.out.println("\n[11] 兜底（打在车外一点点，仍按最近板判）");
        RigSpec r = RigParser.parse(rigText(""));
        ArmorHit outside = ArmorHit.resolve(r, V_MUZZLE, 0f, 0.468f, 20f, 0f, 0f, 1f);
        check("车外远处的点兜底取到首上（最近板）",
                "GLACIS_UPPER".equals(outside.plate.zone));
        check("判定非盒内（insidePlate = false）", !outside.insidePlate);
        check("兜底时仍能给出角度与穿透结论",
                Float.isFinite(outside.angleFromNormalDeg) && outside.hit != null);

        // P5 座圈接缝：炮塔 FRONT 与 SIDE_R 之间的板缝（x=0.67tr 落在缝里）。
        // 缝由 PLATE_TOL 容差吞入邻板（contains 优先），绝不判成"没打中车"；
        // 若缝大到超出容差则走上面的 boxDistance 最近板兜底——同一语义，两条腿。
        float tr = 0.30f * r.hullW;
        float tz = 0.05f * (r.hullL * 0.5f);
        ArmorHit seam = ArmorHit.resolve(r, V_MUZZLE, 0.67f * tr, 1.0f, tz + 0.60f * tr,
                0f, 0f, 1f);
        check("座圈接缝命中归最近板（炮塔侧板），不判落空",
                "TURRET_SIDE_R".equals(seam.plate.zone), "实际 " + seam.plate.zone);
        check("缝点被板盒容差吞入（inside 有结论，不是没打中）", seam.insidePlate);
        check("接缝命中同样给出角度与穿透结论",
                Float.isFinite(seam.angleFromNormalDeg) && seam.hit != null);

        RigSpec empty = new RigSpec();
        empty.armorCount = 0;
        boolean threw = false;
        try {
            ArmorHit.resolve(empty, V_MUZZLE, 0f, 0f, 0f, 0f, 0f, 1f);
        } catch (IllegalStateException e) {
            threw = true;
        }
        check("rig 没有装甲数据时明确报错（不静默算出个瞎结果）", threw);
    }

    // ---- [12] 非法值 ----

    private static void testReject() {
        System.out.println("\n[12] 非法值一律拒收");
        check("armor.99 下标越界被拒",
                parseFails(rigText("armor.99.zone = X\n")));
        check("thicknessMm = 0 被拒",
                parseFails(rigText("armor.0.zone = X\narmor.0.thicknessMm = 0\n")));
        check("thicknessMm = 400（超出现实钢板）被拒",
                parseFails(rigText("armor.0.zone = X\narmor.0.thicknessMm = 400\n")));
        check("slopeDeg = 120 被拒",
                parseFails(rigText("armor.0.zone = X\narmor.0.slopeDeg = 120\n")));
        check("facingDeg = 270 被拒",
                parseFails(rigText("armor.0.zone = X\narmor.0.facingDeg = 270\n")));
        check("zone 缺失被拒",
                parseFails(rigText("armor.0.thicknessMm = 51\n")));
        check("区域名重复被拒",
                parseFails(rigText("armor.0.zone = SIDE\narmor.1.zone = SIDE\n")));
        check("几何半尺寸为 0 被拒",
                parseFails(rigText("armor.0.zone = X\narmor.0.hw = 0\n")));
    }

    // ---- 小工具 ----

    private static void checkThk(RigSpec r, String zone, float mm, float slope) {
        ArmorPlateSpec p = plate(r, zone);
        if (p == null) {
            check(zone + " 存在", false);
            return;
        }
        check(zone + " 现实值 " + (int) mm + " mm @ " + (int) slope + "°",
                close(p.thicknessMm, mm, 1e-4f) && close(p.slopeDeg, slope, 1e-4f),
                "实际 " + p.thicknessMm + " mm @ " + p.slopeDeg + "°");
    }

    private static ArmorPlateSpec plate(RigSpec r, String zone) {
        for (int i = 0; i < r.armorCount; i++) {
            if (zone.equals(r.armor[i].zone)) {
                return r.armor[i];
            }
        }
        return null;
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
        } catch (RuntimeException e) {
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

    private M3ArmorSelfTest() { }
}
