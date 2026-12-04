package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.Ballistics;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.ShellHit;
import coft.sim.SimClock;

/**
 * M3 火力自检：外弹道 + 穿深 + 命中分级。
 *
 * 这里验的不是"打起来爽不爽"，而是**数字对不对得上现实**：
 * 75mm M61 的已知数据（792 m/s / 6.8 kg / 0 m 垂直穿深约 100 mm / 1000 m 穿深约 84 mm）
 * 必须能从公式里自然长出来，而不是靠表格抄进去。
 * 抄表只能覆盖抄过的那几台车，公式能覆盖 164 台。
 */
public final class M3FireSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    private static final String RIG_TEXT =
            "# 中坦物理\n"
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
            + "elevMin = -8\n"
            + "elevMax = 20\n"
            + "elevRate = 10\n"
            + "muzzleSpeed = 792\n"
            + "shellMass = 6.8\n"
            + "caliber = 75\n"
            + "shellDragCd = 0.30\n"
            + "penCoeff = 1.0\n"
            + "normalGainDeg = 5\n";

    public static void main(String[] args) {
        testParse();
        testMuzzleEnergy();
        testTrajectory1000();
        testTrajectory2000();
        testPenetrationTable();
        testPenetrationScaling();
        testZeroSpeed();
        testEquivalentThickness();
        testHitResolve();
        testElevationSolve();
        testDeterminism();
        testConvergence();
        testBudget();
        testFireErrors();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M3 火力自检全部通过。");
    }

    private static void testParse() {
        System.out.println();
        System.out.println("[1] 弹种字段解析");
        RigSpec r = RigParser.parse(RIG_TEXT);
        check("shellDragCd = 0.30", Math.abs(r.shellDragCd - 0.30f) < 1e-5f, "实际 " + r.shellDragCd);
        check("penCoeff = 1.0", Math.abs(r.penCoeff - 1.0f) < 1e-5f, "实际 " + r.penCoeff);
        check("normalGainDeg = 5", Math.abs(r.normalGainDeg - 5f) < 1e-5f, "实际 " + r.normalGainDeg);
        check("未知字段为 0", r.unknownFields == 0, "实际 " + r.unknownFields);
    }

    private static void testMuzzleEnergy() {
        System.out.println();
        System.out.println("[2] 炮口动能");
        RigSpec r = RigParser.parse(RIG_TEXT);
        float e = Ballistics.muzzleEnergyMJ(r);
        System.out.printf("       ½·6.8·792² = %.4f MJ（现实 75mm M61 约 2.1 MJ）%n", e);
        check("炮口动能 ∈ [1.9, 2.4] MJ", e > 1.9f && e < 2.4f, "实际 " + e);
    }

    private static void testTrajectory1000() {
        System.out.println();
        System.out.println("[3] 1000 m 弹道（现实：着速约 700 m/s、飞行约 1.35 s、下坠约 9 m）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics b = new Ballistics(r);
        b.fire(0f, 0f);
        int guard = 0;
        while (b.z < 1000f && guard++ < 10000) {
            b.step(SimClock.STEP);
        }
        float drop = -b.y;
        System.out.printf("       着速 %.2f m/s，飞行 %.4f s，下坠 %.3f m%n", b.speed, b.flightTime, drop);
        check("着速 ∈ [670, 730] m/s", b.speed > 670f && b.speed < 730f, "实际 " + b.speed);
        check("飞行时间 ∈ [1.2, 1.5] s", b.flightTime > 1.2f && b.flightTime < 1.5f, "实际 " + b.flightTime);
        check("下坠 ∈ [6, 12] m", drop > 6f && drop < 12f, "实际 " + drop);
        check("降速 < 150 m/s", (792f - b.speed) < 150f, "实际 " + (792f - b.speed));
    }

    private static void testTrajectory2000() {
        System.out.println();
        System.out.println("[4] 2000 m 弹道（现实：着速约 620 m/s）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics b = new Ballistics(r);
        b.fire(0f, 0f);
        int guard = 0;
        while (b.z < 2000f && guard++ < 20000) {
            b.step(SimClock.STEP);
        }
        System.out.printf("       着速 %.2f m/s，飞行 %.4f s，下坠 %.3f m%n", b.speed, b.flightTime, -b.y);
        check("着速 ∈ [590, 660] m/s", b.speed > 590f && b.speed < 660f, "实际 " + b.speed);
        check("着速低于 1000 m 处（阻力持续做功）", b.speed < 700f, "实际 " + b.speed);
    }

    private static void testPenetrationTable() {
        System.out.println();
        System.out.println("[5] 穿深-距离表（现实 M61：0m ≈ 100、1000m ≈ 84、2000m ≈ 70 mm）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        float[] ranges = { 0f, 500f, 1000f, 1500f, 2000f };
        float pen1000 = 0f;
        float pen2000 = 0f;
        System.out.println("       距离 m |  着速 m/s |  穿深 mm | 40mm/60° 靶");
        for (float range : ranges) {
            float[] st = Ballistics.speedTimeAtRange(r, range);
            float pen = Ballistics.penetrationMm(r, st[0]);
            ShellHit h = ShellHit.resolve(r, st[0], 40f, 60f);
            if (range == 1000f) {
                pen1000 = pen;
            }
            if (range == 2000f) {
                pen2000 = pen;
            }
            System.out.printf("       %6.0f | %9.2f | %8.2f | %s%n",
                    range, st[0], pen, h.penetrated ? "穿（" + h.severity + "）" : "未穿");
        }
        check("0 m 穿深 ∈ [90, 110] mm", Ballistics.penetrationMm(r, 792f) > 90f
                && Ballistics.penetrationMm(r, 792f) < 110f, "实际 " + Ballistics.penetrationMm(r, 792f));
        check("1000 m 穿深 ∈ [75, 92] mm", pen1000 > 75f && pen1000 < 92f, "实际 " + pen1000);
        check("2000 m 穿深 ∈ [62, 78] mm", pen2000 > 62f && pen2000 < 78f, "实际 " + pen2000);
        check("穿深随距离单调递减", pen2000 < pen1000 && pen1000 < Ballistics.penetrationMm(r, 792f));
    }

    private static void testPenetrationScaling() {
        System.out.println();
        System.out.println("[6] de Marre 缩放：弹重 ^0.5、初速 ^1.43、口径 ^-1.07");
        RigSpec base = RigParser.parse(RIG_TEXT);
        float p0 = Ballistics.penetrationMm(base, 792f);

        RigSpec heavy = RigParser.parse(RIG_TEXT + "shellMass = 13.6\n");
        float ph = Ballistics.penetrationMm(heavy, 792f);
        float ratioM = ph / p0;
        check("弹重 ×2 → 穿深 ×√2", Math.abs(ratioM - 1.41421f) < 0.001f, "实际 " + ratioM);

        RigSpec fast = RigParser.parse(RIG_TEXT + "muzzleSpeed = 871.2\n");
        float pf = Ballistics.penetrationMm(fast, 871.2f);
        float ratioV = pf / p0;
        check("初速 ×1.1 → 穿深 ×1.1^1.43", Math.abs(ratioV - 1.14604f) < 0.0005f, "实际 " + ratioV);

        RigSpec big = RigParser.parse(RIG_TEXT + "caliber = 150\n");
        float pb = Ballistics.penetrationMm(big, 792f);
        float ratioD = pb / p0;
        check("口径 ×2 → 穿深 ×0.477", Math.abs(ratioD - 0.47706f) < 0.001f, "实际 " + ratioD);

        RigSpec apcr = RigParser.parse(RIG_TEXT + "penCoeff = 1.4\n");
        check("弹种系数线性进入穿深",
                Math.abs(Ballistics.penetrationMm(apcr, 792f) / p0 - 1.4f) < 1e-3f);
    }

    private static void testZeroSpeed() {
        System.out.println();
        System.out.println("[7] 零速无穿深（公式不许有常数项）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        check("着速 0 → 穿深 0", Ballistics.penetrationMm(r, 0f) == 0f);
        check("着速为负 → 穿深 0", Ballistics.penetrationMm(r, -100f) == 0f);
        check("低速穿深远小于标定", Ballistics.penetrationMm(r, 100f) < 8f,
                "实际 " + Ballistics.penetrationMm(r, 100f));
    }

    private static void testEquivalentThickness() {
        System.out.println();
        System.out.println("[8] 倾角等效厚度（cos 律 + 转正角）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        float eq0 = Ballistics.equivalentThicknessMm(r, 100f, 0f);
        float eq60 = Ballistics.equivalentThicknessMm(r, 100f, 60f);
        float eqGain0 = Ballistics.equivalentThicknessMm(RigParser.parse(RIG_TEXT + "normalGainDeg = 0\n"),
                100f, 60f);
        System.out.printf("       100 mm：0° → %.1f，60°（转正 5°）→ %.1f，60°（无转正）→ %.1f mm%n",
                eq0, eq60, eqGain0);
        check("0° 等效 = 名义厚度", Math.abs(eq0 - 100f) < 0.01f, "实际 " + eq0);
        check("60° 有转正 ≈ 174.3 mm", Math.abs(eq60 - 174.34f) < 0.5f, "实际 " + eq60);
        check("转正让等效厚度变小", eq60 < eqGain0, eq60 + " vs " + eqGain0);
        check("90° 不除以零、封顶", Ballistics.equivalentThicknessMm(r, 100f, 89f) < 1200f);
    }

    private static void testHitResolve() {
        System.out.println();
        System.out.println("[9] 命中分级（后效能量 = ½mv² × (1 − 等效/穿深)）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        ShellHit thin = ShellHit.resolve(r, 792f, 5f, 0f);
        ShellHit mid = ShellHit.resolve(r, 792f, 30f, 0f);
        ShellHit edge = ShellHit.resolve(r, 792f, 90f, 0f);
        ShellHit sloped = ShellHit.resolve(r, 792f, 35f, 60f);
        ShellHit exact = ShellHit.resolve(r, 792f, 100f, 0f);
        ShellHit thick = ShellHit.resolve(r, 792f, 120f, 0f);
        ShellHit thickSlope = ShellHit.resolve(r, 792f, 80f, 60f);
        for (ShellHit h : new ShellHit[] { thin, mid, edge, sloped, exact, thick, thickSlope }) {
            System.out.println("       " + h.describe());
        }
        check("5 mm 正对 → 摧毁", thin.severity == ShellHit.Severity.KILL);
        check("30 mm 正对 → 重创", mid.severity == ShellHit.Severity.HEAVY);
        check("90 mm 正对 → 击穿轻伤", edge.penetrated && edge.severity == ShellHit.Severity.LIGHT);
        check("35 mm 60° → 击穿重创", sloped.penetrated && sloped.severity == ShellHit.Severity.HEAVY);
        check("恰等于穿深能力 → 判未穿（不留运气口）", !exact.penetrated && exact.severity == ShellHit.Severity.NONE);
        check("120 mm 正对 → 未穿", !thick.penetrated, "余量 " + thick.residualMm);
        check("80 mm 60° → 未穿（等效 139 mm）", !thickSlope.penetrated);
        check("未穿时后效恒为 0", thick.residualEnergyMJ == 0f && thickSlope.residualEnergyMJ == 0f);
        check("靶越厚后效越小", edge.residualEnergyMJ < mid.residualEnergyMJ
                && mid.residualEnergyMJ < thin.residualEnergyMJ);
    }

    private static void testElevationSolve() {
        System.out.println();
        System.out.println("[10] 弹道解算：1000 m 该抬多少度（现实约 0.5°）");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics b = new Ballistics(r);
        float el1000 = b.solveElevationDeg(1000f);
        float el2000 = b.solveElevationDeg(2000f);
        float[] st = Ballistics.speedTimeAtRange(r, 1000f);
        System.out.printf("       1000 m 仰角 %.4f°，2000 m 仰角 %.4f°；解算后 1000 m 着速 %.2f m/s%n",
                el1000, el2000, st[0]);
        check("1000 m 仰角 ∈ [0.3°, 0.9°]", el1000 > 0.3f && el1000 < 0.9f, "实际 " + el1000);
        check("远距离需要更大仰角", el2000 > el1000, el2000 + " vs " + el1000);
        check("解算后 1000 m 着速与平射接近（差 < 12 m/s）", Math.abs(st[0] - 701f) < 12f, "实际 " + st[0]);
        check("0 m 解算退化为 0", b.solveElevationDeg(0f) == 0f);
    }

    private static void testDeterminism() {
        System.out.println();
        System.out.println("[11] 确定性：同参数两发炮弹逐位一致");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics a = new Ballistics(r);
        Ballistics c = new Ballistics(r);
        a.fire(37f, 3.5f);
        c.fire(37f, 3.5f);
        boolean same = true;
        String diff = "";
        for (int i = 0; i < 300; i++) {
            a.step(SimClock.STEP);
            c.step(SimClock.STEP);
            if (a.x != c.x || a.y != c.y || a.z != c.z || a.speed != c.speed) {
                same = false;
                diff = "第 " + i + " 步 (" + a.x + "," + a.y + ") vs (" + c.x + "," + c.y + ")";
                break;
            }
        }
        check("300 步逐位一致", same, diff);
        System.out.printf("       终态 pos(%.4f, %.4f, %.4f) speed %.4f%n", a.x, a.y, a.z, a.speed);
        check("方位角生效（z 为主但 x 非零）", Math.abs(a.x) > 1f && Math.abs(a.z) > 1f);
    }

    private static void testConvergence() {
        System.out.println();
        System.out.println("[12] 子步收敛：60Hz 与 120Hz 的着速差应可忽略");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics slow = new Ballistics(r);
        Ballistics fast = new Ballistics(r);
        slow.fire(0f, 0f);
        fast.fire(0f, 0f);
        int guard = 0;
        while (slow.z < 800f && guard++ < 10000) {
            slow.step(SimClock.STEP);
        }
        guard = 0;
        while (fast.z < 800f && guard++ < 20000) {
            fast.step(SimClock.STEP * 0.5f);
        }
        float diff = Math.abs(slow.speed - fast.speed) / slow.speed;
        System.out.printf("       60Hz %.4f m/s vs 120Hz %.4f m/s（差 %.4f%%）%n",
                slow.speed, fast.speed, diff * 100f);
        check("着速差 < 1%", diff < 0.01f, "实际 " + (diff * 100f) + "%");
    }

    private static void testBudget() {
        System.out.println();
        System.out.println("[13] 40 发炮弹 × 600 步的 CPU 预算");
        RigSpec r = RigParser.parse(RIG_TEXT);
        Ballistics[] shells = new Ballistics[40];
        for (int i = 0; i < shells.length; i++) {
            shells[i] = new Ballistics(r);
            shells[i].fire((i * 7f) % 60f, 5f);
        }
        long t0 = System.nanoTime();
        for (int s = 0; s < 600; s++) {
            for (Ballistics b : shells) {
                b.step(SimClock.STEP);
            }
        }
        long ns = System.nanoTime() - t0;
        double msPerStep = ns / 1e6 / 600;
        System.out.printf("       40 发 × 600 步 = %.3f ms，单步 %.4f ms%n", ns / 1e6, msPerStep);
        check("单步 ≤ 1 ms", msPerStep <= 1.0, "实际 " + msPerStep);
    }

    private static void testFireErrors() {
        System.out.println();
        System.out.println("[14] 弹种非法值必须当场拦下");
        check("shellDragCd = 0 被拒", err("shellDragCd = 0\n", "shellDragCd"));
        check("shellDragCd = 3 被拒", err("shellDragCd = 3\n", "shellDragCd"));
        check("penCoeff = 0 被拒", err("penCoeff = 0\n", "penCoeff"));
        check("penCoeff = 9 被拒", err("penCoeff = 9\n", "penCoeff"));
        check("normalGainDeg 负数被拒", err("normalGainDeg = -1\n", "normalGainDeg"));
        check("normalGainDeg = 40 被拒", err("normalGainDeg = 40\n", "normalGainDeg"));
        check("弹种字段可为 0 转正", !err(RIG_TEXT + "normalGainDeg = 0\n", "normalGainDeg"));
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

    private M3FireSelfTest() { }
}
