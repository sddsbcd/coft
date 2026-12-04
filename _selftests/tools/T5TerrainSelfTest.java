package coft.tools;

import java.util.Locale;

import coft.engine.terrain.TerrainTile;
import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.loop.Snapshot;
import coft.sim.Chassis;
import coft.sim.ChassisState;
import coft.sim.GroundHeight;
import coft.sim.HeightField;
import coft.sim.RigBody;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.RigState;
import coft.sim.SimClock;
import coft.sim.Suspension;
import coft.sim.TerrainGround;

/**
 * T5 自检：地形耦合 + 物理主体接线（车真的踩在地上）。
 *
 * 验收门槛：
 *   ① 高度场只有一个真源：渲染画的（TerrainTile）与物理踩的（TerrainGround）逐位一致；
 *   ② 车体与命令写的是**同一个** RigBody（不是各算一套）；
 *   ③ 坡度真的推着车走：坡度力/接地法向力按解析式写对，上坡慢、下坡快、陡坡溜车；
 *   ④ 车真的踩地形：贴地、姿态随坡、不穿地、跨坎有响应且不翻车；
 *   ⑤ 姿态与悬挂进了快照与重放：回滚重跑后**逐位**回到停转前。
 *
 * 说明：本次地形接线是**计划内定版变更**，digest_phys 会变（历史值作废，须显式记账）。
 */
public final class T5TerrainSelfTest {

    private static final float G = 9.81f;
    private static final float DT = SimClock.STEP;
    private static int checks;
    private static int failed;

    /** 与 M3SimSelfTest / T2PhysicsSelfTest / T3WatchdogSelfTest 同源的 rig 文本。 */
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

    public static void main(String[] args) throws Exception {
        System.out.println("=== COFT T5 地形耦合 / 物理主体自检 ===");

        testSingleSourceOfTruth();
        testChassisSharesOneBody();
        testFeedTerrainAnalytic();
        testFlatStatics();
        testSlopeHoldsAndSlides();
        testSlopeChangesSpeed();
        testStepObstacle();
        testTerrainFollowingAndSnapshot();
        testDeterminismAndReplay();
        testAttitudeSanity();
        testPerfBudget();

        System.out.println();
        System.out.printf(Locale.US, "=== 结果: %d 项检查, %d 项失败 ===%n", checks, failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- 测试用地面（物理侧 GroundHeight 接口：与渲染无关） ----

    private static final class FlatGround implements GroundHeight {
        @Override
        public float heightAt(float x, float z) {
            return 0f;
        }
    }

    /** 单一纵坡：+x 上坡，坡度 grade = dh/dx。 */
    private static final class RampGround implements GroundHeight {
        private final float grade;

        RampGround(float grade) {
            this.grade = grade;
        }

        @Override
        public float heightAt(float x, float z) {
            return grade * x;
        }
    }

    /** 一道坎：坎沿垂直 x 轴。 */
    private static final class StepGround implements GroundHeight {
        private final float edgeX;
        private final float h;

        StepGround(float edgeX, float h) {
            this.edgeX = edgeX;
            this.h = h;
        }

        @Override
        public float heightAt(float x, float z) {
            return x >= edgeX ? h : 0f;
        }
    }

    // ---- [1] 高度场单一真源 ----

    private static void testSingleSourceOfTruth() {
        System.out.println();
        System.out.println("[1] 高度场单一真源：渲染画的 = 物理踩的");

        int n = 512;
        int sameTile = 0;
        int samePhys = 0;
        float mn = Float.MAX_VALUE;
        float mx = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            float x = -1600f + i * 6.25f;
            float z = 400f - i * 3.5f;
            float hf = HeightField.height(x, z);
            if (sameBits(hf, TerrainTile.height(x, z))) {
                sameTile++;
            }
            if (sameBits(hf, TerrainGround.INSTANCE.heightAt(x, z))) {
                samePhys++;
            }
            if (hf < mn) {
                mn = hf;
            }
            if (hf > mx) {
                mx = hf;
            }
        }
        check("512 点：TerrainTile.height（渲染）与 HeightField 逐位一致", sameTile == n, sameTile + "/" + n);
        check("512 点：TerrainGround（物理）与 HeightField 逐位一致", samePhys == n, samePhys + "/" + n);
        check("高度场非平凡：不是常量塌缩", mx - mn > 1f,
                String.format(Locale.US, "range=%.2f m", mx - mn));

        TerrainTile tile = new TerrainTile(2, -3);
        int inside = 0;
        for (int i = 0; i <= 4; i++) {
            for (int j = 0; j <= 4; j++) {
                float wx = tile.originX + TerrainTile.SIZE * i / 4f;
                float wz = tile.originZ + TerrainTile.SIZE * j / 4f;
                if (sameBits(tile.height(wx, wz), HeightField.height(wx, wz))) {
                    inside++;
                }
            }
        }
        check("瓦片内 25 点一致（顶点写世界坐标，没有二次偏移）", inside == 25, inside + "/25");
        check("物理侧真源在 coft.sim（sim 不许依赖 render）",
                TerrainGround.class.getName().startsWith("coft.sim."), TerrainGround.class.getName());
    }

    // ---- [2] 一个 RigBody：命令写它、车体算它、快照读它 ----

    private static void testChassisSharesOneBody() {
        System.out.println();
        System.out.println("[2] 车体与命令共用同一个 RigBody（不是各算一套）");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        RigBody b = new RigBody(rig);
        Chassis c = new Chassis(rig, new FlatGround(), b);
        check("车体借用注入的 RigBody", c.body == b, "same=" + (c.body == b));

        boolean rejected = false;
        try {
            new Chassis(rig, new FlatGround(), null);
        } catch (IllegalArgumentException e) {
            rejected = true;
        }
        check("空 RigBody 被拒（堵住'两个 body 各算一套'）", rejected, "rejected=" + rejected);

        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 2);
        check("物理线程：车体与命令写的是同一个实例",
                w.chassis(0).body == w.body(0) && w.chassis(1).body == w.body(1), "identity ok");

        hub.submit(Command.THROTTLE, 0f, 1f, 0f);
        w.pumpTo(Hub.MAX_CATCHUP);
        check("命令真到了车体脚下（同一实例可见）", w.chassis(0).body.throttle == 1f,
                "t0=" + w.chassis(0).body.throttle);
        check("未操作的车油门仍是 0", w.body(1).throttle == 0f, "t1=" + w.body(1).throttle);
        check("地形已接线：接地法向力已写入（不再恒为 0）",
                w.body(0).groundNormalN > 0f && w.body(1).groundNormalN > 0f,
                String.format(Locale.US, "N0=%.2f kN N1=%.2f kN",
                        w.body(0).groundNormalN / 1000f, w.body(1).groundNormalN / 1000f));
    }

