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
import coft.sim.RigParser;
import coft.sim.RigSpec;

/**
 * M3 复合装甲自检：材料 × 弹种 × 层栈 × 间隙，是不是按现实走。
 *
 * 上一版装甲只有一种材料——钢，一块板一个厚度。现实里不是这样：
 *
 *   1. **材料不同**：同样 100 mm，铝合金、陶瓷夹层、高硬度钢抗弹差得远，而且对
 *      不同弹种的强弱会**换位**——陶瓷对破甲弹是利器，对高速长杆就吃亏；
 *      高硬度钢挡全口径弹效果好，挡长杆优势收窄。
 *   2. **一块板可以叠好几层**：钢—陶瓷—钢是复合装甲，面板 + 空气 + 背板是间隙装甲。
 *      逐层单独算，而不是先揉成一个"等效钢厚"再算一遍。
 *   3. **间隙吃破甲弹不吃动能弹**：射流穿过空气间隔会被拉伸离散，弹体飞过去没事。
 *
 * 钉死的现实结论（都是上面几条算出来的，不是手感）：
 *   - 同厚陶瓷夹层对 HEAT 的等效厚度高于均质钢、对动能弹低于均质钢（换位）；
 *   - 间隙装甲只削破甲弹的余速，动能弹的余速一个数字都不变；
 *   - 复合板的层序随入射方向自动翻转（从背面打进来就是倒序），判定口径不跟着乱；
 *   - 老 rig（不写 mat / layers）一条分支都不走，结果与旧实现逐位相同。
 */
