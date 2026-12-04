package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoKind;
import coft.sim.AmmoSpec;
import coft.sim.ArmorMaterial;
import coft.sim.ArmorPenetration;
import coft.sim.ArmorPlateSpec;
import coft.sim.ArmorWalk;
import coft.sim.Ballistics;
import coft.sim.DamageModel;
import coft.sim.PartKind;
import coft.sim.Ricochet;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;
import coft.sim.Spall;

/**
 * M3 碎甲弹（HESH）自检：**未击穿 ≠ 车内无后效**。
 *
 * 碎甲弹是六类弹种里唯一"杀手锏不在穿深上"的：弹体压扁贴在板面引爆，靠板背崩落
 * 杀人。所以它必须验的不是"能穿多厚"，而是下面这几条：
 *
 *   1. 穿深极低（≈ 0.25 × 口径），打 100 mm 均质钢是"未击穿"——但它照样崩落进车；
 *   2. 等效厚度**不走 cos 律**：倾角对它只是钝感削弱，不是"斜板打不动"；
 *   3. 崩落效率看**板厚 / 弹径比**（太薄崩不动、太厚崩不下），装药量是能量源头；
 *   4. 材料越硬越脆崩得越凶（HHA > 钢 > 陶瓷）；
 *   5. 它**只认接触的那一面**：不逐层钻、不穿间隙——这是"薄板 + 间隙"能防它的原因；
 *   6. 未击穿的崩落能量真能落进车内的账（弹药架照爆、乘员照伤）；
 *   7. 老弹种一个数字都不变：非 HESH 的 spallEnergyMJ 恒 0，
 *      "未穿 → residualEnergyMJ = 0" 的老不变量原样成立。
 */