    // ---- [3] 坡度力 / 法向力按解析式写对 ----

    private static void testFeedTerrainAnalytic() {
        System.out.println();
        System.out.println("[3] 地形 → 平面运动的耦合：坡度力与接地法向力");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        float expectPitch = (float) Math.toDegrees(Math.atan(0.10f));

        RigBody up = new RigBody(rig);
        up.yaw = 90f;                                  // 车头朝 +x = 上坡
        Chassis cu = new Chassis(rig, new RampGround(0.10f), up);
        cu.settle();
        check("地形纵坡 = atan(0.10)（10% 坡）", near(cu.terrainPitch(), expectPitch, 1e-3f),
                String.format(Locale.US, "%.4f° vs %.4f°", cu.terrainPitch(), expectPitch));
        check("settle 就摆成贴合坡度（开场不先歪一下）", near(cu.pitch, expectPitch, 1e-2f),
                String.format(Locale.US, "pitch=%.4f°", cu.pitch));

        cu.step(DT);
        float expSlope = -rig.mass * G * (float) Math.sin(Math.toRadians(expectPitch));
        float expNormal = rig.mass * G * (float) Math.cos(Math.toRadians(expectPitch));
        check("上坡：坡度力为负且 = −m·g·sinθ",
                up.slopeForceN < 0f && rel(up.slopeForceN, expSlope, 1e-4f),
                String.format(Locale.US, "%.2f kN / 期望 %.2f kN", up.slopeForceN / 1000f, expSlope / 1000f));
        check("接地法向力 = m·g·cosθ（静摩擦判据靠它）", rel(up.groundNormalN, expNormal, 1e-4f),
                String.format(Locale.US, "%.2f kN / 期望 %.2f kN", up.groundNormalN / 1000f, expNormal / 1000f));
        check("坡上法向力小于平地 m·g", up.groundNormalN < rig.mass * G,
                String.format(Locale.US, "%.2f kN < %.2f kN", up.groundNormalN / 1000f, rig.mass * G / 1000f));

        RigBody down = new RigBody(rig);
        down.yaw = 270f;                               // 车头朝 −x = 下坡
        Chassis cd = new Chassis(rig, new RampGround(0.10f), down);
        cd.settle();
        cd.step(DT);
        check("下坡：坡度力为正（重力领着车走）", down.slopeForceN > 0f,
                String.format(Locale.US, "%.2f kN", down.slopeForceN / 1000f));

        RigBody flat = new RigBody(rig);
        Chassis cf = new Chassis(rig, new FlatGround(), flat);
        cf.settle();
        cf.step(DT);
        check("平地：坡度力 0、法向力 = m·g",
                flat.slopeForceN == 0f && near(flat.groundNormalN, rig.mass * G, 1f),
                String.format(Locale.US, "slope=%.6f N=%.2f kN",
                        flat.slopeForceN, flat.groundNormalN / 1000f));
    }

