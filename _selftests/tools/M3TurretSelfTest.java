package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.TurretServo;

/**
 * M3 炮塔伺服自检：把"炮手瞄哪儿"变成"炮塔实际转到哪儿"。
 *
 * 验三件现实的事：
 *   1. 时间账要对 —— 转 90° 花多久，必须和"先加速到 24°/s、再刹车"的解析解对得上，
 *      而不是"到了就行"；全程不许超速率上限、不许超调；
 *   2. 限位与俯仰要真夹住 —— 压到 -8°/20° 就是不动；
 *   3. 稳定器不是外挂 —— 车体转动它反向补偿，但补偿吃同样的速率上限，
 *      急转弯时瞄不准是**应该的**（没有稳定器的二战车，车体一转瞄准线整体跟着漂）。
 */
public final class M3TurretSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    /** 240 Hz 物理步长（与 sim 主循环同档）。 */
    private static final float DT = 1f / 240f;

    public static void main(String[] args) {
        testParse();
        testSlewTime();
        testNoOvershoot();
        testElevLimit();
        testStabilizer();
        testStabilizerLag();
        testDeterminism();
        testBudget();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 炮塔伺服自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    private static void testParse() {
        System.out.println("\n[1] 炮塔伺服字段解析");
        RigSpec sta = RigParser.parse(rigText("stabilizer = 1\n"));
        check("turretAccelDeg = 40", close(sta.turretAccelDeg, 40f, 1e-4f));
        check("elevAccelDeg = 20", close(sta.elevAccelDeg, 20f, 1e-4f));
        check("stabilizer = 1 → 有稳定器", sta.stabilizer);

        RigSpec off = RigParser.parse(rigText("stabilizer = false\n"));
        check("stabilizer = false → 无稳定器", !off.stabilizer);

        RigSpec dflt = RigParser.parse(rigText(""));
        check("不写 stabilizer → 默认无稳定器", !dflt.stabilizer);
        check("不写加速度 → 默认值仍合法", dflt.turretAccelDeg > 0f && dflt.elevAccelDeg > 0f);
        check("未识别字段为零", dflt.unknownFields == 0, "实际 " + dflt.unknownFields);

        check("stabilizer = 2 被拒", parseFails(rigText("stabilizer = 2\n")));
        check("turretAccelDeg = 0 被拒", parseFails(rigText("turretAccelDeg = 0\n")));
        check("turretAccelDeg = 500 被拒", parseFails(rigText("turretAccelDeg = 500\n")));
        check("elevAccelDeg = -5 被拒", parseFails(rigText("elevAccelDeg = -5\n")));
    }

    private static void testSlewTime() {
        System.out.println("\n[2] 转 90° 的时间账（24°/s、40°/s²）");
        RigSpec rig = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo s = new TurretServo(rig);
        float theory = s.slewTimeSec(90f, 0f);
        // 90/24 + 24/40 = 3.75 + 0.6
        check("解析解 4.35 s", close(theory, 4.35f, 0.01f), "实际 " + theory);

        s.aimAt(90f, 0f);
        float t = 0f;
        float peak = 0f;
        float maxYaw = -999f;
        while (t < 6f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
            peak = Math.max(peak, Math.abs(s.yawRateDeg));
            maxYaw = Math.max(maxYaw, s.yawDeg);
        }
        System.out.printf("       实测到位 %.3f s（解析 %.3f s）%n", t, theory);
        check("实测到位时间贴合解析解（±0.15 s）", Math.abs(t - theory) <= 0.15f,
                "实际 " + t + " vs " + theory);
        check("全程不超回转速率上限 24°/s", peak <= 24f + 1e-3f, "峰值 " + peak);
        check("最终方位 = 90°", close(s.yawDeg, 90f, 1e-3f), "实际 " + s.yawDeg);

        System.out.println("[3] 小角度走三角形速度曲线（10°）");
        TurretServo s2 = new TurretServo(rig);
        float tri = s2.slewTimeSec(10f, 0f);
        // 2·√(10/40) = 1.0；加速距离 14.4° > 10°，够不着 24°/s
        check("解析解 1.0 s", close(tri, 1.0f, 0.01f), "实际 " + tri);
        s2.aimAt(10f, 0f);
        float t2 = 0f;
        float peak2 = 0f;
        while (t2 < 3f && !s2.onTarget(1e-4f)) {
            s2.step(DT);
            t2 += DT;
            peak2 = Math.max(peak2, Math.abs(s2.yawRateDeg));
        }
        check("实测 1.0 s 附近", Math.abs(t2 - 1.0f) <= 0.1f, "实际 " + t2);
        check("小角度确实没到 24°/s（走三角形）", peak2 < 24f - 0.5f, "峰值 " + peak2);
    }

    private static void testNoOvershoot() {
        System.out.println("\n[4] 不超调：正转不冲过头、反转不甩过头");
        RigSpec rig = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo s = new TurretServo(rig);
        s.aimAt(90f, 0f);
        float maxYaw = -999f;
        float t = 0f;
        while (t < 6f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
            maxYaw = Math.max(maxYaw, s.yawDeg);
        }
        check("正转 90° 全程不过 90°", maxYaw <= 90f + 1e-3f, "峰值 " + maxYaw);

        s.aimAt(-5f, 0f);
        float minYaw = 999f;
        t = 0f;
        while (t < 8f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
            minYaw = Math.min(minYaw, s.yawDeg);
        }
        check("反转回 -5° 全程不低于 -5°", minYaw >= -5f - 1e-3f, "谷值 " + minYaw);
        check("反转到位", close(s.yawDeg, -5f, 1e-3f), "实际 " + s.yawDeg);
        check("到位后角速度归零", Math.abs(s.yawRateDeg) < 1e-6f, "实际 " + s.yawRateDeg);
    }

    private static void testElevLimit() {
        System.out.println("\n[5] 俯仰限位：压到 -8°/20° 就不动了");
        RigSpec rig = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo s = new TurretServo(rig);

        s.aimAt(0f, 40f);
        check("瞄准线 +40° 被夹到 20°（仰角上限）", close(s.aimElevDeg, 20f, 1e-4f),
                "实际 " + s.aimElevDeg);
        float t = 0f;
        while (t < 6f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
        }
        check("炮管停在 20°，不再往上", close(s.elevDeg, 20f, 1e-3f), "实际 " + s.elevDeg);

        s.aimAt(0f, -30f);
        check("瞄准线 -30° 被夹到 -8°（俯角下限）", close(s.aimElevDeg, -8f, 1e-4f),
                "实际 " + s.aimElevDeg);
        float theory = 28f / 10f + 10f / 20f;   // 28° 行程、10°/s、20°/s²
        check("俯仰解析解 3.3 s", close(s.slewTimeSec(0f, -28f), theory, 0.01f));
        t = 0f;
        while (t < 6f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
        }
        System.out.printf("       俯仰 28° 实测 %.3f s（解析 %.3f s）%n", t, theory);
        check("俯仰时间贴合解析解（±0.15 s）", Math.abs(t - theory) <= 0.15f, "实际 " + t);
        check("炮管停在 -8°", close(s.elevDeg, -8f, 1e-3f), "实际 " + s.elevDeg);
        check("压到限位后角速度归零", Math.abs(s.elevRateDeg) < 1e-6f, "实际 " + s.elevRateDeg);
    }

    private static void testStabilizer() {
        System.out.println("\n[6] 稳定器：车体转 30°，世界系瞄准线要拉回来");
        RigSpec sta = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo s = new TurretServo(sta);
        s.aimAt(90f, 0f);
        float t = 0f;
        while (t < 6f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
        }
        s.carryBodyYaw(30f);
        check("车体转后相对瞄准角反向偏 30°", close(s.aimYawDeg, 60f, 1e-4f), "实际 " + s.aimYawDeg);
        check("此刻炮塔还没跟上，世界方位偏到了 120°", close(s.worldYawDeg(30f), 120f, 1e-3f),
                "实际 " + s.worldYawDeg(30f));
        t = 0f;
        while (t < 4f && !s.onTarget(1e-4f)) {
            s.step(DT);
            t += DT;
        }
        System.out.printf("       补偿 30° 用了 %.3f s（解析 %.3f s）%n",
                t, s.slewTimeSec(-30f, 0f));
        check("炮塔追上，世界系瞄准线回到 90°", close(s.worldYawDeg(30f), 90f, 0.05f),
                "实际 " + s.worldYawDeg(30f));

        System.out.println("[7] 无稳定器：车体转 30°，瞄准线跟着漂走");
        RigSpec no = RigParser.parse(rigText("stabilizer = 0\n"));
        TurretServo n = new TurretServo(no);
        n.aimAt(90f, 0f);
        t = 0f;
        while (t < 6f && !n.onTarget(1e-4f)) {
            n.step(DT);
            t += DT;
        }
        n.carryBodyYaw(30f);
        check("相对瞄准角不变", close(n.aimYawDeg, 90f, 1e-4f), "实际 " + n.aimYawDeg);
        check("炮塔相对角不变", close(n.yawDeg, 90f, 1e-3f), "实际 " + n.yawDeg);
        check("世界方位整体漂到 120°（漂了 30°）", close(n.worldYawDeg(30f), 120f, 1e-3f),
                "实际 " + n.worldYawDeg(30f));
    }

    private static void testStabilizerLag() {
        System.out.println("\n[8] 稳定器不是外挂：车体 25°/s 急转，炮塔补不满");
        RigSpec sta = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo s = new TurretServo(sta);
        float bodyYaw = 0f;
        float t = 0f;
        float worst = 0f;
        while (t < 2f) {
            float d = 25f * DT;
            bodyYaw += d;
            s.carryBodyYaw(d);      // 车体先转
            s.step(DT);             // 炮塔按速率上限去补
            t += DT;
            worst = Math.max(worst, Math.abs(s.worldYawDeg(bodyYaw)));
        }
        System.out.printf("       车体转过 %.1f°，2 s 后残余误差 %.2f°%n", bodyYaw, worst);
        check("车体确实转了 50°", close(bodyYaw, 50f, 0.01f), "实际 " + bodyYaw);
        check("存在残余漂移（稳定器有速率上限，现实如此）", worst > 1f, "残余 " + worst);
        check("残余漂移量级合理（< 12°，主要是起转 0.6 s 的损失）", worst < 12f, "残余 " + worst);
        check("炮塔在尽力反向补偿", s.yawDeg < -40f, "实际 " + s.yawDeg);
        check("相对瞄准角已被带到负侧", s.aimYawDeg < -40f, "实际 " + s.aimYawDeg);
    }

    private static void testDeterminism() {
        System.out.println("\n[9] 确定性：同输入两套伺服逐位一致");
        RigSpec rig = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo a = new TurretServo(rig);
        TurretServo b = new TurretServo(rig);
        for (int i = 0; i < 2400; i++) {
            if (i % 300 == 0) {
                a.aimAt(i % 600 - 300f, (i % 40) - 20f);
                b.aimAt(i % 600 - 300f, (i % 40) - 20f);
            }
            if (i % 120 == 0) {
                a.carryBodyYaw(3f);
                b.carryBodyYaw(3f);
            }
            a.step(DT);
            b.step(DT);
        }
        check("2400 步逐位一致",
                a.yawDeg == b.yawDeg && a.elevDeg == b.elevDeg
                        && a.yawRateDeg == b.yawRateDeg && a.elevRateDeg == b.elevRateDeg
                        && a.aimYawDeg == b.aimYawDeg && a.aimElevDeg == b.aimElevDeg);
        System.out.println("       " + a.snapshot());
    }

    private static void testBudget() {
        System.out.println("\n[10] 40 台车 × 2400 步伺服推进的 CPU 预算");
        RigSpec rig = RigParser.parse(rigText("stabilizer = 1\n"));
        TurretServo[] arr = new TurretServo[40];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = new TurretServo(rig);
            arr[i].aimAt((i * 9) % 360 - 180f, (i % 40) - 20f);
        }
        long t0 = System.nanoTime();
        for (int step = 0; step < 2400; step++) {
            for (TurretServo s : arr) {
                if (step % 240 == 0) {
                    s.carryBodyYaw(2.5f);
                }
                s.step(DT);
            }
        }
        long ns = System.nanoTime() - t0;
        double perStepMs = ns / 1e6 / 2400.0;
        System.out.printf("       40 台 × 2400 步 = %.3f ms，单步 %.5f ms%n", ns / 1e6, perStepMs);
        check("单步 ≤ 0.02 ms（相对帧预算可忽略）", perStepMs <= 0.02, "实际 " + perStepMs);
    }

    // ---- 基础设施 ----

    /** 一份能过 check 的完整 rig；stabLine 传 "stabilizer = 1\n" 之类的整行。 */
    private static String rigText(String stabLine) {
        return "mass = 30400\n"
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
                + stabLine
                + "muzzleSpeed = 792\n"
                + "shellMass = 6.8\n"
                + "caliber = 75\n"
                + "shellDragCd = 0.30\n"
                + "penCoeff = 1.0\n"
                + "normalGainDeg = 5\n";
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

    private M3TurretSelfTest() { }
}
