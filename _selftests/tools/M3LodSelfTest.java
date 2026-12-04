package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.sim.LodBody;
import coft.sim.PhysicsLod;
import coft.sim.PhysicsLod.Tier;
import coft.sim.RigBody;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/**
 * M3 物理 LOD 自检。
 *
 * 要证明的核心命题：**降时间分辨率 ≠ 改物理**。
 *   - 档位按距离走，边界上有滞回，车停在边界不会来回抖；
 *   - 各档跑同一条直线，末位置差在工程容差内（不是"换个模型各跑各的"）；
 *   - 切档那一刻位置/速度连续，不瞬移；
 *   - rig 数值全程一个字节都没被改过。
 */
public final class M3LodSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    private static final float FRAME = 1f / 60f;

    public static void main(String[] args) {
        testTierMapping();
        testHysteresis();
        testBudgetWin();
        testStraightLineAgreement();
        testCrossTierDrive();
        testFrozenContinuity();
        testImmutability();
        testDeterminism();
        testCpuBudget();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("M3 物理 LOD 自检全部通过。");
        } else {
            System.exit(1);
        }
    }

    private static void testTierMapping() {
        System.out.println("\n[1] 距离分档");
        check("0 m → 全解算", PhysicsLod.byDistance(0f) == Tier.FULL);
        check("49 m → 全解算", PhysicsLod.byDistance(49f) == Tier.FULL);
        check("51 m → 近距", PhysicsLod.byDistance(51f) == Tier.NEAR);
        check("129 m → 近距", PhysicsLod.byDistance(129f) == Tier.NEAR);
        check("200 m → 中距", PhysicsLod.byDistance(200f) == Tier.MID);
        check("500 m → 远距", PhysicsLod.byDistance(500f) == Tier.FAR);
        check("2000 m → 冻结", PhysicsLod.byDistance(2000f) == Tier.FROZEN);
        check("步长单调变粗，且都 ≤ 1/8 s（显式积分稳定余量）",
                Tier.FULL.stepDt < Tier.NEAR.stepDt && Tier.NEAR.stepDt < Tier.MID.stepDt
                        && Tier.MID.stepDt < Tier.FAR.stepDt && Tier.FAR.stepDt <= 1f / 8f + 1e-6f);
        check("只有冻结档不跑动力学",
                Tier.FULL.dynamics && Tier.NEAR.dynamics && Tier.MID.dynamics
                        && Tier.FAR.dynamics && !Tier.FROZEN.dynamics);
        check("冻结档 stepDt = 0", Tier.FROZEN.stepDt == 0f);
    }

    private static void testHysteresis() {
        System.out.println("\n[2] 边界滞回：车停在档边界上不许来回抖");
        Tier t = Tier.FULL;
        for (int i = 0; i < 400; i++) {
            float d = (i % 2 == 0) ? 46f : 54f;
            t = PhysicsLod.next(t, d);
        }
        check("距离在 46↔54 m 抖动 → 稳定在全解算", t == Tier.FULL, "实际 " + t.label);

        Tier n = Tier.NEAR;
        for (int i = 0; i < 400; i++) {
            n = PhysicsLod.next(n, (i % 2 == 0) ? 46f : 116f);
        }
        check("距离在 46↔116 m 抖动 → 稳定在近距（滞回带内不切）", n == Tier.NEAR, "实际 " + n.label);

        Tier far = Tier.FAR;
        for (int i = 0; i < 400; i++) {
            far = PhysicsLod.next(far, (i % 2 == 0) ? 340f : 880f);
        }
        check("距离在 340↔880 m 抖动 → 稳定在远距", far == Tier.FAR, "实际 " + far.label);
        Tier over = PhysicsLod.next(Tier.FAR, 900f);
        check("900 m 越过 800×1.12 滞回边界 → 确实降为冻结", over == Tier.FROZEN, "实际 " + over.label);

        Tier climb = Tier.FROZEN;
        for (int i = 0; i < 20; i++) {
            climb = PhysicsLod.next(climb, 40f);
        }
        check("从冻结一路走近到 40 m → 能升回全解算", climb == Tier.FULL, "实际 " + climb.label);

        int flips = 0;
        Tier prev = Tier.FULL;
        Tier cur = Tier.FULL;
        for (int i = 0; i < 600; i++) {
            float d = 120f + (float) Math.sin(i * 0.7f) * 25f;   // 95~145 m 之间漂
            cur = PhysicsLod.next(cur, d);
            if (cur != prev) {
                flips++;
                prev = cur;
            }
        }
        check("模拟漂移距离下档位切换次数极少（≤ 2 次）", flips <= 2, "实际切换 " + flips + " 次");
    }

    private static void testBudgetWin() {
        System.out.println("\n[3] 算力账本：远车确实少算");
        long[] steps = new long[Tier.values().length];
        for (Tier t : Tier.values()) {
            LodBody lb = new LodBody(new RigBody(RigParser.parse(rigText(""))), t);
            lb.body.throttle = 1f;
            for (int i = 0; i < 1200; i++) {
                lb.advance(FRAME);   // 20 s
            }
            steps[t.ordinal()] = lb.dynamicsSteps;
            System.out.printf("       %-4s 20 s 内动力学步数 %5d（冻结外推 %.1f s）%n",
                    t.label, lb.dynamicsSteps, lb.frozenSec);
        }
        check("全解算 ≈ 每帧一步（1200 ± 5）", Math.abs(steps[0] - 1200) <= 5, "实际 " + steps[0]);
        check("远距步数不足全解算的 1/6", steps[3] * 6 < steps[0], "远距 " + steps[3] + " vs 全解算 " + steps[0]);
        check("冻结档动力学步数为 0", steps[4] == 0, "实际 " + steps[4]);
        check("步数随档位单调递减",
                steps[0] > steps[1] && steps[1] > steps[2] && steps[2] > steps[3]);
    }

    private static void testStraightLineAgreement() {
        System.out.println("\n[4] 同一段直线行驶，各档末态应基本重合（降分辨率 ≠ 换模型）");
        RigSpec rig = RigParser.parse(rigText(""));
        Tier[] tiers = { Tier.NEAR, Tier.MID, Tier.FAR, Tier.FROZEN };
        // 前四档跑的是同一套动力学，只是步长不同，容差是数值积分误差量级；
        // 冻结档是外推，容差按"量级正确"给（它服务的是视野外的车）。
        float[] tolM = { 0.6f, 1.2f, 2.0f, 25f };
        float[] tolV = { 0.2f, 0.4f, 0.6f, 3f };

        RigBody base = new RigBody(rig);
        base.throttle = 1f;
        for (int i = 0; i < 600; i++) {
            base.step(FRAME);
        }
        System.out.printf("       基准（全解算）z = %.3f m，速度 %.3f m/s%n", base.z, base.speed);

        for (int k = 0; k < tiers.length; k++) {
            RigBody b = new RigBody(RigParser.parse(rigText("")));
            b.throttle = 1f;
            LodBody lb = new LodBody(b, tiers[k]);
            for (int i = 0; i < 600; i++) {
                lb.advance(FRAME);
            }
            float dPos = Math.abs(b.z - base.z);
            float dVel = Math.abs(b.speed - base.speed);
            System.out.printf("       %-4s z = %.3f m（差 %.3f m），速度 %.3f（差 %.3f）%n",
                    tiers[k].label, b.z, dPos, b.speed, dVel);
            check(tiers[k].label + " 位置差 ≤ " + tolM[k] + " m", dPos <= tolM[k], "实际 " + dPos);
            check(tiers[k].label + " 速度差 ≤ " + tolV[k] + " m/s", dVel <= tolV[k], "实际 " + dVel);
            check(tiers[k].label + " 横向不跑偏（x = 0）", Math.abs(b.x) < 1e-4f, "实际 " + b.x);
        }
    }

    private static void testCrossTierDrive() {
        System.out.println("\n[5] 一路开 30 → 500 m：全程跨档，位置速度必须始终有界");
        RigSpec rig = RigParser.parse(rigText(""));
        RigBody b = new RigBody(rig);
        b.throttle = 1f;
        LodBody lb = new LodBody(b, Tier.FULL);
        boolean finite = true;
        boolean yawInRange = true;
        int maxStepsPerFrame = 0;
        float lastZ = b.z;
        float maxJump = 0f;
        for (int i = 0; i < 1200; i++) {
            float dist = 30f + i * 0.4f;
            lb.setDistance(dist);
            long before = lb.dynamicsSteps;
            lb.advance(FRAME);
            maxStepsPerFrame = Math.max(maxStepsPerFrame, (int) (lb.dynamicsSteps - before));
            finite &= isFinite(b.x) && isFinite(b.z) && isFinite(b.speed) && isFinite(b.yaw);
            yawInRange &= b.yaw >= 0f && b.yaw < 360f;
            maxJump = Math.max(maxJump, Math.abs(b.z - lastZ));
            lastZ = b.z;
        }
        System.out.printf("       末态 z = %.2f m，速度 %.3f m/s，单帧最大位移 %.3f m，档位 %s%n",
                b.z, b.speed, maxJump, lb.tier.label);
        check("全程数值有限（无 NaN/Inf）", finite);
        check("yaw 始终 ∈ [0,360)", yawInRange);
        check("单帧最多补 1 个物理步（帧率不会被拖垮）", maxStepsPerFrame <= 1, "实际 " + maxStepsPerFrame);
        check("单帧位移 ≤ 极速 × 最粗物理步长（FAR 档一步跨 1/8 s）",
                maxJump <= rig.maxSpeedFwd * Tier.FAR.stepDt + 0.01f, "实际 " + maxJump);
        check("20 s 后确实开远了（> 100 m）", b.z > 100f, "实际 " + b.z);
    }

    private static void testFrozenContinuity() {
        System.out.println("\n[6] 切到冻结档：不瞬移、不跳速");
        RigSpec rig = RigParser.parse(rigText(""));
        RigBody b = new RigBody(rig);
        b.throttle = 1f;
        b.steer = 0.3f;
        LodBody lb = new LodBody(b, Tier.FAR);
        for (int i = 0; i < 300; i++) {
            lb.advance(FRAME);
        }
        float x0 = b.x;
        float z0 = b.z;
        float v0 = b.speed;

        lb.force(Tier.FROZEN);
        lb.advance(FRAME);
        float jump = (float) Math.hypot(b.x - x0, b.z - z0);
        float dv = Math.abs(b.speed - v0);
        System.out.printf("       切档当帧：位移 %.4f m，速度变化 %.5f m/s%n", jump, dv);
        check("切档当帧位移 ≈ v·dt（不瞬移）", jump <= v0 * FRAME + 1e-3f, "实际 " + jump);
        // 冻结档转向一阶惯性，单帧只走 dt/τ 那一小步，不是跳变
        check("切档当帧速度连续（≤ 0.05 m/s，一阶惯性单帧步长）", dv <= 0.05f, "实际 " + dv);

        float x1 = b.x;
        float z1 = b.z;
        lb.advance(0.5f);
        float perSec = (float) Math.hypot(b.x - x1, b.z - z1) / 0.5f;
        check("冻结档仍按 v 前进（外推速度 ≈ 车速）", Math.abs(perSec - b.speed) < 0.05f,
                "外推 " + perSec + " vs 车速 " + b.speed);

        for (int i = 0; i < 600; i++) {
            lb.advance(FRAME);
            lb.setDistance(2000f);
        }
        check("长期冻结后数值仍有限", isFinite(b.x) && isFinite(b.z) && isFinite(b.speed));
        check("长期冻结累计时长被记账", lb.frozenSec > 9.9f, "实际 " + lb.frozenSec);
    }

    private static void testImmutability() {
        System.out.println("\n[7] LOD 不许碰 rig：全部档位跑完，装车数值一个字节都不变");
        RigSpec probe = RigParser.parse(rigText(""));
        String before = rigDigest(probe);
        for (Tier t : Tier.values()) {
            RigBody b = new RigBody(probe);
            b.throttle = 1f;
            LodBody lb = new LodBody(b, t);
            for (int i = 0; i < 300; i++) {
                lb.setDistance(10f + i * 3f);
                lb.advance(FRAME);
            }
        }
        String after = rigDigest(probe);
        check("rig 快照逐字符一致", before.equals(after));
        check("质量未被改", probe.mass == 30400f, "实际 " + probe.mass);
        check("极速未被改", probe.maxSpeedFwd == 15.5f, "实际 " + probe.maxSpeedFwd);
        check("悬挂刚度未被改", probe.springK == 310000f, "实际 " + probe.springK);
    }

    private static void testDeterminism() {
        System.out.println("\n[8] 确定性：同档同帧序列，两台车逐位一致");
        for (Tier t : new Tier[] { Tier.FULL, Tier.MID, Tier.FROZEN }) {
            RigBody a = new RigBody(RigParser.parse(rigText("")));
            RigBody b = new RigBody(RigParser.parse(rigText("")));
            a.throttle = 1f;
            b.throttle = 1f;
            a.steer = 0.4f;
            b.steer = 0.4f;
            LodBody la = new LodBody(a, t);
            LodBody lb = new LodBody(b, t);
            for (int i = 0; i < 400; i++) {
                la.advance(FRAME);
                lb.advance(FRAME);
            }
            check(t.label + "：快照逐字符一致", la.snapshot().equals(lb.snapshot()));
        }
    }

    private static void testCpuBudget() {
        System.out.println("\n[9] 每帧调度开销");
        RigBody b = new RigBody(RigParser.parse(rigText("")));
        b.throttle = 1f;
        LodBody lb = new LodBody(b, Tier.FULL);
        int n = 20000;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            lb.setDistance(20f);
            lb.advance(FRAME);
        }
        long ns = System.nanoTime() - t0;
        double perUs = ns / 1e3 / n;
        System.out.printf("       全解算档 %d 帧 = %.2f ms，单帧 %.2f µs%n", n, ns / 1e6, perUs);
        check("单帧 ≤ 10 µs（含一次完整动力学步）", perUs <= 10.0, "实际 " + perUs);

        LodBody fz = new LodBody(new RigBody(RigParser.parse(rigText(""))), Tier.FROZEN);
        long t1 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            fz.advance(FRAME);
        }
        double frozenUs = (System.nanoTime() - t1) / 1e3 / n;
        System.out.printf("       冻结档单帧 %.3f µs（是全解算的 %.1f%%）%n", frozenUs, frozenUs / perUs * 100);
        check("冻结档开销 ≤ 全解算的 40%", frozenUs <= perUs * 0.4, "实际 " + frozenUs);
    }

    // ---- 基础设施 ----

    private static String rigDigest(RigSpec r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.mass).append('|').append(r.power).append('|').append(r.maxSpeedFwd)
                .append('|').append(r.trackForce).append('|').append(r.springK)
                .append('|').append(r.damperC).append('|').append(r.turretRate)
                .append('|').append(r.partCount);
        for (int i = 0; i < r.partCount; i++) {
            sb.append('|').append(r.part[i].kind).append(':').append(r.part[i].hpMJ);
        }
        return sb.toString();
    }

    private static boolean isFinite(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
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

    private M3LodSelfTest() { }
}
