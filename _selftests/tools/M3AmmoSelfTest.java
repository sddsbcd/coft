package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.AmmoKind;
import coft.sim.AmmoRack;
import coft.sim.AmmoSpec;
import coft.sim.Ballistics;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;
import coft.sim.SimClock;

/**
 * M3 弹药自检：弹种表 + 装填机制。
 *
 * 验两件事：
 *   1. 五种破甲机理各自长对形状 —— APCBC 近距不如 APCR、远距反超；HEAT 与着速无关；
 *      长杆弹穿深与杆长成正比；榴弹只有口径的零头。这些形状是现实里量出来的**趋势**，
 *      公式必须自己长出来，而不是靠表里抄死；
 *   2. 装填按现实走 —— 一发一装、换弹种更慢、退膛还弹、打光不凭空上弹。
 */
public final class M3AmmoSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 无 ammo 段的老 rig 文本（M3 时期写法，必须继续能跑）。 */
    private static final String LEGACY_TEXT =
            "mass = 30400\n"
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
            + "elevMin = -8\n"
            + "elevMax = 20\n"
            + "elevRate = 10\n"
            + "muzzleSpeed = 792\n"
            + "shellMass = 6.8\n"
            + "caliber = 75\n"
            + "shellDragCd = 0.30\n"
            + "penCoeff = 1.0\n"
            + "normalGainDeg = 5\n";

    /** 75mm 四弹种配弹（M4 实车携弹 90 发，这里 40+12+8+20）。 */
    private static final String AMMO_TEXT =
            "ammoSwitchSec = 3\n"
            + "ammo.0.kind = KE_FULL\n"
            + "ammo.0.name = m61_apcbc\n"
            + "ammo.0.speed = 792\n"
            + "ammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\n"
            + "ammo.0.dragCd = 0.30\n"
            + "ammo.0.penCoeff = 1.0\n"
            + "ammo.0.normalGainDeg = 5\n"
            + "ammo.0.reloadSec = 5\n"
            + "ammo.0.count = 40\n"
            + "ammo.1.kind = KE_SUBCAL\n"
            + "ammo.1.name = m93_apcr\n"
            + "ammo.1.speed = 1037\n"
            + "ammo.1.mass = 4.1\n"
            + "ammo.1.caliber = 75\n"
            + "ammo.1.dragCd = 0.35\n"
            + "ammo.1.penCoeff = 1.16\n"
            + "ammo.1.normalGainDeg = 2\n"
            + "ammo.1.reloadSec = 5\n"
            + "ammo.1.count = 12\n"
            + "ammo.2.kind = HEAT\n"
            + "ammo.2.name = m66_heat\n"
            + "ammo.2.speed = 460\n"
            + "ammo.2.mass = 6.0\n"
            + "ammo.2.caliber = 75\n"
            + "ammo.2.dragCd = 0.35\n"
            + "ammo.2.penCoeff = 1.0\n"
            + "ammo.2.reloadSec = 6\n"
            + "ammo.2.count = 8\n"
            + "ammo.3.kind = HE\n"
            + "ammo.3.name = m48_he\n"
            + "ammo.3.speed = 463\n"
            + "ammo.3.mass = 6.6\n"
            + "ammo.3.caliber = 75\n"
            + "ammo.3.dragCd = 0.30\n"
            + "ammo.3.reloadSec = 6\n"
            + "ammo.3.count = 20\n";

    private static final String RIG_TEXT = LEGACY_TEXT + AMMO_TEXT;

    public static void main(String[] args) {
        testAmmoTable();
        testLegacyCompat();
        testKindPenetration();
        testSubcalTradeoff();
        testHeatVsSpeed();
        testLongRod();
        testAngleByKind();
        testRackBasic();
        testRackSwap();
        testRackInterrupt();
        testRackDry();
        testRackConservation();
        testRackDeterminism();
        testBudget();
        testAmmoErrors();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M3 弹药自检全部通过。");
    }

    private static void testAmmoTable() {
        System.out.println();
        System.out.println("[1] 弹种表解析");
        RigSpec r = RigParser.parse(RIG_TEXT);
        check("4 个弹种", r.ammoCount == 4, "实际 " + r.ammoCount);
        check("0 号 = 全口径动能弹", r.ammo[0].kind == AmmoKind.KE_FULL);
        check("1 号 = 次口径硬芯", r.ammo[1].kind == AmmoKind.KE_SUBCAL);
        check("2 号 = 破甲弹", r.ammo[2].kind == AmmoKind.HEAT);
        check("3 号 = 榴弹", r.ammo[3].kind == AmmoKind.HE);
        check("APCR 初速 1037 m/s", Math.abs(r.ammo[1].speed - 1037f) < 1e-4f, "实际 " + r.ammo[1].speed);
        check("HEAT 装填 6 s", Math.abs(r.ammo[2].reloadSec - 6f) < 1e-5f, "实际 " + r.ammo[2].reloadSec);
        check("携弹 40/12/8/20", r.ammo[0].count == 40 && r.ammo[1].count == 12
                && r.ammo[2].count == 8 && r.ammo[3].count == 20);
        check("换弹种耗时 3 s", Math.abs(r.ammoSwitchSec - 3f) < 1e-5f);
        check("默认弹 = 0 号", r.defaultAmmo() == r.ammo[0]);
        check("顶层火力字段仍可读", Math.abs(r.muzzleSpeed - 792f) < 1e-5f);
        check("无未知字段", r.unknownFields == 0, "实际 " + r.unknownFields);
        check("预设弹自身合法", AmmoSpec.preset75Apcbc().isValid()
                && AmmoSpec.preset75Apcr().isValid()
                && AmmoSpec.preset75Heat().isValid()
                && AmmoSpec.preset120LongRod().isValid());
        check("预设 APCR 与包文本同值",
                Math.abs(AmmoSpec.preset75Apcr().speed - r.ammo[1].speed) < 1e-4f
                        && Math.abs(AmmoSpec.preset75Apcr().penCoeff - r.ammo[1].penCoeff) < 1e-5f);
    }

    private static void testLegacyCompat() {
        System.out.println();
        System.out.println("[2] 老 rig 文本零改动兼容（无 ammo 段 → 合成默认弹）");
        RigSpec legacy = RigParser.parse(LEGACY_TEXT);
        check("合成 1 个弹种", legacy.ammoCount == 1, "实际 " + legacy.ammoCount);
        check("合成弹为全口径动能弹", legacy.defaultAmmo().kind == AmmoKind.KE_FULL);
        check("初速取顶层 muzzleSpeed", Math.abs(legacy.defaultAmmo().speed - 792f) < 1e-5f);
        check("弹重取顶层 shellMass", Math.abs(legacy.defaultAmmo().mass - 6.8f) < 1e-5f);
        check("系数取顶层 penCoeff", Math.abs(legacy.defaultAmmo().penCoeff - 1f) < 1e-5f);
        float p = Ballistics.penetrationMm(legacy, 792f);
        check("0 m 穿深仍为 100 mm（M3 行为不变）", Math.abs(p - 100f) < 0.01f, "实际 " + p);
        check("阻力仍走原参数",
                Math.abs(Ballistics.dragFactor(legacy) - Ballistics.dragFactor(legacy.defaultAmmo())) < 1e-9f);
        check("0° 等效厚度不变", Math.abs(Ballistics.equivalentThicknessMm(legacy, 100f, 0f) - 100f) < 0.01f);
    }

    private static void testKindPenetration() {
        System.out.println();
        System.out.println("[3] 五种破甲机理的 0 m 垂直穿深");
        RigSpec r = RigParser.parse(RIG_TEXT);
        float pFull = Ballistics.penetrationMm(r.ammo[0], r.ammo[0].speed);
        float pSub = Ballistics.penetrationMm(r.ammo[1], r.ammo[1].speed);
        float pHeat = Ballistics.penetrationMm(r.ammo[2], r.ammo[2].speed);
        float pHe = Ballistics.penetrationMm(r.ammo[3], r.ammo[3].speed);
        float pRod = Ballistics.penetrationMm(AmmoSpec.preset120LongRod(), 1700f);
        System.out.printf("       APCBC %.1f mm | APCR %.1f mm | HEAT %.1f mm | HE %.1f mm | 120mm 长杆 %.1f mm%n",
                pFull, pSub, pHeat, pHe, pRod);
        check("APCBC ∈ [99, 101] mm", pFull > 99f && pFull < 101f, "实际 " + pFull);
        check("APCR ∈ [130, 145] mm（现实 0 m 约 139）", pSub > 130f && pSub < 145f, "实际 " + pSub);
        check("HEAT = 1.2 × 口径 = 90 mm", Math.abs(pHeat - 90f) < 0.01f, "实际 " + pHeat);
        check("HE = 0.3 × 口径 = 22.5 mm", Math.abs(pHe - 22.5f) < 0.01f, "实际 " + pHe);
        check("120mm 长杆 ∈ [580, 700] mm（现实约 650）", pRod > 580f && pRod < 700f, "实际 " + pRod);
        check("量级关系：长杆 > APCR > APCBC > HEAT > HE",
                pRod > pSub && pSub > pFull && pFull > pHeat && pHeat > pHe);
    }

    private static void testSubcalTradeoff() {
        System.out.println();
        System.out.println("[4] APCR 的现实取舍：近距强于 APCBC、远距反被反超");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoSpec full = r.ammo[0];
        AmmoSpec sub = r.ammo[1];
        float[] ranges = { 0f, 500f, 1000f, 1500f, 2000f };
        System.out.println("       距离 m | APCBC 着速/穿深 | APCR 着速/穿深");
        float penFull2000 = 0f;
        float penSub2000 = 0f;
        float vSub0 = sub.speed;
        float vSub2000 = 0f;
        for (float rng : ranges) {
            float[] sf = Ballistics.speedTimeAtRange(full, r, rng);
            float[] ss = Ballistics.speedTimeAtRange(sub, r, rng);
            float pf = Ballistics.penetrationMm(full, sf[0]);
            float ps = Ballistics.penetrationMm(sub, ss[0]);
            if (rng == 2000f) {
                penFull2000 = pf;
                penSub2000 = ps;
                vSub2000 = ss[0];
            }
            System.out.printf("       %6.0f | %7.1f / %5.1f | %7.1f / %5.1f%n", rng, sf[0], pf, ss[0], ps);
        }
        check("0 m：APCR 强于 APCBC", Ballistics.penetrationMm(sub, sub.speed)
                > Ballistics.penetrationMm(full, full.speed));
        check("2000 m：APCR 反而弱于 APCBC（交叉存在）", penSub2000 < penFull2000,
                "APCR " + penSub2000 + " vs APCBC " + penFull2000);
        float dropSub = (vSub0 - vSub2000) / vSub0;
        check("APCR 速度衰减比 > 30%（弹轻断面比能低）", dropSub > 0.30f, "实际 " + (dropSub * 100f) + "%");
    }

    private static void testHeatVsSpeed() {
        System.out.println();
        System.out.println("[5] HEAT 穿深与着速无关（射流，不吃动能）");
        AmmoSpec heat = AmmoSpec.preset75Heat();
        float p0 = Ballistics.penetrationMm(heat, 0f);
        float p100 = Ballistics.penetrationMm(heat, 100f);
        float p460 = Ballistics.penetrationMm(heat, 460f);
        float p1200 = Ballistics.penetrationMm(heat, 1200f);
        System.out.printf("       着速 0/100/460/1200 → %.1f / %.1f / %.1f / %.1f mm%n", p0, p100, p460, p1200);
        check("HEAT 静止也有穿深（不是动能弹）", p0 > 0f);
        check("HEAT 100 m/s 与 1200 m/s 穿深相同", p100 == p1200);
        check("HEAT 全速域恒为 90 mm", p0 == p460 && p460 == p1200);
        check("动能弹零速归零（对照）",
                Ballistics.penetrationMm(AmmoSpec.preset75Apcbc(), 0f) == 0f
                        && Ballistics.penetrationMm(AmmoSpec.preset75Apcr(), 0f) == 0f);
    }

    private static void testLongRod() {
        System.out.println();
        System.out.println("[6] 长杆弹：穿深 ∝ 杆长（自锐效应），速度近线性且趋于饱和");
        AmmoSpec rod = AmmoSpec.preset120LongRod();
        float p500 = Ballistics.penetrationMm(rod, 1700f);
        AmmoSpec longer = AmmoSpec.preset120LongRod();
        longer.rodLength = 0.6f;
        float p600 = Ballistics.penetrationMm(longer, 1700f);
        float ratio = p600 / p500;
        System.out.printf("       杆长 0.5 m → %.1f mm；0.6 m → %.1f mm（比 %.3f）%n", p500, p600, ratio);
        check("杆长 +20% → 穿深 +20%", Math.abs(ratio - 1.2f) < 0.002f, "实际 " + ratio);
        AmmoSpec tungsten = AmmoSpec.preset120LongRod();
        tungsten.rodDensity = 7000f;
        check("钨芯（17500）强于钢芯（7000）",
                p500 > Ballistics.penetrationMm(tungsten, 1700f));
        float pLow = Ballistics.penetrationMm(rod, 1200f);
        float pHigh = Ballistics.penetrationMm(rod, 2400f);
        check("穿深随速度单调增", pHigh > pLow);
        float dSlow = Ballistics.penetrationMm(rod, 900f) - Ballistics.penetrationMm(rod, 600f);
        float dFast = Ballistics.penetrationMm(rod, 1800f) - Ballistics.penetrationMm(rod, 1500f);
        System.out.printf("       同样 +300 m/s：低速段涨 %.1f mm，高速段只涨 %.1f mm（饱和）%n", dSlow, dFast);
        check("边际递减：同样提速 300 m/s，高速段增益小于低速段", dFast < dSlow * 0.7f,
                "慢 " + dSlow + " vs 快 " + dFast);
    }

    private static void testAngleByKind() {
        System.out.println();
        System.out.println("[7] 倾角效应按弹种分派");
        RigSpec r = RigParser.parse(RIG_TEXT);
        float full60 = Ballistics.equivalentThicknessMm(r.ammo[0], 100f, 60f);
        float sub60 = Ballistics.equivalentThicknessMm(r.ammo[1], 100f, 60f);
        float heat60 = Ballistics.equivalentThicknessMm(r.ammo[2], 100f, 60f);
        float he60 = Ballistics.equivalentThicknessMm(r.ammo[3], 100f, 60f);
        System.out.printf("       100 mm / 60°：APCBC %.1f | APCR %.1f | HEAT %.1f | HE %.1f mm%n",
                full60, sub60, heat60, he60);
        check("APCBC 60° ≈ 174.3 mm（cos55）", Math.abs(full60 - 174.34f) < 0.5f, "实际 " + full60);
        check("APCR 转正小（2°）→ 等效更大", sub60 > full60, sub60 + " vs " + full60);
        check("HEAT 抗倾角：等效远小于动能弹", heat60 < full60 * 0.7f, heat60 + " vs " + full60);
        check("HEAT 60° 等效 ≈ 115.5 mm（半角近似）", Math.abs(heat60 - 115.47f) < 0.5f, "实际 " + heat60);
        check("HE 原样返回名义厚度", Math.abs(he60 - 100f) < 0.01f);
    }

    private static void testRackBasic() {
        System.out.println();
        System.out.println("[8] 装填状态机：一发一装");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack rack = new AmmoRack(r);
        check("出场首发已上膛", rack.chambered());
        check("架内 40 − 膛内 1 = 39", rack.remaining(0) == 39, "实际 " + rack.remaining(0));
        rack.fire();
        check("击发后膛内空", !rack.chambered() && !rack.canFire());
        rack.step(1f);
        check("击发后自动装填同弹种", rack.reloadRemaining() > 4.9f, "实际 " + rack.reloadRemaining());
        check("装填即扣弹", rack.remaining(0) == 38, "实际 " + rack.remaining(0));
        rack.step(4.5f);
        check("4.5 s（未满 5 s）不可击发", !rack.canFire());
        check("装填进度 0.9 附近", rack.loadProgress() > 0.8f && rack.loadProgress() < 1.01f,
                "实际 " + rack.loadProgress());
        rack.step(0.6f);
        check("满 5 s 后待发", rack.canFire());
        check("完成后剩余时间归零", rack.reloadRemaining() == 0f);
        System.out.println("       " + rack.snapshot());
    }

    private static void testRackSwap() {
        System.out.println();
        System.out.println("[9] 换弹种：退膛入架 + 额外换弹耗时");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack swap = new AmmoRack(r);
        check("换弹前膛内有 APCBC", swap.chambered());
        check("选 HEAT 成功", swap.select(2));
        check("换弹种后膛内空", !swap.chambered());
        check("退膛的 APCBC 还回 39 → 40", swap.remaining(0) == 40, "实际 " + swap.remaining(0));
        check("HEAT 装填即扣 1 发（8 → 7）", swap.remaining(2) == 7, "实际 " + swap.remaining(2));
        check("换弹耗时 = reload 6 + switch 3 = 9 s",
                Math.abs(swap.reloadRemaining() - 9f) < 1e-4f, "实际 " + swap.reloadRemaining());
        swap.step(8.5f);
        check("8.5 s 未满，不可击发", !swap.canFire());
        swap.step(0.6f);
        check("9 s 后 HEAT 待发", swap.canFire() && swap.selectedIndex() == 2);
        check("重复选中当前弹种不动装填", swap.select(2));
        check("空膛切换同一弹种不会退弹", swap.remaining(2) == 7, "实际 " + swap.remaining(2));
    }

    private static void testRackInterrupt() {
        System.out.println();
        System.out.println("[10] 装填被切换打断：未装完的弹还回弹药架");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack cut = new AmmoRack(r);
        cut.fire();
        cut.step(1f);
        check("已自动开装 APCBC", cut.reloadRemaining() > 4.9f && cut.remaining(0) == 38,
                "剩余 " + cut.reloadRemaining() + " 架内 " + cut.remaining(0));
        check("切到 APCR", cut.select(1));
        check("未装完的 APCBC 还回 38 → 39", cut.remaining(0) == 39, "实际 " + cut.remaining(0));
        check("APCR 扣 1 发（12 → 11）", cut.remaining(1) == 11, "实际 " + cut.remaining(1));
        check("中断换弹耗时 = 5 + 3 = 8 s",
                Math.abs(cut.reloadRemaining() - 8f) < 1e-4f, "实际 " + cut.reloadRemaining());
        cut.step(8.1f);
        check("8 s 后 APCR 待发", cut.canFire() && cut.selectedIndex() == 1);
    }

    private static void testRackDry() {
        System.out.println();
        System.out.println("[11] 打光：不凭空上弹，可切有余弹的弹种");
        RigSpec r = RigParser.parse(RIG_TEXT + "ammo.0.count = 1\n");
        AmmoRack dry = new AmmoRack(r);
        check("单发弹种：首发在膛、架内为 0", dry.chambered() && dry.remaining(0) == 0);
        dry.fire();
        dry.step(1f);
        check("架内无弹则不装填", dry.reloadRemaining() == 0f && !dry.canFire());
        dry.step(30f);
        check("等 30 s 也不会凭空上弹", !dry.canFire());
        check("切到有余弹的榴弹可行", dry.select(3) && dry.reloadRemaining() > 5.9f,
                "实际 " + dry.reloadRemaining());
        check("越界下标被拒", !dry.select(-1) && !dry.select(99));
        check("打到 0 的弹种选不动", !dry.select(0));
    }

    private static void testRackConservation() {
        System.out.println();
        System.out.println("[12] 弹数守恒：只减不增");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack keep = new AmmoRack(r);
        int t0 = keep.totalRemaining();
        check("初始总弹数 40+12+8+20 = 80（含膛内）", t0 == 80, "实际 " + t0);
        check("首次击发生效", keep.fire());
        keep.step(1f);
        check("装填中空膛击发无效", !keep.fire());
        check("总弹数减 1", keep.totalRemaining() == t0 - 1, "实际 " + keep.totalRemaining());
        keep.step(5f);
        check("装填完成后可再击发", keep.fire());
        check("总弹数减 2", keep.totalRemaining() == t0 - 2, "实际 " + keep.totalRemaining());
    }

    private static void testRackDeterminism() {
        System.out.println();
        System.out.println("[13] 装填状态机确定性：同输入两套状态逐位一致");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack a = new AmmoRack(r);
        AmmoRack b = new AmmoRack(r);
        boolean same = true;
        String diff = "";
        for (int i = 0; i < 600; i++) {
            if (i % 37 == 0) {
                a.select(i % 4);
                b.select(i % 4);
            }
            if (i % 13 == 0) {
                a.fire();
                b.fire();
            }
            a.step(SimClock.STEP);
            b.step(SimClock.STEP);
            if (a.totalRemaining() != b.totalRemaining() || a.canFire() != b.canFire()
                    || a.reloadRemaining() != b.reloadRemaining() || a.selectedIndex() != b.selectedIndex()) {
                same = false;
                diff = "第 " + i + " 步 " + a.snapshot() + " vs " + b.snapshot();
                break;
            }
        }
        check("600 步逐位一致", same, diff);
        System.out.println("       " + a.snapshot());
    }

    private static void testBudget() {
        System.out.println();
        System.out.println("[14] 40 台车 × 600 步装填推进的 CPU 预算");
        RigSpec r = RigParser.parse(RIG_TEXT);
        AmmoRack[] racks = new AmmoRack[40];
        for (int i = 0; i < racks.length; i++) {
            racks[i] = new AmmoRack(r);
        }
        long t0 = System.nanoTime();
        for (int s = 0; s < 600; s++) {
            for (AmmoRack rack : racks) {
                if (s % 60 == 0) {
                    rack.fire();
                }
                rack.step(SimClock.STEP);
            }
        }
        long ns = System.nanoTime() - t0;
        double msPerStep = ns / 1e6 / 600;
        System.out.printf("       40 台 × 600 步 = %.3f ms，单步 %.5f ms%n", ns / 1e6, msPerStep);
        check("单步 ≤ 0.5 ms", msPerStep <= 0.5, "实际 " + msPerStep);
    }

    private static void testAmmoErrors() {
        System.out.println();
        System.out.println("[15] 弹种非法值必须当场拦下");
        check("reloadSec = 0.1 被拒", err(RIG_TEXT + "ammo.0.reloadSec = 0.1\n", "reloadSec"));
        check("reloadSec = 90 被拒", err(RIG_TEXT + "ammo.0.reloadSec = 90\n", "reloadSec"));
        check("count = -1 被拒", err(RIG_TEXT + "ammo.0.count = -1\n", "count"));
        check("下标越界报错", err(RIG_TEXT + "ammo.9.kind = HEAT\n", "下标越界"));
        check("未知弹种名报错", err(RIG_TEXT + "ammo.0.kind = 榴弹\n", "未知弹种"));
        check("长杆弹缺杆长被拒", err(RIG_TEXT + "ammo.1.kind = APFSDS\n", "rodLength"));
        check("弹重为 0 被拒", err(RIG_TEXT + "ammo.0.mass = 0\n", "mass"));
        check("ammoSwitchSec = 40 被拒", err(RIG_TEXT + "ammoSwitchSec = 40\n", "ammoSwitchSec"));
        check("APCR 别名可解析", !err(RIG_TEXT + "ammo.1.kind = APCR\n", "kind"));
        check("HEATFS 别名可解析", !err(RIG_TEXT + "ammo.2.kind = HEATFS\n", "kind"));
        RigSpec extra = RigParser.parse(RIG_TEXT + "ammo.0.foo = 1\n");
        check("未知 ammo 字段只计数不报错", extra.unknownFields == 1, "实际 " + extra.unknownFields);
    }

    private static boolean err(String text, String fragment) {
        try {
            RigParser.parse(text);
            return false;
        } catch (IllegalArgumentException e) {
            return String.valueOf(e.getMessage()).contains(fragment);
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
            failures.add(name + (detail == null || detail.isEmpty() ? "" : "（" + detail + "）"));
            System.out.println("  [失败] " + name + (detail == null || detail.isEmpty() ? "" : " -> " + detail));
        }
    }

    private M3AmmoSelfTest() { }
}
