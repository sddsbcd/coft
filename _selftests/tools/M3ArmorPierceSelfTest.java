package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoKind;
import coft.sim.AmmoSpec;
import coft.sim.ArmorHit;
import coft.sim.ArmorPenetration;
import coft.sim.ArmorPlateSpec;
import coft.sim.Ricochet;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;

/**
 * M3 装甲穿透自检：跳弹与"弹道穿车"是不是按现实走。
 *
 * 上一版把装甲数据如实写进车之后，只能答"打这一块穿不穿"。这一版补两件现实里
 * 一定发生、端游常简化掉的事：
 *
 *   1. **跳弹** —— 角度太大时弹体被弹飞，哪怕穿深本来够。只有动能弹（AP/APCR/APDS）
 *      会跳；HEAT 是射流、HE 是爆轰，不存在"弹体滑走"。转正角会降低入射角，
 *      所以被帽弹在大倾角下更咬得住。
 *   2. **弹道穿车** —— 一发弹沿直线穿过车体，逐层解算：撞外壳 → 进战斗室 →
 *      撞后部/对面装甲 → 出去或停下。余速由各层后效能量反推，不额外编系数。
 *
 * 钉死的现实结论（这些不是"手感"，是几何与动能算出来的）：
 *   - 75 mm M61 正打 M4 首上（51 mm @ 56°）打得穿，但**穿不透后甲**（38 mm）——
 *     弹停在车内，后效只有 0.4 MJ 量级；
 *   - 同一发从侧面打（38 mm 侧甲），**两侧对穿**，出车还有数百 m/s，
 *     车内后效接近 2 MJ（侧射比正射致命得多，这才是现实）；
 *   - 12 mm 薄板在 75° 入射下，穿深本来就够，但会被**弹飞**（转正后 70° 压线跳弹）；
 *   - 同一块板换个转正更好的弹种、或把入射角降下来，跳弹就不发生——判定口径与
 *     等效厚度一致，不会出现"厚度按转正算、跳弹不按转正算"的自相矛盾。
 */