public final class M3CompositeSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    public static void main(String[] args) {
        testMaterialTable();
        testKindSwap();
        testRhaCompat();
        testLayerParse();
        testCompositeWalk();
        testBackSideOrder();
        testFrameSplitEqualsOneShot();
        testSpacedArmor();
        testCompositeVsMonolithic();
        testMaterialRicochet();
        testParseErrors();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 复合装甲自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] 材料表口径 ----

    private static void testMaterialTable() {
        check("RHA 是基准：动能弹系数 1.0",
                ArmorMaterial.RHA.factorAgainst(AmmoKind.KE_FULL) == 1f);
        check("RHA 是基准：破甲弹系数 1.0",
                ArmorMaterial.RHA.factorAgainst(AmmoKind.HEAT) == 1f);
        check("弹种缺失时系数按 1.0（老路径兼容）",
                ArmorMaterial.CERAMIC.factorAgainst(null) == 1f);
        check("陶瓷对破甲弹的系数高于钢",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.HEAT)
                        > ArmorMaterial.RHA.factorAgainst(AmmoKind.HEAT));
        check("陶瓷对动能弹的系数低于钢",
                ArmorMaterial.CERAMIC.factorAgainst(AmmoKind.KE_FULL)
                        < ArmorMaterial.RHA.factorAgainst(AmmoKind.KE_FULL));
        check("铝合金比钢轻一半以上",
                ArmorMaterial.ALUMINUM.densityGcm3 < 0.5f * ArmorMaterial.RHA.densityGcm3);
        check("高硬度钢对长杆的增益小于对全口径（硬度悖论）",
                ArmorMaterial.HHA.factorAgainst(AmmoKind.KE_LONGROD) - 1f
                        < ArmorMaterial.HHA.factorAgainst(AmmoKind.KE_FULL) - 1f);
        check("结构钢同厚度不如装甲钢",
                ArmorMaterial.STRUCTURAL.factorAgainst(AmmoKind.KE_FULL)
                        < ArmorMaterial.RHA.factorAgainst(AmmoKind.KE_FULL));
        check("材料名可解析（含口语写法）",
                ArmorMaterial.parse("RHA") == ArmorMaterial.RHA
                        && ArmorMaterial.parse("陶瓷") == ArmorMaterial.CERAMIC
                        && ArmorMaterial.parse("al") == ArmorMaterial.ALUMINUM
                        && ArmorMaterial.parse("钻石") == null);
    }

    // ---- [2] 同厚度下的材料 × 弹种换位 ----

    private static void testKindSwap() {
        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        AmmoSpec heat = AmmoSpec.preset75Heat();

        float eqRhaAp = Ballistics.equivalentThicknessMm(ap, ArmorMaterial.RHA, 100f, 0f);
        float eqCerAp = Ballistics.equivalentThicknessMm(ap, ArmorMaterial.CERAMIC, 100f, 0f);
        float eqRhaHeat = Ballistics.equivalentThicknessMm(heat, ArmorMaterial.RHA, 100f, 0f);
        float eqCerHeat = Ballistics.equivalentThicknessMm(heat, ArmorMaterial.CERAMIC, 100f, 0f);

        check("RHA 100 mm 正入射：等效厚度就是 100 mm（旧口径逐位一致）",
                eqRhaAp == 100f && eqRhaHeat == 100f, eqRhaAp + " / " + eqRhaHeat);
        check("同厚 100 mm：陶瓷挡动能弹不如钢", eqCerAp < eqRhaAp,
                eqCerAp + " vs " + eqRhaAp);
        check("同厚 100 mm：陶瓷挡破甲弹强于钢", eqCerHeat > eqRhaHeat,
                eqCerHeat + " vs " + eqRhaHeat);
        float eq60 = Ballistics.equivalentThicknessMm(ap, ArmorMaterial.RHA, 100f, 60f);
        float expect60 = 100f / (float) Math.cos(Math.toRadians(55f));
        check("材料系数与倾角分开算：60° 入射先转正到 55° 再按 cos 律加厚",
                close(eq60, expect60, 0.01f), eq60 + " vs " + expect60);
    }

    // ---- [3] 不写 mat 的老 rig 行为不变 ----

    private static void testRhaCompat() {
        RigSpec plain = RigParser.parse(rigText("armor.0.thicknessMm = 60\n"));
        RigSpec explicit = RigParser.parse(rigText(
                "armor.0.thicknessMm = 60\n"
                        + "armor.0.mat = RHA\n"));
        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        ArmorPenetration a = ArmorPenetration.resolve(plain, ap, 800f, 0f, 0f, 2f, 0f, 0f, -1f);
        ArmorPenetration b = ArmorPenetration.resolve(explicit, ap, 800f, 0f, 0f, 2f, 0f, 0f, -1f);

        check("写不写 mat=RHA，结果逐位一致",
                a.layerCount == b.layerCount
                        && a.layers[0].hit.equivalentMm == b.layers[0].hit.equivalentMm
                        && a.layers[0].speedOutMps == b.layers[0].speedOutMps
                        && a.residualEnergyMJ == b.residualEnergyMJ
                        && a.throughAndThrough == b.throughAndThrough,
                a.layers[0].hit.equivalentMm + " vs " + b.layers[0].hit.equivalentMm);
        check("单层板可视为 1 层，层号恒 0",
                plain.armorAt(0).layerCount() == 1
                        && a.layers[0].layerIndex == 0
                        && a.layers[0].layer.material == ArmorMaterial.RHA);
    }

    // ---- [4] 层栈解析 ----

    private static void testLayerParse() {
        RigSpec r = RigParser.parse(compositeRig());
        ArmorPlateSpec p = r.armorAt(0);
        check("复合层数 = 3", p.layerCount() == 3, String.valueOf(p.layerCount()));
        check("第 0 层：RHA 30 mm", p.layerAt(0).material == ArmorMaterial.RHA
                && p.layerAt(0).thicknessMm == 30f);
        check("第 1 层：陶瓷夹层 40 mm + 层后间隔 20 mm",
                p.layerAt(1).material == ArmorMaterial.CERAMIC
                        && p.layerAt(1).thicknessMm == 40f
                        && p.layerAt(1).gapAfterMm == 20f);
        check("第 2 层：RHA 30 mm", p.layerAt(2).material == ArmorMaterial.RHA);
        check("名义总厚 = 各层之和 100 mm", p.totalThicknessMm() == 100f,
                String.valueOf(p.totalThicknessMm()));
        check("复合板自检通过", p.check() == null, String.valueOf(p.check()));
    }

    // ---- [5] 复合板逐层落账 ----

    private static void testCompositeWalk() {
        RigSpec r = RigParser.parse(compositeRig());
        ArmorWalk w = new ArmorWalk(r, AmmoSpec.preset75Apcbc(), 900f,
                0f, 0f, 2f, 0f, 0f, -1f);
        w.runToEnd();

        check("复合板占 3 个量子（一层一个）", w.layerCount() == 3,
                "实际 " + w.layerCount());
        check("层号按迎弹面递增 0/1/2",
                w.layer(0).layerIndex == 0 && w.layer(1).layerIndex == 1
                        && w.layer(2).layerIndex == 2);
        check("逐层材料对得上（第 2 个量子打的是陶瓷层）",
                w.layer(1).layer.material == ArmorMaterial.CERAMIC);
        check("同板各层入射角相同",
                w.layer(0).angleFromNormalDeg == w.layer(2).angleFromNormalDeg);
        check("层栈方向与一次算完同源（plateId 一致）",
                w.layer(0).plateIndex == w.layer(2).plateIndex);
    }

    // ---- [6] 背面入射层序翻转 ----

    private static void testBackSideOrder() {
        RigSpec r = RigParser.parse(compositeRig());
        ArmorWalk w = new ArmorWalk(r, AmmoSpec.preset75Apcbc(), 900f,
                0f, 0f, -2f, 0f, 0f, 1f);
        w.runToEnd();
        check("从背面打：层序倒过来（2→1→0）",
                w.layerCount() == 3
                        && w.layer(0).layerIndex == 2
                        && w.layer(1).layerIndex == 1
                        && w.layer(2).layerIndex == 0);
        check("背面入射时首层仍是弹先碰到的那层（贴车内那面）",
                w.layer(0).layer == r.armorAt(0).layerAt(2));
    }

    // ---- [7] 分帧与一次算完逐位一致 ----

    private static void testFrameSplitEqualsOneShot() {
        RigSpec r = RigParser.parse(compositeRig());
        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        ArmorPenetration oneShot = ArmorPenetration.resolve(r, ap, 900f,
                0f, 0f, 2f, 0f, 0f, -1f);
        ArmorWalk w = new ArmorWalk(r, ap, 900f, 0f, 0f, 2f, 0f, 0f, -1f);
        w.runToEnd();
        ArmorPenetration split = w.toResult();

        check("分帧与一次算完：层数一致", oneShot.layerCount == split.layerCount);
        check("分帧与一次算完：各层等效厚度逐位一致",
                oneShot.layers[0].hit.equivalentMm == split.layers[0].hit.equivalentMm
                        && oneShot.layers[1].hit.equivalentMm == split.layers[1].hit.equivalentMm);
        check("分帧与一次算完：后效能量与出车余速一致",
                oneShot.residualEnergyMJ == split.residualEnergyMJ
                        && oneShot.exitSpeedMps == split.exitSpeedMps
                        && oneShot.throughAndThrough == split.throughAndThrough);
    }

    // ---- [8] 间隙装甲 ----

    private static void testSpacedArmor() {
        RigSpec tight = RigParser.parse(twoLayerRig(0f));
        RigSpec spaced = RigParser.parse(twoLayerRig(200f));

        AmmoSpec heat = AmmoSpec.preset75Heat();
        float tightHeat = exitOf(tight, heat, 800f);
        float spacedHeat = exitOf(spaced, heat, 800f);
        check("间隙装甲挡破甲弹：余速被吃掉一截",
                spacedHeat < tightHeat, spacedHeat + " vs " + tightHeat);

        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        float tightAp = exitOf(tight, ap, 800f);
        float spacedAp = exitOf(spaced, ap, 800f);
        check("动能弹不吃空气间隔：余速逐位不变", spacedAp == tightAp,
                spacedAp + " vs " + tightAp);

        float keep = Ballistics.gapAttenuation(heat, 200f);
        check("间隙衰减系数：200 mm 间隔保留约 0.77",
                Math.abs(keep - 0.7667f) < 0.001f, String.valueOf(keep));
    }

    // ---- [9] 复合 vs 等厚单层 ----

    private static void testCompositeVsMonolithic() {
        RigSpec mono = RigParser.parse(rigText("armor.0.thicknessMm = 60\n"));
        RigSpec comp = RigParser.parse(rigText(
                "armor.0.layerCount = 3\n"
                        + "armor.0.layer.0.mat = RHA\narmor.0.layer.0.mm = 20\n"
                        + "armor.0.layer.1.mat = CERAMIC\narmor.0.layer.1.mm = 20\n"
                        + "armor.0.layer.2.mat = RHA\narmor.0.layer.2.mm = 20\n"));

        AmmoSpec heat = AmmoSpec.preset75Heat();
        float monoHeat = exitOf(mono, heat, 800f);
        float compHeat = exitOf(comp, heat, 800f);
        check("同总厚 60 mm：陶瓷夹层挡破甲弹的余速低于均质钢",
                compHeat < monoHeat, compHeat + " vs " + monoHeat);

        AmmoSpec ap = AmmoSpec.preset75Apcbc();
        float monoAp = exitOf(mono, ap, 800f);
        float compAp = exitOf(comp, ap, 800f);
        check("同总厚 60 mm：陶瓷夹层挡动能弹不如均质钢（厚度效率低）",
                compAp > monoAp, compAp + " vs " + monoAp);

        check("质量效率：陶瓷夹层每 kg 挡破甲弹比钢强",
                (ArmorMaterial.CERAMIC.heatFactor / ArmorMaterial.CERAMIC.densityGcm3)
                        > (ArmorMaterial.RHA.heatFactor / ArmorMaterial.RHA.densityGcm3));
    }

    // ---- [10] 材料修正跳弹临界角 ----

    private static void testMaterialRicochet() {
        // 入射 68°，75 mm 被帽弹转正 5° → 有效 63°。板给 70°：
        // 钢(RHA, 修正 0) 不跳；结构钢(修正 -10 → 60°) 该跳。
        float ang = 68f;
        float rad = (float) Math.toRadians(ang);
        float ux = (float) Math.sin(rad);
        float uz = -(float) Math.cos(rad);
        float px = -3.0f * ux;
        float pz = -3.0f * uz;

        RigSpec rha = RigParser.parse(rigText(
                "armor.0.thicknessMm = 30\narmor.0.ricochetDeg = 70\n"));
        RigSpec soft = RigParser.parse(rigText(
                "armor.0.thicknessMm = 30\narmor.0.ricochetDeg = 70\n"
                        + "armor.0.mat = STRUCTURAL\n"));
        AmmoSpec ap = AmmoSpec.preset75Apcbc();

        ArmorWalk a = new ArmorWalk(rha, ap, 800f, px, 0f, pz, ux, 0f, uz);
        a.runToEnd();
        ArmorWalk b = new ArmorWalk(soft, ap, 800f, px, 0f, pz, ux, 0f, uz);
        b.runToEnd();

        check("68° 打钢板（临界 70°）：不跳弹", !a.ricocheted(),
                a.firstLayer() == null ? "无层" : a.firstLayer().describe());
        check("同一发打结构钢（临界 70-10=60°）：被弹飞", b.ricocheted(),
                b.firstLayer() == null ? "无层" : b.firstLayer().describe());
        check("跳弹层结论里的材料是结构钢",
                b.ricocheted() && b.firstLayer().layer.material == ArmorMaterial.STRUCTURAL);
    }

    // ---- [11] 文本解析的出错路径 ----

    private static void testParseErrors() {
        check("未知材料名直接报错", fails("armor.0.mat = 钻石\n"));
        check("没写 layerCount 就写层字段直接报错", fails("armor.0.layer.0.mm = 30\n"));
        check("层数越界直接报错", fails("armor.0.layerCount = 99\n"));
        check("层号越界直接报错", fails(
                "armor.0.layerCount = 2\narmor.0.layer.5.mm = 30\n"));
        check("材料大小写不敏感（structural = STRUCTURAL）",
                RigParser.parse(rigText("armor.0.mat = structural\n")).armorAt(0).material
                        == ArmorMaterial.STRUCTURAL);
    }

    // ---- 工具 ----

    /** 一板三层的标准复合靶：钢 30 + 陶瓷 40（后留 20 mm 空气）+ 钢 30。 */
    private static String compositeRig() {
        return rigText("armor.0.layerCount = 3\n"
                + "armor.0.layer.0.mat = RHA\narmor.0.layer.0.mm = 30\n"
                + "armor.0.layer.1.mat = CERAMIC\narmor.0.layer.1.mm = 40\n"
                + "armor.0.layer.1.gap = 20\n"
                + "armor.0.layer.2.mat = RHA\narmor.0.layer.2.mm = 30\n");
    }

    /** 两层的薄复合靶：10 + 20 mm，间隙可调（测间隙装甲用）。 */
    private static String twoLayerRig(float gapMm) {
        return rigText("armor.0.layerCount = 2\n"
                + "armor.0.layer.0.mat = RHA\narmor.0.layer.0.mm = 10\n"
                + "armor.0.layer.0.gap = " + gapMm + "\n"
                + "armor.0.layer.1.mat = RHA\narmor.0.layer.1.mm = 20\n");
    }

    private static float exitOf(RigSpec rig, AmmoSpec a, float speedMps) {
        ArmorWalk w = new ArmorWalk(rig, a, speedMps, 0f, 0f, 2f, 0f, 0f, -1f);
        w.runToEnd();
        return w.exitSpeedMps();
    }

    /** 单块装甲板的靶车（与 M3ArmorPierceSelfTest 同一套现实参数）。 */
    private static String rigText(String plateExtra) {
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
                + plateExtra;
    }

    private static boolean fails(String plateExtra) {
        try {
            RigParser.parse(rigText(plateExtra));
            return false;
        } catch (RuntimeException e) {
            return true;
        }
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

    private M3CompositeSelfTest() { }
}
