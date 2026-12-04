package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.RigBody;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.SimClock;

/**
 * M3 地基自检：固定步长时钟 + rig 数值 + 纵向刚体。
 *
 * 这里只验"确定性"一件事——物理对不对是手感，确定性是**能不能联机、能不能复现 bug**。
 * 轨迹不可复现的物理引擎，调参等于盲赌。
 */
public final class M3SimSelfTest {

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
            + "caliber = 75\n";

    public static void main(String[] args) {
        testClockSteady();
        testClockJitter();
        testClockCatchupLimit();
        testClockAlpha();
        testClockRejectsGarbage();
        testRigParseFull();
        testRigErrors();
        testRigUnknownFields();
        testAcceleration();
        testBrakeStops();
        testDeterminism();
        testStepSizeConvergence();
        testFortyVehiclesBudget();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M3 地基自检全部通过。");
    }

    private static void testClockSteady() {
        System.out.println();
        System.out.println("[1] 固定步长：稳定 60fps");
        SimClock c = new SimClock();
        int steps = 0;
        for (int i = 0; i < 600; i++) {
            steps += c.advance(1f / 60f);
        }
        check("600 帧恰好 600 步", steps == 600, "实际 " + steps);
        check("ticks = 600", c.ticks() == 600);
        check("无丢步", c.droppedTicks() == 0, "实际 " + c.droppedTicks());
    }

    private static void testClockJitter() {
        System.out.println();
        System.out.println("[2] 抖动帧率下步数只与总时长有关");
        SimClock a = new SimClock();
        float[] jitter = { 0.012f, 0.031f, 0.008f, 0.022f, 0.017f };
        float total = 0f;
        int steps = 0;
        for (int i = 0; i < 400; i++) {
            total += jitter[i % jitter.length];
            steps += a.advance(jitter[i % jitter.length]);
        }
        int expect = (int) (total / SimClock.STEP);
        check("步数与 int(总时长/步长) 相差 ≤ 1", Math.abs(steps - expect) <= 1,
                "实际 " + steps + " 期望 " + expect);
    }

    private static void testClockCatchupLimit() {
        System.out.println();
        System.out.println("[3] 单帧超限：截断并记账，不许暴走");
        SimClock c = new SimClock();
        int n = c.advance(1.0f);
        check("单帧步数 ≤ " + SimClock.MAX_CATCHUP, n <= SimClock.MAX_CATCHUP, "实际 " + n);
        check("丢步被显式记账", c.droppedTicks() > 0, "实际 " + c.droppedTicks());
        check("累积器未被撑爆（alpha < 1）", c.alpha() < 1f, "实际 " + c.alpha());
    }

    private static void testClockAlpha() {
        System.out.println();
        System.out.println("[4] 插值系数");
        SimClock c = new SimClock();
        c.advance(0.010f);
        float a = c.alpha();
        check("alpha ∈ [0,1)", a >= 0f && a < 1f, "实际 " + a);
        check("alpha ≈ dt/步长", Math.abs(a - 0.010f / SimClock.STEP) < 1e-4f, "实际 " + a);
    }

    private static void testClockRejectsGarbage() {
        System.out.println();
        System.out.println("[5] 非法 dt 一律挡在门外");
        SimClock c = new SimClock();
        check("NaN 不推进", c.advance(Float.NaN) == 0);
        check("0 不推进", c.advance(0f) == 0);
        check("负数不推进", c.advance(-0.5f) == 0);
        check("ticks 仍为 0", c.ticks() == 0);
    }

    private static void testRigParseFull() {
        System.out.println();
        System.out.println("[6] rig 全字段解析");
        RigSpec r = RigParser.parse(RIG_TEXT);
        check("mass = 30400", Math.abs(r.mass - 30400f) < 0.5f, "实际 " + r.mass);
        check("springK = 310000", Math.abs(r.springK - 310000f) < 1f);
        check("comHeight = 0.92", Math.abs(r.comHeight - 0.92f) < 1e-4f);
        check("muzzleSpeed = 792", Math.abs(r.muzzleSpeed - 792f) < 0.5f);
        check("数值合法", r.isValid(), r.check());
        check("未知字段为 0", r.unknownFields == 0);
    }

    private static void testRigErrors() {
        System.out.println();
        System.out.println("[7] rig 非法值必须当场拦下");
        check("mass 越界被拒", err("mass = 10\n", "mass"));
        check("质量为 0 被拒", err("mass = 0\n", "必须 > 0"));
        check("行程过小被拒", err("travelMax = 0.001\n", "travelMax"));
        check("俯仰区间反了被拒", err("elevMin = 30\nelevMax = 10\n", "俯仰区间"));
        check("静摩擦小于滑动被拒", err("frictionStatic = 0.4\nfrictionSlide = 0.9\n", "摩擦"));
        check("非数字被拒", err("mass = 重\n", "有限数字"));
        check("NaN 字面量被拒", err("mass = NaN\n", "有限数字"));
    }

    private static void testRigUnknownFields() {
        System.out.println();
        System.out.println("[8] rig 未知字段忽略并计数");
        RigSpec r = RigParser.parse("mass = 30000\narmorFront = 120\nshellType = apcr\n");
        check("计数 = 2", r.unknownFields == 2, "实际 " + r.unknownFields);
        check("已识别字段不受影响", Math.abs(r.mass - 30000f) < 0.5f);
    }