    // ---- [4] 平地静置：不漂、不偏、不穿地 ----

    private static void testFlatStatics() {
        System.out.println();
        System.out.println("[4] 平地静置 10s：第三条轴与姿态都别乱动");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        RigBody b = new RigBody(rig);
        Chassis c = new Chassis(rig, new FlatGround(), b);
        float y0 = c.y;
        for (int i = 0; i < 600; i++) {
            c.step(DT);
        }
        check("静置高度不漂（|Δy| < 2mm）", Math.abs(c.y - y0) < 0.002f,
                String.format(Locale.US, "Δy=%.6f m", c.y - y0));
        check("静置姿态不偏（|pitch|,|roll| < 0.05°）", Math.abs(c.pitch) < 0.05f && Math.abs(c.roll) < 0.05f,
                String.format(Locale.US, "pitch=%.4f° roll=%.4f°", c.pitch, c.roll));
        check("静置法向力合计 ≈ 重力（±3%）", rel(c.lastNormalSumN, rig.mass * G, 0.03f),
                String.format(Locale.US, "%.2f kN / %.2f kN", c.lastNormalSumN / 1000f, rig.mass * G / 1000f));
        check("静置：全轮接触，且只压缩了静压缩量（间隙 = −静压缩量，无额外陷地）",
                allContact(c) && near(c.groundClearance(), -c.staticCompression(), 1e-6f),
                String.format(Locale.US, "clearance=%.6f m / 静压缩 −%.6f m",
                        c.groundClearance(), c.staticCompression()));
        check("静置：平面运动没被地形噪声推动（速度逐位为 0）", b.speed == 0f && b.x == 0f && b.z == 0f,
                String.format(Locale.US, "v=%.8f x=%.8f z=%.8f", b.speed, b.x, b.z));
        check("静置高度 = 轮半径 − 静压缩量", near(c.y, rig.wheelRadius - c.staticCompression(), 2e-3f),
                String.format(Locale.US, "y=%.6f 期望 %.6f", c.y, rig.wheelRadius - c.staticCompression()));
    }

    // ---- [5] 坡上静摩擦：该摁住的摁住，摁不住的溜 ----