public final class M3HeshSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    public static void main(String[] args) {
        testKindAndConfig();
        testPenetrationCaliber();
        testEquivalentNoCos();
        testSpallBeatsNoPen();
        testTdCurveAndFiller();
        testMaterial();
        testContactOnly();
        testInteriorChain();
        testOldKindsUnchanged();
        testDeterminism();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 碎甲弹自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] 弹种识别与 rig 配置 ----

    private static void testKindAndConfig() {
        System.out.println("\n[1] 弹种识别与 rig 配置");
        RigSpec r = RigParser.parse(rigText("ammo.0.kind = HESH\n"
                + "ammo.0.caliber = 75\n"
                + "ammo.0.speed = 460\n"
                + "ammo.0.heFillerKg = 1.1\n"));
        check("ammo.0.kind = HESH 解析成 HESH（不再并进 HE）",
                r.defaultAmmo().kind == AmmoKind.HESH);
        check("heFillerKg 可写、读回一致",
                close(r.defaultAmmo().heFillerKg, 1.1f, 1e-6f));
        check("fillerKg() 用填写的值", close(r.defaultAmmo().fillerKg(), 1.1f, 1e-6f));

        check("口语别名 HESHFS → HESH",
                RigParser.parse(rigText("ammo.0.kind = HESHFS\n")).defaultAmmo().kind
                        == AmmoKind.HESH);
        check("口语别名 碎甲 → HESH",
                RigParser.parse(rigText("ammo.0.kind = 碎甲\n")).defaultAmmo().kind
                        == AmmoKind.HESH);
        check("HE 仍是 HE（没被 HESH 抢走）",
                RigParser.parse(rigText("ammo.0.kind = HE\n")).defaultAmmo().kind
                        == AmmoKind.HE);

        AmmoSpec preset = AmmoSpec.preset75Hesh();
        check("preset75Hesh 合法且带装药", preset.isValid() && preset.heFillerKg == 1.1f);
        check("不填装药时按口径³估（75 mm ≈ 1.01 kg）",
                close(AmmoSpec.preset75Apcbc().fillerKg(), 1.0125f, 0.01f),
                String.valueOf(AmmoSpec.preset75Apcbc().fillerKg()));
        check("装药越界被拒（40 kg）",
                !withFiller(40f).isValid());
    }

    // ---- [2] 穿深口径：它真的打不动 ----

    private static void testPenetrationCaliber() {
        System.out.println("\n[2] 穿深口径：0.25 × 口径，且不吃着速");
        AmmoSpec hesh = AmmoSpec.preset75Hesh();
        AmmoSpec he = AmmoSpec.preset75Apcbc();
        he.kind = AmmoKind.HE;
        float p460 = Ballistics.penetrationMm(hesh, 460f);
        check("75 mm 碎甲弹垂直穿深 ≈ 18.75 mm", close(p460, 18.75f, 0.01f),
                String.valueOf(p460));
        check("同口径碎甲弹穿深低于榴弹（0.25 < 0.30）",
                p460 < Ballistics.penetrationMm(he, 460f));
        check("碎甲弹穿深与着速无关（200 m/s 与 700 m/s 逐位相同）",
                Ballistics.penetrationMm(hesh, 200f) == Ballistics.penetrationMm(hesh, 700f));
        check("打 100 mm 均质钢：未击穿",
                !ShellHit.resolve(hesh, 460f, ArmorMaterial.RHA, 100f, 0f).penetrated);
    }

    // ---- [3] 等效厚度不走 cos 律：倾角钝感 ----

    private static void testEquivalentNoCos() {
        System.out.println("\n[3] 倾角钝感：不走动能弹的 cos 律");
        AmmoSpec hesh = AmmoSpec.preset75Hesh();
        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        float eq0 = Ballistics.equivalentThicknessMm(hesh, ArmorMaterial.RHA, 100f, 0f);
        float eq60 = Ballistics.equivalentThicknessMm(hesh, ArmorMaterial.RHA, 100f, 60f);
        check("碎甲弹 60° 与 0° 的等效厚度相同（应力波沿法向走）", eq0 == eq60,
                eq0 + " vs " + eq60);
        check("动能弹 60° 的等效厚度被 cos 律拉高（对比项）",
                Ballistics.equivalentThicknessMm(ap, ArmorMaterial.RHA, 100f, 60f) > eq0);
        check("碎甲弹不参与跳弹（弹体压扁贴住，不存在滑走）",
                !Ricochet.isKinetic(hesh) && !Ricochet.rollsOff(
                        RigParser.parse(rigText("")).armorAt(0), hesh, 85f));
        check("倾角崩落削弱钝感：60° 仍保留七成以上",
                Spall.angleFactor(60f) / Spall.angleFactor(0f) > 0.7f,
                String.valueOf(Spall.angleFactor(60f)));
        check("材料系数对碎甲弹不参与（等效厚度按名义值）",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.HESH) == 1f
                        && Ballistics.equivalentThicknessMm(hesh, ArmorMaterial.CERAMIC,
                                100f, 0f) == 100f);
    }

    // ---- [4] 未击穿也灌能量（核心） ----

    private static void testSpallBeatsNoPen() {
        System.out.println("\n[4] 未击穿照样重创车内");
        AmmoSpec hesh = AmmoSpec.preset75Hesh();
        ShellHit h = ShellHit.resolve(hesh, 460f, ArmorMaterial.RHA, 100f, 0f);
        check("未击穿", !h.penetrated);
        check("老口径不破：未穿时 residualEnergyMJ 仍为 0", h.residualEnergyMJ == 0f);
        check("崩落能量 > 0（100 mm 板 / 75 mm 弹，约 0.9 MJ）",
                h.spallEnergyMJ > 0.5f && h.spallEnergyMJ < 1.2f,
                String.valueOf(h.spallEnergyMJ));
        check("hasSpall() 为真", h.hasSpall());
        check("车内能量口径 inflowEnergyMJ() = 崩落能量",
                h.inflowEnergyMJ() == h.spallEnergyMJ);
        check("分级仍为 NONE（分级只描述穿透，崩落走独立字段）",
                h.severity == ShellHit.Severity.NONE);
        check("describe() 说清'没穿但崩了'",
                h.describe().contains("板背崩落"), h.describe());

        ShellHit ap = ShellHit.resolve(AmmoSpec.preset75Apcbc(), 200f,
                ArmorMaterial.RHA, 100f, 0f);
        check("普通弹未穿仍然没有任何车内能量",
                !ap.penetrated && ap.spallEnergyMJ == 0f && ap.inflowEnergyMJ() == 0f);
    }

    // ---- [5] T/D 曲线与装药量 ----

    private static void testTdCurveAndFiller() {
        System.out.println("\n[5] 板厚/弹径比与装药量");
        check("T/D = 1 是效率峰值",
                close(Spall.tdFactor(75f, 75f), 1f, 1e-3f),
                String.valueOf(Spall.tdFactor(75f, 75f)));
        check("薄板崩落效率低（25 mm 板 < 峰值的一半）",
                Spall.tdFactor(25f, 75f) < 0.5f, String.valueOf(Spall.tdFactor(25f, 75f)));
        check("厚板崩落效率低（300 mm 板 < 峰值的一成）",
                Spall.tdFactor(300f, 75f) < 0.1f, String.valueOf(Spall.tdFactor(300f, 75f)));
        check("峰值两侧单调：50 mm > 25 mm",
                Spall.tdFactor(50f, 75f) > Spall.tdFactor(25f, 75f));
        check("峰值两侧单调：150 mm > 300 mm",
                Spall.tdFactor(150f, 75f) > Spall.tdFactor(300f, 75f));

        float eSmall = Spall.energyMJ(withFiller(0.5f), ArmorMaterial.RHA, 75f, 0f);
        float eBig = Spall.energyMJ(withFiller(2.0f), ArmorMaterial.RHA, 75f, 0f);
        check("装药翻 4 倍，崩落能量翻 4 倍（能量源头是炸药）",
                close(eBig, 4f * eSmall, 1e-3f), eSmall + " / " + eBig);
        check("超大口径也不越上限",
                Spall.energyMJ(withFiller(30f), ArmorMaterial.RHA, 75f, 0f)
                        <= Spall.MAX_SPALL_MJ);
    }

    // ---- [6] 材料：越硬越脆崩得越凶 ----

    private static void testMaterial() {
        System.out.println("\n[6] 材料崩落敏感度");
        AmmoSpec hesh = AmmoSpec.preset75Hesh();
        float eHha = Spall.energyMJ(hesh, ArmorMaterial.HHA, 75f, 0f);
        float eRha = Spall.energyMJ(hesh, ArmorMaterial.RHA, 75f, 0f);
        float eCer = Spall.energyMJ(hesh, ArmorMaterial.CERAMIC, 75f, 0f);
        check("高硬度钢崩得比均质钢凶", eHha > eRha, eHha + " vs " + eRha);
        check("陶瓷夹层崩得比均质钢少（碎裂把应力波耗散在层内）", eCer < eRha,
                eCer + " vs " + eRha);
        check("陶瓷仍有崩落（不是零，只是弱）", eCer > 0f);
        check("材料不填按均质钢（老路径兼容）",
                Spall.energyMJ(hesh, null, 75f, 0f) == eRha);
    }

    // ---- [7] 只认接触面：不逐层、不穿间隙 ----

    private static void testContactOnly() {
        System.out.println("\n[7] 只认接触的那一面");
        RigSpec spaced = RigParser.parse(rigText("armor.0.layerCount = 2\n"
                + "armor.0.layer.0.mat = RHA\narmor.0.layer.0.mm = 30\n"
                + "armor.0.layer.0.gap = 60\n"
                + "armor.0.layer.1.mat = RHA\narmor.0.layer.1.mm = 30\n"));
        ArmorPlateSpec p = spaced.armorAt(0);
        check("靶是两层夹 60 mm 间隙的复合板",
                p.layerCount() == 2 && p.composite());

        ArmorWalk heshWalk = new ArmorWalk(spaced, AmmoSpec.preset75Hesh(), 460f,
                0f, 0f, 2f, 0f, 0f, -1f);
        heshWalk.runToEnd();
        check("碎甲弹只解一层（弹体在接触面就爆了）", heshWalk.layerCount() == 1,
                "实际 " + heshWalk.layerCount());
        check("第一层未穿（30 mm 板）", !heshWalk.firstLayer().hit.penetrated);
        check("walk 报出的车内能量为 0（崩落账在 ShellHit 上，不在穿透账里）",
                heshWalk.residualEnergyMJ() == 0f);
        check("第一层的 ShellHit 带着崩落能量",
                heshWalk.firstLayer().hit.spallEnergyMJ > 0f);

        ArmorWalk apWalk = new ArmorWalk(spaced, AmmoSpec.preset75Apcbc(), 792f,
                0f, 0f, 2f, 0f, 0f, -1f);
        apWalk.runToEnd();
        check("同靶动能弹会继续钻下一层（对比项：层数 > 1）",
                apWalk.layerCount() > 1, "实际 " + apWalk.layerCount());

        ArmorPenetration pen = ArmorPenetration.resolve(spaced, AmmoSpec.preset75Hesh(),
                460f, 0f, 0f, 2f, 0f, 0f, -1f);
        check("一次性解算与分帧跑逐位一致（层数）", pen.layerCount == heshWalk.layerCount());
        check("结论里写清'未击穿但板背崩落'",
                pen.verdict().contains("板背崩落"), pen.verdict());
        check("spallInflowMJ() 汇总崩落能量", pen.spallInflowMJ() > 0f);
    }

    // ---- [8] 落进车内的账 ----

    private static void testInteriorChain() {
        System.out.println("\n[8] 崩落能量落进车内的账");
        RigSpec r = RigParser.parse(rigText(""));
        int ammo = indexOf(r, PartKind.AMMO_RACK, 0);
        int fuel = indexOf(r, PartKind.FUEL_TANK, 0);

        DamageModel dm = new DamageModel(r);
        ShellHit hesh = ShellHit.resolve(AmmoSpec.preset75Hesh(), 460f,
                ArmorMaterial.RHA, 100f, 0f);
        DamageModel.HitEvent ev = dm.applyHit(r.part[ammo].x, r.part[ammo].y,
                r.part[ammo].z, hesh);
        check("未击穿也受理（落账一次）", dm.hitsTaken() == 1, "实际 " + dm.hitsTaken());
        check("崩落能量记进 absorbedMJ", dm.energyAbsorbedMJ() > 0f);
        check("约 0.9 MJ 崩在弹药架上 → 殉爆", ev != null && ev.ammoDetonated,
                ev == null ? "null" : String.valueOf(ev.ammoDetonated));

        DamageModel dm2 = new DamageModel(r);
        ShellHit apNoPen = ShellHit.resolve(AmmoSpec.preset75Apcbc(), 200f,
                ArmorMaterial.RHA, 100f, 0f);
        dm2.applyHit(r.part[ammo].x, r.part[ammo].y, r.part[ammo].z, apNoPen);
        check("对照：普通弹未穿 → 车内不受理", dm2.hitsTaken() == 0);

        DamageModel dm3 = new DamageModel(r);
        dm3.applyHit(r.part[fuel].x, r.part[fuel].y, r.part[fuel].z, hesh);
        check("崩在油箱上 → 起火", dm3.isBurning());

        DamageModel dm4 = new DamageModel(r);
        ShellHit thick = ShellHit.resolve(AmmoSpec.preset75Hesh(), 460f,
                ArmorMaterial.RHA, 400f, 0f);
        check("超厚板（400 mm）到不了最优 T/D，崩落被压到很低",
                thick.spallEnergyMJ > 0f && thick.spallEnergyMJ < 0.2f,
                String.valueOf(thick.spallEnergyMJ));
        dm4.applyHit(r.part[ammo].x, r.part[ammo].y, r.part[ammo].z, thick);
        check("崩落太弱则不足以引爆弹药架", !dm4.destroyed());
    }

    // ---- [9] 老弹种一个数字都不变 ----

    private static void testOldKindsUnchanged() {
        System.out.println("\n[9] 老弹种零影响");
        AmmoSpec[] olds = { AmmoSpec.preset75Apcbc(), AmmoSpec.preset75Apcr(),
                AmmoSpec.preset120LongRod(), AmmoSpec.preset75Heat() };
        boolean spallZero = true;
        for (AmmoSpec a : olds) {
            ShellHit h = ShellHit.resolve(a, 800f, ArmorMaterial.RHA, 100f, 0f);
            if (h.spallEnergyMJ != 0f || h.hasSpall()) {
                spallZero = false;
            }
        }
        check("四类老弹种击穿/未穿都不产生崩落账", spallZero);
        ShellHit apPen = ShellHit.resolve(AmmoSpec.preset75Apcbc(), 792f,
                ArmorMaterial.RHA, 60f, 0f);
        check("老弹种击穿时 inflowEnergyMJ() 仍等于 residualEnergyMJ（口径不变）",
                apPen.penetrated && apPen.inflowEnergyMJ() == apPen.residualEnergyMJ);
    }

    // ---- [10] 确定性 ----

    private static void testDeterminism() {
        System.out.println("\n[10] 确定性：同输入同输出");
        AmmoSpec a1 = AmmoSpec.preset75Hesh();
        AmmoSpec a2 = AmmoSpec.preset75Hesh();
        ShellHit h1 = ShellHit.resolve(a1, 460f, ArmorMaterial.HHA, 75f, 40f);
        ShellHit h2 = ShellHit.resolve(a2, 460f, ArmorMaterial.HHA, 75f, 40f);
        check("两次解算逐位相同",
                h1.spallEnergyMJ == h2.spallEnergyMJ
                        && h1.equivalentMm == h2.equivalentMm);
        RigSpec r = RigParser.parse(rigText(""));
        ArmorPenetration p1 = ArmorPenetration.resolve(r, a1, 460f,
                0f, 0f, 2f, 0f, 0f, -1f);
        ArmorPenetration p2 = ArmorPenetration.resolve(r, a2, 460f,
                0f, 0f, 2f, 0f, 0f, -1f);
        check("跑两遍结果一致（层数 / 崩落账 / 结论）",
                p1.layerCount == p2.layerCount
                        && p1.spallInflowMJ() == p2.spallInflowMJ()
                        && p1.verdict().equals(p2.verdict()));
    }

    // ---- 工具 ----

    private static AmmoSpec withFiller(float kg) {
        AmmoSpec a = AmmoSpec.preset75Hesh();
        a.heFillerKg = kg;
        return a;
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
                + "armor.0.zone = PLATE\n"
                + "armor.0.x = 0\narmor.0.y = 0\narmor.0.z = 0\n"
                + "armor.0.hw = 2\narmor.0.hh = 1\narmor.0.hd = 0.5\n"
                + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\n"
                + "armor.0.thicknessMm = 60\n"
                + extra;
    }

    private static boolean close(float a, float b, float tol) {
        return Math.abs(a - b) <= tol;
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

    private M3HeshSelfTest() { }
}