    private static void testAcceleration() {
        System.out.println();
        System.out.println("[9] 油门到底");
        RigBody b = new RigBody(RigParser.parse(RIG_TEXT));
        b.throttle = 1f;
        for (int i = 0; i < 180; i++) {
            b.step(SimClock.STEP);
        }
        System.out.printf("       3s 后：速度 %.3f m/s（%.1f km/h），位移 %.3f m%n",
                b.speed, b.speed * 3.6f, b.z);
        check("3 秒后速度 > 5 m/s", b.speed > 5f, "实际 " + b.speed);
        check("不超极速", b.speed <= b.rig.maxSpeedFwd + 1e-3f, "实际 " + b.speed);
        check("位移为正（朝前）", b.z > 0f, "实际 " + b.z);
    }

    private static void testBrakeStops() {
        System.out.println();
        System.out.println("[10] 刹停不掉头");
        RigBody b = new RigBody(RigParser.parse(RIG_TEXT));
        b.throttle = 1f;
        for (int i = 0; i < 300; i++) {
            b.step(SimClock.STEP);
        }
        float v0 = b.speed;
        b.throttle = 0f;
        b.brake = 1f;
        for (int i = 0; i < 300; i++) {
            b.step(SimClock.STEP);
        }
        System.out.printf("       刹前 %.3f m/s → 刹后 %.3f m/s%n", v0, b.speed);
        check("刹停后速度归零", Math.abs(b.speed) < 0.02f, "实际 " + b.speed);
        check("没有变成倒车", b.speed >= -0.02f, "实际 " + b.speed);
    }

    private static void testDeterminism() {
        System.out.println();
        System.out.println("[11] 确定性：同输入必同轨迹（物理引擎的命根子）");
        RigBody a = new RigBody(RigParser.parse(RIG_TEXT));
        RigBody b = new RigBody(RigParser.parse(RIG_TEXT));
        boolean same = true;
        String firstDiff = "";
        for (int i = 0; i < 1200; i++) {
            float throttle = (i % 240 < 120) ? 1f : 0f;
            float steer = (i % 480) < 240 ? 0.6f : -0.6f;
            a.throttle = throttle;
            a.steer = steer;
            b.throttle = throttle;
            b.steer = steer;
            a.step(SimClock.STEP);
            b.step(SimClock.STEP);
            if (a.x != b.x || a.z != b.z || a.yaw != b.yaw || a.speed != b.speed) {
                same = false;
                firstDiff = "第 " + i + " 步 x " + a.x + "/" + b.x + " speed " + a.speed + "/" + b.speed;
                break;
            }
        }
        check("1200 步逐位一致（无累积漂移）", same, firstDiff);
        System.out.println("       " + a.snapshot());
    }

    private static void testStepSizeConvergence() {
        System.out.println();
        System.out.println("[12] 步长收敛：60Hz 与 120Hz 结果应接近");
        RigBody slow = new RigBody(RigParser.parse(RIG_TEXT));
        RigBody fast = new RigBody(RigParser.parse(RIG_TEXT));
        slow.throttle = 1f;
        fast.throttle = 1f;
        for (int i = 0; i < 180; i++) {
            slow.step(SimClock.STEP);
            fast.step(SimClock.STEP * 0.5f);
            fast.step(SimClock.STEP * 0.5f);
        }
        float diff = Math.abs(slow.speed - fast.speed) / Math.max(0.01f, slow.speed);
        System.out.printf("       60Hz %.4f m/s vs 120Hz %.4f m/s（差 %.2f%%）%n",
                slow.speed, fast.speed, diff * 100f);
        check("速度差 < 3%", diff < 0.03f, "实际 " + (diff * 100f) + "%");
        check("位移差 < 5%", Math.abs(slow.z - fast.z) / Math.max(0.01f, slow.z) < 0.05f);
    }

    private static void testFortyVehiclesBudget() {
        System.out.println();
        System.out.println("[13] 40 台 × 600 步 的 CPU 预算");
        RigBody[] fleet = new RigBody[40];
        RigSpec rig = RigParser.parse(RIG_TEXT);
        for (int i = 0; i < fleet.length; i++) {
            fleet[i] = new RigBody(rig);
            fleet[i].throttle = 1f;
            fleet[i].steer = (i % 2 == 0) ? 0.4f : -0.4f;
        }
        int steps = 600;
        long t0 = System.nanoTime();
        for (int s = 0; s < steps; s++) {
            for (RigBody v : fleet) {
                v.step(SimClock.STEP);
            }
        }
        long ns = System.nanoTime() - t0;
        double msPerStep = ns / 1e6 / steps;
        System.out.printf("       40 台 × %d 步 = %.3f ms，单步 %.4f ms（预算 2 ms）%n",
                steps, ns / 1e6, msPerStep);
        check("单步 ≤ 2 ms（骨架期应远低于）", msPerStep <= 2.0, "实际 " + msPerStep);
        check("每帧 40 台物理 ≤ 预算的 1/4（0.5 ms）", msPerStep <= 0.5, "实际 " + msPerStep + " ms（60Hz 每帧一步）");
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

    private M3SimSelfTest() { }
}