    private static void testSlopeHoldsAndSlides() {
        System.out.println();
        System.out.println("[5] 陡坡静摩擦：判据用 m·g·cosθ，不是 m·g");

        RigSpec rig = RigParser.parse(RIG_TEXT);

        RigBody b1 = new RigBody(rig);
        b1.yaw = 90f;
        Chassis c1 = new Chassis(rig, new RampGround(0.50f), b1);   // 26.6°，tanθ=0.5 < μs=1.1
        float x1 = b1.x;
        for (int i = 0; i < 300; i++) {
            c1.step(DT);
        }
        check("50% 坡静置 5s：不溜车（速度逐位为 0、位置不动）",
                b1.speed == 0f && b1.x == x1 && b1.z == 0f,
                String.format(Locale.US, "v=%.8f dx=%.8f", b1.speed, b1.x - x1));
        check("50% 坡：法向力按 cosθ 打折",
                rel(b1.groundNormalN, rig.mass * G * (float) Math.cos(Math.toRadians(c1.terrainPitch())), 1e-3f),
                String.format(Locale.US, "%.2f kN", b1.groundNormalN / 1000f));
        check("50% 坡：姿态贴合坡度（±0.1°）",
                Math.abs(Math.abs(c1.pitch) - Math.abs(c1.terrainPitch())) < 0.1f,
                String.format(Locale.US, "pitch=%.3f° 坡=%.3f°", c1.pitch, c1.terrainPitch()));

        RigBody b2 = new RigBody(rig);
        b2.yaw = 90f;
        Chassis c2 = new Chassis(rig, new RampGround(1.50f), b2);   // 56.3°，tanθ=1.5 > μs=1.1
        float x2 = b2.x;
        for (int i = 0; i < 180; i++) {
            c2.step(DT);
        }
        check("150% 陡坡：静摩擦摁不住，车往下溜",
                Math.abs(b2.speed) > 0.1f || Math.abs(b2.x - x2) > 0.05f,
                String.format(Locale.US, "v=%.3f m/s dx=%.3f m", b2.speed, b2.x - x2));
        check("溜车方向正确（上坡朝 +x，故往 −x 溜）", b2.speed < 0f && b2.x < x2,
                String.format(Locale.US, "v=%.3f dx=%.3f", b2.speed, b2.x - x2));
        check("溜车不被倒车包线钉死（越过 −maxSpeedRev）",
                b2.speed < -rig.maxSpeedRev - 0.5f,
                String.format(Locale.US, "v=%.2f m/s（引擎倒车上限 %.1f —— 山的限不归它管）",
                        b2.speed, rig.maxSpeedRev));
    }

    // ---- [6] 上坡慢、下坡快：坡度力真的改轨迹 ----

    private static void testSlopeChangesSpeed() {
        System.out.println();
        System.out.println("[6] 同样满油门 5s：上坡慢、下坡快（坡度真的在改轨迹）");

        float flat = driveSpeed(new FlatGround(), 90f);
        float up = driveSpeed(new RampGround(0.10f), 90f);
        float down = driveSpeed(new RampGround(0.10f), 270f);

        check("上坡比平地慢（差 > 0.3 m/s）", up < flat - 0.3f,
                String.format(Locale.US, "上坡 %.3f < 平地 %.3f m/s", up, flat));
        check("下坡比平地快（差 > 0.3 m/s）", down > flat + 0.3f,
                String.format(Locale.US, "下坡 %.3f > 平地 %.3f m/s", down, flat));
    }

    private static float driveSpeed(GroundHeight g, float yawDeg) {
        RigSpec rig = RigParser.parse(RIG_TEXT);
        RigBody b = new RigBody(rig);
        b.yaw = yawDeg;
        Chassis c = new Chassis(rig, g, b);
        b.throttle = 1f;
        for (int i = 0; i < 300; i++) {
            c.step(DT);
        }
        return b.speed;
    }

    // ---- [7] 跨 20cm 坎：有响应、不翻车、不穿地 ----

    private static void testStepObstacle() {
        System.out.println();
        System.out.println("[7] 跨 20cm 坎：姿态有响应、不翻车、不穿地");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        RigBody b = new RigBody(rig);
        b.x = -6f;
        b.yaw = 90f;                                  // 朝 +x 开向坎沿
        Chassis c = new Chassis(rig, new StepGround(0f, 0.20f), b);
        b.throttle = 0.5f;

        float maxPitch = 0f;
        float maxRoll = 0f;
        float minClear = Float.MAX_VALUE;
        for (int i = 0; i < 900; i++) {
            c.step(DT);
            maxPitch = Math.max(maxPitch, Math.abs(c.pitch));
            maxRoll = Math.max(maxRoll, Math.abs(c.roll));
            minClear = Math.min(minClear, c.groundClearance());
        }
        float expectY = 0.20f + rig.wheelRadius - c.staticCompression();

        check("跨坎有姿态响应（|pitch| > 0.5°）", maxPitch > 0.5f,
                String.format(Locale.US, "max|pitch|=%.3f°", maxPitch));
        check("跨坎不翻车（|pitch|,|roll| < 25°）", maxPitch < 25f && maxRoll < 25f,
                String.format(Locale.US, "max|pitch|=%.2f° max|roll|=%.2f°", maxPitch, maxRoll));
        check("跨坎不陷穿（瞬态穿透不超过悬挂行程，限位弹簧在吃）",
                minClear > -(rig.travelMax + 0.01f),
                String.format(Locale.US, "minClear=%.4f m / 行程 %.4f", minClear, rig.travelMax));
        check("跨坎后车体真的被抬上坎（y ≈ 0.20 + 轮半径 − 静压缩，±0.15m）",
                Math.abs(c.y - expectY) < 0.15f,
                String.format(Locale.US, "y=%.4f 期望 %.4f", c.y, expectY));
        check("过坎后回到静置压缩（间隙 = −静压缩量 ± 2cm）",
                near(c.groundClearance(), -c.staticCompression(), 0.02f),
                String.format(Locale.US, "clearance=%.4f m / −静压缩 −%.4f m",
                        c.groundClearance(), c.staticCompression()));
        check("跨坎后姿态收敛（角速度 < 3°/s）", Math.abs(c.pitchRate) < 3f && Math.abs(c.rollRate) < 3f,
                String.format(Locale.US, "pitchRate=%.3f rollRate=%.3f", c.pitchRate, c.rollRate));
        check("跨坎后仍在前进（没被坎卡死）", b.x > 5f,
                String.format(Locale.US, "x=%.3f m v=%.3f m/s", b.x, b.speed));
    }