public final class M3ArmorPierceSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** M4A3(75) 炮口初速 m/s。 */
    private static final float V_MUZZLE = 792f;

    public static void main(String[] args) {
        testRicochetParse();
        testRicochetDecision();
        testRicochetConsequence();
        testRayGeometry();
        testThroughFront();
        testThroughSide();
        testNothingHit();
        testTruncation();
        testSinglePlateCompat();
        testText();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 装甲穿透自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    // ---- [1] ricochetDeg 解析 ----

    private static void testRicochetParse() {
        System.out.println("\n[1] ricochetDeg 解析与默认值");

        ArmorPlateSpec p = new ArmorPlateSpec();
        check("默认跳弹角为 70°（靶场经验档）", close(p.ricochetDeg, 70f, 0.01f),
                "ricochetDeg=" + p.ricochetDeg);

        RigSpec r = RigParser.parse(plateRig(
                "armor.0.zone = THIN_PLATE\n"
                        + "armor.0.x = 0\n"
                        + "armor.0.y = 0\n"
                        + "armor.0.z = 0\n"
                        + "armor.0.hw = 2\n"
                        + "armor.0.hh = 1\n"
                        + "armor.0.hd = 0.5\n"
                        + "armor.0.thicknessMm = 12\n"
                        + "armor.0.slopeDeg = 0\n"
                        + "armor.0.facingDeg = 0\n"
                        + "armor.0.ricochetDeg = 75\n"));
        check("ricochetDeg 可被车包覆写", close(r.armorAt(0).ricochetDeg, 75f, 0.01f),
                "ricochetDeg=" + r.armorAt(0).ricochetDeg);

        check("ricochet 别名可用", close(RigParser.parse(plateRig(
                        "armor.0.zone = THIN_PLATE\n"
                                + "armor.0.x = 0\n"
                                + "armor.0.y = 0\n"
                                + "armor.0.z = 0\n"
                                + "armor.0.hw = 2\n"
                                + "armor.0.hh = 1\n"
                                + "armor.0.hd = 0.5\n"
                                + "armor.0.thicknessMm = 12\n"
                                + "armor.0.ricochet = 60\n")).armorAt(0).ricochetDeg,
                60f, 0.01f), "别名解析失败");

        check("ricochetDeg 越界（90）被拒", parseFails(plateRig(
                "armor.0.zone = THIN_PLATE\n"
                        + "armor.0.x = 0\n"
                        + "armor.0.y = 0\n"
                        + "armor.0.z = 0\n"
                        + "armor.0.hw = 2\n"
                        + "armor.0.hh = 1\n"
                        + "armor.0.hd = 0.5\n"
                        + "armor.0.thicknessMm = 12\n"
                        + "armor.0.ricochetDeg = 90\n")));

        check("ricochetDeg 越界（40）被拒", parseFails(plateRig(
                "armor.0.zone = THIN_PLATE\n"
                        + "armor.0.x = 0\n"
                        + "armor.0.y = 0\n"
                        + "armor.0.z = 0\n"
                        + "armor.0.hw = 2\n"
                        + "armor.0.hh = 1\n"
                        + "armor.0.hd = 0.5\n"
                        + "armor.0.thicknessMm = 12\n"
                        + "armor.0.ricochetDeg = 40\n")));
    }

    // ---- [2] 跳弹判定 ----

    private static void testRicochetDecision() {
        System.out.println("\n[2] 跳弹判定（分弹种）");

        RigSpec rig = RigParser.parse(plateRig(thinPlate(12f, 70f)));
        ArmorPlateSpec plate = rig.armorAt(0);

        AmmoSpec ap = rig.defaultAmmo();
        check("AP 弹 75° 入射（转正后 70°）判跳弹",
                Ricochet.rollsOff(plate, ap, 75f), "未判跳弹");
        check("AP 弹 74° 入射（转正后 69°）不跳弹",
                !Ricochet.rollsOff(plate, ap, 74f), "误判跳弹");
        check("AP 弹 70° 入射（转正后 65°）不跳弹",
                !Ricochet.rollsOff(plate, ap, 70f), "误判跳弹");

        check("转正 5° 恰好把 75° 压到 70° 临界线上",
                close(Ricochet.effectiveAngleDeg(ap, 75f), 70f, 0.01f),
                "eff=" + Ricochet.effectiveAngleDeg(ap, 75f));

        AmmoSpec apcr = AmmoSpec.preset75Apcr();
        check("APCR（次口径）同样吃跳弹判定",
                Ricochet.rollsOff(plate, apcr, 75f), "APCR 未判跳弹");

        AmmoSpec heat = AmmoSpec.preset75Heat();
        check("HEAT 不跳弹（金属射流没有'弹体滑走'）",
                !Ricochet.rollsOff(plate, heat, 85f), "HEAT 误判跳弹");

        AmmoSpec he = new AmmoSpec();
        he.name = "he75";
        he.kind = AmmoKind.HE;
        he.caliber = 75f;
        he.mass = 6.0f;
        he.normalGainDeg = 0f;
        check("榴弹不跳弹（靠爆轰不靠穿透）",
                !Ricochet.rollsOff(plate, he, 85f), "HE 误判跳弹");

        check("弹种判定：AP/APCR/APDS 为动能弹",
                Ricochet.isKinetic(ap) && Ricochet.isKinetic(apcr)
                        && !Ricochet.isKinetic(heat) && !Ricochet.isKinetic(he),
                "动能弹判定错误");

        // 覆写临界角之后，同一角度不再跳弹
        RigSpec rig72 = RigParser.parse(plateRig(thinPlate(12f, 72f)));
        check("临界角覆写为 72° 后，同样 75° 入射不再跳弹",
                !Ricochet.rollsOff(rig72.armorAt(0), ap, 75f), "仍判跳弹");
    }

    // ---- [3] 跳弹后果 ----

    private static void testRicochetConsequence() {
        System.out.println("\n[3] 跳弹后果（速度 / 方向 / 后效）");

        RigSpec rig = RigParser.parse(plateRig(thinPlate(12f, 70f)));
        AmmoSpec ap = rig.defaultAmmo();

        // 75° 入射：薄板本来穿得动（12 mm），却被弹飞
        ArmorPenetration pen = ArmorPenetration.resolve(rig, ap, V_MUZZLE,
                10f, 0f, 2f, -0.96593f, 0f, -0.25882f);

        check("该层判为跳弹", pen.layerCount == 1 && pen.layers[0].ricochet,
                "layerCount=" + pen.layerCount);
        check("跳弹层未击穿", !pen.layers[0].hit.penetrated, "却判击穿");
        check("ShellHit 标记为跳弹", pen.layers[0].hit.ricochet, "ricochet 标记缺失");
        check("跳弹后车内后效为 0", close(pen.layers[0].hit.residualEnergyMJ, 0f, 1e-6f),
                "E=" + pen.layers[0].hit.residualEnergyMJ);
        check("跳弹时该着速本可穿透（穿深 > 12 mm）",
                pen.layers[0].hit.penetrationMm > 12f,
                "pen=" + pen.layers[0].hit.penetrationMm);
        check("弹体未进入车内", !pen.penetratedHull, "却判进车");
        check("整车判定为跳弹飞走", pen.ricocheted && !pen.spentInside, "结论错误");

        float vOut = pen.layers[0].speedOutMps;
        check("弹飞后速度低于着速", vOut < V_MUZZLE, "vOut=" + vOut);
        check("临界角上保留约 55% 动能", close(vOut / V_MUZZLE, 0.55f, 0.02f),
                "keep=" + (vOut / V_MUZZLE));

        // 掠射 85°：转正后 80°，比临界角高出 10°
        ArmorPenetration graze = ArmorPenetration.resolve(rig, ap, V_MUZZLE,
                6f, 0f, 0.8f, -0.99619f, 0f, -0.08716f);
        float vGraze = graze.layers[0].speedOutMps;
        check("掠射也判跳弹", graze.layers[0].ricochet, "未判跳弹");
        check("掠射保留的动能多于临界角（损失更小）", vGraze > vOut,
                "graze=" + vGraze + " vs crit=" + vOut);
        check("掠射保留比例不超过上限 92%", vGraze / V_MUZZLE <= 0.9201f,
                "keep=" + (vGraze / V_MUZZLE));

        // speedAfter 单调：越掠射保留越多
        float a70 = Ricochet.speedAfter(ap, V_MUZZLE, 75f, 70f);
        float a80 = Ricochet.speedAfter(ap, V_MUZZLE, 85f, 70f);
        float a89 = Ricochet.speedAfter(ap, V_MUZZLE, 89f, 70f);
        check("speedAfter 随入射角单调增", a70 < a80 && a80 < a89,
                a70 + " / " + a80 + " / " + a89);

        // deflect 镜面反射
        float[] dir = new float[] {0f, 0f, -1f};
        float[] n = new float[] {0f, 0f, 1f};
        Ricochet.deflect(dir, n);
        check("正面撞板法线方向，反射后弹回反方向",
                close(dir[0], 0f, 1e-5f) && close(dir[1], 0f, 1e-5f) && close(dir[2], 1f, 1e-5f),
                dir[0] + "," + dir[1] + "," + dir[2]);

        float[] dir2 = new float[] {0.6f, 0f, -0.8f};
        Ricochet.deflect(dir2, n);
        float len2 = (float) Math.sqrt(dir2[0] * dir2[0] + dir2[1] * dir2[1] + dir2[2] * dir2[2]);
        check("斜入射反射后仍为单位向量", close(len2, 1f, 1e-5f), "len=" + len2);
        check("反射后法向分量反号（0.6, 0, 0.8）",
                close(dir2[0], 0.6f, 1e-5f) && close(dir2[2], 0.8f, 1e-5f),
                dir2[0] + "," + dir2[1] + "," + dir2[2]);
    }

    // ---- [4] 射线几何 ----

    private static void testRayGeometry() {
        System.out.println("\n[4] 射线与板盒求交");

        ArmorPlateSpec p = ArmorPlateSpec.of("T", 0f, 0f, 0f, 1f, 1f, 1f, 50f, 0f, 0f);

        check("从 +z 外侧射入，进入距离正确",
                close(ArmorPenetration.rayEnterT(p, 0f, 0f, 10f, 0f, 0f, -1f), 9f, 1e-4f),
                "t=" + ArmorPenetration.rayEnterT(p, 0f, 0f, 10f, 0f, 0f, -1f));

        check("起点在盒内时进入距离为 0",
                close(ArmorPenetration.rayEnterT(p, 0f, 0f, 0f, 0f, 0f, -1f), 0f, 1e-6f),
                "t=" + ArmorPenetration.rayEnterT(p, 0f, 0f, 0f, 0f, 0f, -1f));

        check("盒在射线背后时无交",
                Float.isNaN(ArmorPenetration.rayEnterT(p, 0f, 0f, -10f, 0f, 0f, -1f)),
                "却判有交");

        check("平行且落在盒外时无交",
                Float.isNaN(ArmorPenetration.rayEnterT(p, 5f, 0f, 10f, 0f, 0f, -1f)),
                "却判有交");

        check("擦过盒面（相切）判为有交",
                !Float.isNaN(ArmorPenetration.rayEnterT(p, 1f, 0f, 10f, 0f, 0f, -1f)),
                "相切被漏");
    }

    // ---- [5] 穿车：正面 ----

    private static void testThroughFront() {
        System.out.println("\n[5] 弹道穿车：正面打 M4 车体");

        RigSpec rig = RigParser.parse(rigText(""));
        rig.defaultArmor();

        // 从车头正前方平射车体（y = 0.5，在首上盒内、低于炮塔）
        ArmorPenetration pen = ArmorPenetration.resolve(rig, V_MUZZLE,
                0f, 0.5f, 20f, 0f, 0f, -1f);

        check("弹道上有 2 块板（首上 → 后部）", pen.platesOnPath == 2,
                "platesOnPath=" + pen.platesOnPath);
        check("两层都被解算", pen.layerCount == 2, "layerCount=" + pen.layerCount);
        check("第 1 层为首上", "GLACIS_UPPER".equals(pen.layers[0].plate.zone),
                pen.layers[0].plate.zone);
        check("第 2 层为车体后部", "HULL_REAR".equals(pen.layers[1].plate.zone),
                pen.layers[1].plate.zone);
        check("层序按距离升序", pen.layers[0].enterM < pen.layers[1].enterM,
                pen.layers[0].enterM + " / " + pen.layers[1].enterM);
        check("首上入射角为 56°（倾角自动生效）",
                close(pen.layers[0].angleFromNormalDeg, 56f, 0.5f),
                "angle=" + pen.layers[0].angleFromNormalDeg);
        check("首上被击穿（51 mm @ 56° 挡不住 75 mm M61）",
                pen.layers[0].hit.penetrated, "未穿");
        check("后部未穿（余速打不动 38 mm）",
                !pen.layers[1].hit.penetrated, "却穿透");
        check("弹体进入车内", pen.penetratedHull, "未进车");
        check("弹体停在车内（没穿出去）",
                pen.stoppedInHull && !pen.throughAndThrough, pen.verdict());
        check("出车余速为 0", close(pen.exitSpeedMps, 0f, 1e-6f), "exit=" + pen.exitSpeedMps);
        check("车内后效为 0.4 MJ 量级（轻伤档）",
                pen.residualEnergyMJ > 0.3f && pen.residualEnergyMJ < 0.5f
                        && pen.residualEnergyMJ < ShellHit.HEAVY_MJ,
                "E=" + pen.residualEnergyMJ);
        check("后效全部来自首上那一层",
                close(pen.residualEnergyMJ, pen.layers[0].hit.residualEnergyMJ, 1e-4f),
                "总=" + pen.residualEnergyMJ + " 层=" + pen.layers[0].hit.residualEnergyMJ);
        check("打进车体（而非跳弹）", !pen.ricocheted, "却判跳弹");
    }

    // ---- [6] 穿车：侧面 ----

    private static void testThroughSide() {
        System.out.println("\n[6] 弹道穿车：侧面打 M4 车体");

        RigSpec rig = RigParser.parse(rigText(""));
        rig.defaultArmor();

        ArmorPenetration pen = ArmorPenetration.resolve(rig, V_MUZZLE,
                20f, 0f, 0f, -1f, 0f, 0f);

        check("弹道上有 2 块板（右甲 → 左甲）", pen.platesOnPath == 2,
                "platesOnPath=" + pen.platesOnPath);
        check("两层都被解算", pen.layerCount == 2, "layerCount=" + pen.layerCount);
        check("第 1 层为右侧甲", "HULL_SIDE_R".equals(pen.layers[0].plate.zone),
                pen.layers[0].plate.zone);
        check("第 2 层为左侧甲", "HULL_SIDE_L".equals(pen.layers[1].plate.zone),
                pen.layers[1].plate.zone);
        check("侧甲入射角为 0°（正打）",
                close(pen.layers[0].angleFromNormalDeg, 0f, 0.5f),
                "angle=" + pen.layers[0].angleFromNormalDeg);
        check("两侧都被击穿（75 mm 打 38 mm 侧甲）",
                pen.layers[0].hit.penetrated && pen.layers[1].hit.penetrated, "有层未穿");
        check("判定为贯穿整车", pen.throughAndThrough, pen.verdict());
        check("出车余速数百 m/s",
                pen.exitSpeedMps > 300f && pen.exitSpeedMps < 500f,
                "exit=" + pen.exitSpeedMps);
        check("每层出口余速低于入口余速",
                pen.layers[0].speedOutMps < pen.layers[0].speedInMps
                        && pen.layers[1].speedOutMps < pen.layers[1].speedInMps,
                "层内能量未衰减");
        check("层间余速链式衔接（首层出速 = 次层入速）",
                close(pen.layers[1].speedInMps, pen.layers[0].speedOutMps, 1e-3f),
                pen.layers[1].speedInMps + " vs " + pen.layers[0].speedOutMps);
        check("首层入速等于炮口初速",
                close(pen.layers[0].speedInMps, V_MUZZLE, 1e-3f),
                "in=" + pen.layers[0].speedInMps);
        check("弹体没留在车里", !pen.spentInside, "却判留在车内");
        check("车内后效为两层之和",
                close(pen.residualEnergyMJ,
                        pen.layers[0].hit.residualEnergyMJ + pen.layers[1].hit.residualEnergyMJ,
                        1e-3f), "E=" + pen.residualEnergyMJ);
        check("侧射后效显著高于正射（现实：侧射更致命）",
                pen.residualEnergyMJ > 1.0f, "E=" + pen.residualEnergyMJ);
        check("侧射后效达到重创档", pen.residualEnergyMJ >= ShellHit.HEAVY_MJ,
                "E=" + pen.residualEnergyMJ);
    }

    // ---- [7] 打空 ----

    private static void testNothingHit() {
        System.out.println("\n[7] 打空与边界");

        RigSpec rig = RigParser.parse(rigText(""));
        rig.defaultArmor();

        ArmorPenetration miss = ArmorPenetration.resolve(rig, V_MUZZLE,
                0f, 1.60f, 20f, 0f, 0f, -1f);
        check("从炮塔顶上掠过：弹道上没有板", miss.platesOnPath == 0,
                "platesOnPath=" + miss.platesOnPath);
        check("打空无层结果", miss.layerCount == 0, "layerCount=" + miss.layerCount);
        check("打空不进车、无后效",
                !miss.penetratedHull && close(miss.residualEnergyMJ, 0f, 1e-6f),
                "E=" + miss.residualEnergyMJ);

        ArmorPenetration zero = ArmorPenetration.resolve(rig, V_MUZZLE,
                0f, 2f, 0f, 0f, 0f, 0f);
        check("零向量方向退化为'从天而降'且不抛异常",
                zero != null && zero.entrySpeedMps == V_MUZZLE, "退化处理失败");

        boolean threw = false;
        try {
            ArmorPenetration.resolve(new RigSpec(), V_MUZZLE, 0f, 0f, 0f, 0f, 0f, -1f);
        } catch (RuntimeException e) {
            threw = true;
        }
        check("无装甲数据的车拒绝解算（不静默给 0）", threw, "未抛异常");
    }

    // ---- [8] 层数截断 ----

    private static void testTruncation() {
        System.out.println("\n[8] 层数截断保护");

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            sb.append("armor.").append(i).append(".zone = PLATE_").append(i).append("\n");
            sb.append("armor.").append(i).append(".x = 0\n");
            sb.append("armor.").append(i).append(".y = 0\n");
            sb.append("armor.").append(i).append(".z = 0\n");
            sb.append("armor.").append(i).append(".hw = 2\n");
            sb.append("armor.").append(i).append(".hh = 1\n");
            sb.append("armor.").append(i).append(".hd = 0.5\n");
            sb.append("armor.").append(i).append(".thicknessMm = 5\n");
        }
        RigSpec rig = RigParser.parse(plateRig(sb.toString()));
        check("12 块重叠薄板都在弹道上", rig.armorCount == 12, "count=" + rig.armorCount);

        ArmorPenetration pen = ArmorPenetration.resolve(rig, V_MUZZLE,
                0f, 0f, 10f, 0f, 0f, -1f);
        check("层数被 MAX_LAYERS 截断",
                pen.layerCount == ArmorPenetration.MAX_LAYERS && pen.truncated,
                "layerCount=" + pen.layerCount + " truncated=" + pen.truncated);
        check("截断时不给'贯穿'这种没算完的结论", !pen.throughAndThrough, pen.verdict());
        check("截断时弹体视为留在车内", pen.spentInside, "却判没留在车内");
        check("每层都击穿（5 mm 薄板挡不住 75 mm）",
                pen.layers[0].hit.penetrated && pen.layers[pen.layerCount - 1].hit.penetrated,
                "有层未穿");
    }

    // ---- [9] 与单板接口的一致性 ----

    private static void testSinglePlateCompat() {
        System.out.println("\n[9] 与单板接口的一致性");

        RigSpec rig = RigParser.parse(rigText(""));
        rig.defaultArmor();
        AmmoSpec ap = rig.defaultAmmo();

        // 正打侧甲：单板接口与穿车管线的第 1 层必须同结论
        ArmorHit single = ArmorHit.resolve(rig, ap, V_MUZZLE, 0f, 0.5f, 2.795f, 0f, 0f, -1f);
        ArmorPenetration multi = ArmorPenetration.resolve(rig, ap, V_MUZZLE,
                0f, 0.5f, 20f, 0f, 0f, -1f);
        check("单板与穿车首层命中同一块板",
                single.plateIndex == multi.layers[0].plateIndex,
                single.plateIndex + " vs " + multi.layers[0].plateIndex);
        check("单板与穿车首层入射角一致",
                close(single.angleFromNormalDeg, multi.layers[0].angleFromNormalDeg, 0.5f),
                single.angleFromNormalDeg + " vs " + multi.layers[0].angleFromNormalDeg);
        check("单板与穿车首层穿透结论一致",
                single.hit.penetrated == multi.layers[0].hit.penetrated, "结论不一致");

        // 正打不该触发跳弹（回归护栏：老用例语义不变）
        check("正打侧甲不跳弹", !single.hit.ricochet, "误判跳弹");
        check("正打首上不跳弹",
                !ArmorHit.resolve(rig, ap, V_MUZZLE, 0f, 0.5f, 2.795f, 0f, 0f, -1f).hit.ricochet,
                "误判跳弹");
        check("跳弹的这次命中不给车内后效",
                !ShellHit.ricochet(ap, V_MUZZLE, 12f, 75f).penetrated,
                "跳弹却判击穿");
        check("跳弹结果 severity 为 NONE",
                ShellHit.ricochet(ap, V_MUZZLE, 12f, 75f).severity == ShellHit.Severity.NONE,
                "severity=" + ShellHit.ricochet(ap, V_MUZZLE, 12f, 75f).severity);
    }

    // ---- [10] 文本 ----

    private static void testText() {
        System.out.println("\n[10] 日志文本");

        RigSpec rig = RigParser.parse(rigText(""));
        rig.defaultArmor();

        ArmorPenetration front = ArmorPenetration.resolve(rig, V_MUZZLE,
                0f, 0.5f, 20f, 0f, 0f, -1f);
        String d = front.describe();
        check("穿车描述含层序与结论",
                d.contains("首上") && d.contains("车体后部") && d.contains("结论"),
                d.replace("\n", " | "));
        check("正面结论为'弹体停在车内'", front.verdict().contains("停在车内"),
                front.verdict());

        ArmorPenetration side = ArmorPenetration.resolve(rig, V_MUZZLE,
                20f, 0f, 0f, -1f, 0f, 0f);
        check("侧面结论为'贯穿整车'", side.verdict().contains("贯穿整车"), side.verdict());

        RigSpec rigThin = RigParser.parse(plateRig(thinPlate(12f, 70f)));
        ArmorPenetration bounce = ArmorPenetration.resolve(rigThin, V_MUZZLE,
                10f, 0f, 2f, -0.96593f, 0f, -0.25882f);
        check("跳弹层描述含'跳弹'", bounce.layers[0].describe().contains("跳弹"),
                bounce.layers[0].describe());
        check("跳弹结论含'弹飞'", bounce.verdict().contains("弹飞"), bounce.verdict());
        check("ShellHit 跳弹描述含'弹飞'",
                ShellHit.ricochet(rigThin.defaultAmmo(), V_MUZZLE, 12f, 75f)
                        .describe().contains("弹飞"),
                ShellHit.ricochet(rigThin.defaultAmmo(), V_MUZZLE, 12f, 75f).describe());
    }

    // ---- 工具 ----

    /** 一块 y=0 平面上的薄板，法线朝 +z（facing 0），宽 4 m、高 2 m。 */
    private static String thinPlate(float thicknessMm, float ricochetDeg) {
        return "armor.0.zone = THIN_PLATE\n"
                + "armor.0.x = 0\n"
                + "armor.0.y = 0\n"
                + "armor.0.z = 0\n"
                + "armor.0.hw = 2\n"
                + "armor.0.hh = 1\n"
                + "armor.0.hd = 0.5\n"
                + "armor.0.thicknessMm = " + thicknessMm + "\n"
                + "armor.0.slopeDeg = 0\n"
                + "armor.0.facingDeg = 0\n"
                + "armor.0.ricochetDeg = " + ricochetDeg + "\n";
    }

    private static String plateRig(String extra) {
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

    private static String rigText(String extra) {
        return plateRig(extra);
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

    private M3ArmorPierceSelfTest() { }
}