    // ---- [8] 真实地形：受控起伏上的动态跟随 + 真实高度场上的高速越野 + 快照带上姿态 ----

    /**
     * [8a] **动态**跟随：走解析已知的起伏地，公差才卡得紧。
     *
     * 随机山上"姿态偏差多少算对"没有标准答案（15 m/s 冲过 45 m 波长的坎，悬架本来就跟不上），
     * 所以贴地验收分两档：受控起伏卡紧公差，真实高度场只卡"不散架"。
     */
    private static void testSmoothFollow() {
        RigSpec rig = RigParser.parse(RIG_TEXT);
        GroundHeight wave = (x, z) -> 1.5f * (float) Math.sin(2.0 * Math.PI * x / 70.0);

        RigBody b = new RigBody(rig);
        b.yaw = 90f;                                  // 沿 +x 巡航
        Chassis c = new Chassis(rig, wave, b);
        b.throttle = 0.4f;

        int steps = 1800;
        int contactSteps = 0;
        int airRun = 0;
        int maxAirRun = 0;
        float maxDevP = 0f;
        float maxDevR = 0f;
        float maxComp = 0f;
        float minClear = Float.MAX_VALUE;
        float maxYDev = 0f;
        for (int i = 0; i < steps; i++) {
            c.step(DT);
            boolean touch = false;
            for (Suspension sw : c.wheels) {
                if (sw.contact) {
                    touch = true;
                }
            }
            if (touch) {
                contactSteps++;
                airRun = 0;
            } else {
                airRun++;              // 全轮离地要连续计数：偶发一两步是骑坎，连着几十步是飘
                maxAirRun = Math.max(maxAirRun, airRun);
            }
            maxDevP = Math.max(maxDevP, Math.abs(c.pitch - c.terrainPitch()));
            maxDevR = Math.max(maxDevR, Math.abs(c.roll - c.terrainRoll()));
            maxComp = Math.max(maxComp, c.maxCompression());
            minClear = Math.min(minClear, c.groundClearance());
            float restY = wave.heightAt(b.x, b.z) + rig.wheelRadius - c.staticCompression();
            maxYDev = Math.max(maxYDev, Math.abs(c.y - restY));
        }
        float dist = (float) Math.hypot(b.x, b.z);
        check("巡航：真跑出去了（30s > 150 m）", dist > 150f,
                String.format(Locale.US, "dist=%.1f m v=%.2f m/s", dist, b.speed));
        check("动态跟随纵坡（全程偏差 < 2.5°）", maxDevP < 2.5f,
                String.format(Locale.US, "max|pitch−坡|=%.3f°", maxDevP));
        check("动态跟随横坡（全程偏差 < 2.5°）", maxDevR < 2.5f,
                String.format(Locale.US, "max|roll−坡|=%.3f°", maxDevR));
        check("动态接触（接地步 ≥ 95%）", contactSteps >= steps * 0.95f,
                contactSteps + "/" + steps);
        check("腾空是瞬态（最长连续全轮离地 ≤ 0.6 s）", maxAirRun <= 36,
                String.format(Locale.US, "%d 步 = %.3f s", maxAirRun, maxAirRun / 60f));
        check("压缩量不超行程（0..travelMax）", maxComp <= rig.travelMax,
                String.format(Locale.US, "%.4f / %.4f", maxComp, rig.travelMax));
        check("不陷穿（穿透 ≤ 行程）", minClear > -(rig.travelMax + 0.01f),
                String.format(Locale.US, "minClear=%.4f m", minClear));
        check("第三条轴随起伏走（离该点静置高度 < 0.3m）", maxYDev < 0.3f,
                String.format(Locale.US, "maxΔ=%.4f m", maxYDev));
    }

    private static void testTerrainFollowingAndSnapshot() {
        System.out.println();
        System.out.println("[8a] 受控起伏地（A=1.5m / L=70m）巡航：动态跟随");
        testSmoothFollow();

        System.out.println();
        System.out.println("[8b] 真实高度场跑 60s：高速越野不散架 + 快照带姿态");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 2);
        hub.submit(Command.THROTTLE, 0f, 1f, 0f);      // 0 号车满油门，1 号车不动

        int sampled = 0;
        int contactSteps = 0;
        int deepSteps = 0;
        float maxTilt = 0f;
        float maxDevP = 0f;
        float sumDevP = 0f;
        float minClear = Float.MAX_VALUE;
        boolean finite = true;
        for (long t = Hub.MAX_CATCHUP; t <= 3600L; t += Hub.MAX_CATCHUP) {
            w.pumpTo(t);
            Chassis c = w.chassis(0);
            sampled++;
            boolean touch = false;
            for (Suspension sw : c.wheels) {
                if (sw.contact) {
                    touch = true;
                }
            }
            if (touch) {
                contactSteps++;
            }
            float clr = c.groundClearance();
            if (clr < -(rig.travelMax + 0.005f)) {
                deepSteps++;
            }
            float devP = Math.abs(c.pitch - c.terrainPitch());
            sumDevP += devP;
            maxDevP = Math.max(maxDevP, devP);
            maxTilt = Math.max(maxTilt, Math.max(Math.abs(c.pitch), Math.abs(c.roll)));
            minClear = Math.min(minClear, clr);
            finite = finite && Float.isFinite(c.y) && Float.isFinite(c.vy)
                    && Float.isFinite(c.pitch) && Float.isFinite(c.roll)
                    && Float.isFinite(w.body(0).speed);
        }

        RigBody b = w.body(0);
        Chassis c = w.chassis(0);
        float dist = (float) Math.hypot(b.x, b.z);
        float contactFrac = contactSteps / (float) sampled;
        float deepFrac = deepSteps / (float) sampled;
        float meanDevP = sumDevP / sampled;

        check("数值有限（没有 NaN / Inf 渗进来）", finite, "finite=" + finite);
        check("满油门 60s：车真的开出去了（> 100 m）", dist > 100f,
                String.format(Locale.US, "dist=%.1f m v=%.2f m/s", dist, b.speed));
        check("跑动中不翻车（|pitch|,|roll| < 25°）", maxTilt < 25f,
                String.format(Locale.US, "maxTilt=%.2f°", maxTilt));
        check("姿态无系统性歪斜（|pitch − 坡| 均值 < 5°）", meanDevP < 5f,
                String.format(Locale.US, "均值 %.3f° / 峰值 %.3f°", meanDevP, maxDevP));
        check("高速越野仍主要接地（接触步占比 > 80%）", contactFrac > 0.80f,
                String.format(Locale.US, "%d/%d = %.3f", contactSteps, sampled, contactFrac));
        check("穿透被悬挂吃住（间隙 > −(行程 + 10cm)）",
                minClear > -(rig.travelMax + 0.10f),
                String.format(Locale.US, "minClear=%.4f m / 行程 %.4f", minClear, rig.travelMax));
        check("深穿透（打到限位）是瞬态（占比 < 10%）", deepFrac < 0.10f,
                String.format(Locale.US, "%d/%d = %.4f", deepSteps, sampled, deepFrac));

        RigBody p = w.body(1);
        Chassis pc = w.chassis(1);
        check("未操作的车原地不动（坡上静摩擦摁住）",
                p.speed == 0f && p.x == 0f && p.z == 0f,
                String.format(Locale.US, "v=%.6f pos=(%.4f,%.4f) 坡=%.2f°/%.2f°",
                        p.speed, p.x, p.z, pc.terrainPitch(), pc.terrainRoll()));

        Snapshot s = new Snapshot();
        check("取快照成功", w.readSnapshot(s), "step=" + w.step());
        check("快照 y / pitch / roll 与物理逐位一致",
                sameBits(s.y[0], c.y) && sameBits(s.pitch[0], c.pitch) && sameBits(s.roll[0], c.roll),
                String.format(Locale.US, "y=%.4f pitch=%.4f roll=%.4f", s.y[0], s.pitch[0], s.roll[0]));
        check("快照悬挂载荷 = 当前最深压缩量（逐位一致）",
                sameBits(s.suspTravel[0], c.maxCompression()),
                String.format(Locale.US, "%.6f m", s.suspTravel[0]));
        check("快照悬挂量在量程内（0..travelMax）",
                s.suspTravel[0] >= 0f && s.suspTravel[0] <= rig.travelMax,
                String.format(Locale.US, "%.4f / %.4f", s.suspTravel[0], rig.travelMax));

        Snapshot cp = new Snapshot();
        cp.copyFrom(s);
        check("copyFrom 带上新载荷（y/pitch/roll/悬挂）",
                sameBits(cp.y[0], s.y[0]) && sameBits(cp.pitch[0], s.pitch[0])
                        && sameBits(cp.roll[0], s.roll[0]) && sameBits(cp.suspTravel[0], s.suspTravel[0]),
                "copy ok");
        cp.clear();
        check("clear 清零新载荷（不然会读到上一局残影）",
                cp.y[0] == 0f && cp.pitch[0] == 0f && cp.roll[0] == 0f && cp.suspTravel[0] == 0f,
                "cleared");
        check("未操作车的姿态也在快照里（车车都有，不是只算第一辆）",
                s.y[1] > -100f && s.y[1] < 100f && s.pitch[1] > -45f && s.pitch[1] < 45f,
                String.format(Locale.US, "y1=%.4f pitch1=%.3f", s.y[1], s.pitch[1]));
    }

    // ---- [9] 确定性与重放：姿态/悬挂也必须逐位复原 ----

    private static void testDeterminismAndReplay() {
        System.out.println();
        System.out.println("[9] 100 次确定性 + 回滚重放：姿态与悬挂逐位复原");

        long first = 0L;
        boolean same = true;
        for (int run = 0; run < 100; run++) {
            Hub h = new Hub();
            PhysicsWorker ww = PhysicsWorker.fromRigText(h, RIG_TEXT, 4);
            feedFixedInput(h);
            driveTo(ww, 600L);
            if (run == 0) {
                first = ww.digest();
            } else if (ww.digest() != first) {
                same = false;
            }
        }
        check("100 次重跑（含地形与姿态）：摘要逐位一致", same, hex(first));
        System.out.println("  · T5 定版摘要 digest_phys = " + hex(first)
                + "（历史 0x7303FDAC68B95BEE 作废：地形与姿态已进摘要，属计划内变更）");

        Hub ha = new Hub();
        PhysicsWorker wa = PhysicsWorker.fromRigText(ha, RIG_TEXT, 4);
        feedFixedInput(ha);
        driveTo(wa, 605L);
        long da = wa.digest();
        RigState rs = new RigState();
        rs.capture(wa.body(2));
        ChassisState cs = new ChassisState();
        cs.capture(wa.chassis(2));

        Hub hb = new Hub();
        PhysicsWorker wb = PhysicsWorker.fromRigText(hb, RIG_TEXT, 4);
        feedFixedInput(hb);
        driveTo(wb, 605L);
        check("双胞胎同输入同摘要", wb.digest() == da, hex(da) + " vs " + hex(wb.digest()));

        long ck = wb.checkpointStep();
        check("有 checkpoint 可起跳", ck >= 0L, "ck=" + ck);
        check("回滚重放：恢复成功", wb.recoverTo(ck), "ck=" + ck);
        check("回滚后步号回到 checkpoint", wb.step() == ck, "step=" + wb.step() + " ck=" + ck);

        driveTo(wb, 605L);
        check("回滚重跑：摘要逐位回到停转前", wb.digest() == da, hex(da) + " vs " + hex(wb.digest()));

        RigState nowR = new RigState();
        nowR.capture(wb.body(2));
        ChassisState nowC = new ChassisState();
        nowC.capture(wb.chassis(2));
        check("平面状态逐位复原（含接地法向力）", rs.sameAs(nowR), "sameAs=" + rs.sameAs(nowR));
        check("姿态 / 悬挂状态逐位复原（T5 的重点）", cs.sameAs(nowC), "sameAs=" + cs.sameAs(nowC));
        check("重放不发布中间态（恢复后 step 与账一致）",
                wb.step() == 605L && wb.recoveries() == 1L && wb.recoveryFailures() == 0L,
                "step=" + wb.step() + " rc=" + wb.recoveries() + " rcf=" + wb.recoveryFailures());
    }

    // ---- [10] 姿态模型量纲/量级体检 ----

    private static void testAttitudeSanity() {
        System.out.println();
        System.out.println("[10] 姿态模型体检：惯性矩、行程、轮数");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        Chassis c = new Chassis(rig, new FlatGround());
        check("俯仰惯性矩量级合理（1e4..1e7 kg·m²）",
                c.inertiaPitch > 1e4f && c.inertiaPitch < 1e7f,
                String.format(Locale.US, "%.4g kg·m²", c.inertiaPitch));
        check("侧倾惯性矩 < 俯仰惯性矩（坦克几何）", c.inertiaRoll < c.inertiaPitch,
                String.format(Locale.US, "roll=%.4g pitch=%.4g", c.inertiaRoll, c.inertiaPitch));
        check("静态压缩量在行程内（0..travelMax）",
                c.staticCompression() > 0f && c.staticCompression() < rig.travelMax,
                String.format(Locale.US, "%.4f m / 行程 %.4f m", c.staticCompression(), rig.travelMax));
        check("车轮 = 双侧 × 每侧轮数", c.wheels.length == 2 * rig.wheelsPerSide,
                c.wheels.length + " 个");
        check("未跑动时最深压缩量 = 静压缩量", near(c.maxCompression(), c.staticCompression(), 1e-6f),
                String.format(Locale.US, "%.6f / %.6f", c.maxCompression(), c.staticCompression()));
    }

    // ---- [11] 预算 ----

    private static void testPerfBudget() {
        System.out.println();
        System.out.println("[11] 预算：单步 16.6ms 里塞得下多少台车");

        RigSpec rig = RigParser.parse(RIG_TEXT);
        Chassis[] cs = new Chassis[40];
        for (int i = 0; i < cs.length; i++) {
            cs[i] = new Chassis(rig, TerrainGround.INSTANCE);
        }
        int steps = 600;
        long t0 = System.nanoTime();
        for (int s = 0; s < steps; s++) {
            for (Chassis c : cs) {
                c.step(DT);
            }
        }
        double ms = (System.nanoTime() - t0) / 1e6 / steps;
        check("40 台 × 600 步：单步 ≤ 2ms", ms <= 2.0,
                String.format(Locale.US, "%.4f ms/步（含 480 次接触求解）", ms));
        check("地形采样是纯函数：同点两次调用逐位一致",
                sameBits(TerrainGround.INSTANCE.heightAt(37.5f, -12.25f),
                        TerrainGround.INSTANCE.heightAt(37.5f, -12.25f)), "ok");
    }

    // ---- 工具 ----

    private static void driveTo(PhysicsWorker w, long steps) {
        for (long t = Hub.MAX_CATCHUP; t <= steps; t += Hub.MAX_CATCHUP) {
            w.pumpTo(t);
        }
        w.pumpTo(steps);
    }

    private static void feedFixedInput(Hub hub) {
        for (int i = 0; i < 60; i++) {
            float v = (i % 10) * 0.1f;
            hub.submit(Command.THROTTLE, i % 2, v, 0f);
            hub.submit(Command.STEER, i % 3, -0.4f + 0.1f * (i % 5), 0f);
            hub.submit(Command.BRAKE, i % 2, i % 7 == 0 ? 0.2f : 0f, 0f);
        }
    }

    private static boolean allContact(Chassis c) {
        for (Suspension w : c.wheels) {
            if (!w.contact) {
                return false;
            }
        }
        return true;
    }

    private static boolean near(float a, float b, float eps) {
        return Math.abs(a - b) <= eps;
    }

    private static boolean rel(float a, float b, float eps) {
        return Math.abs(a - b) <= Math.abs(b) * eps;
    }

    private static boolean sameBits(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }

    private static String hex(long v) {
        return String.format(Locale.US, "0x%016X", v);
    }

    private static void check(String what, boolean ok, String detail) {
        checks++;
        if (!ok) {
            failed++;
        }
        System.out.printf(Locale.US, "  %s %s%s%n", ok ? "[ok]" : "[!!]", what,
                detail == null || detail.isEmpty() ? "" : "  — " + detail);
    }
}
