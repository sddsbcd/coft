package coft.tools;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.loop.Snapshot;

/**
 * T2 离线自检：物理线程接线（中枢步号 → 物理推进 → 快照发布）。
 *
 * 验收门槛（PLAN-THREAD §6 的 T2）：
 *   ① 同输入跑 100 次，行为摘要逐位一致；
 *   ② MAX_CATCHUP 触顶时 lagSteps 如实上报，且**绝不灌大步**（轨迹与逐段推进者一致）。
 * 另加三条现场纪律的回归：命令真进物理、快照不超前不撕裂、暂停即停转。
 */
public final class T2PhysicsSelfTest {

    private static int checks;
    private static int failed;

    /** 与 M3SimSelfTest 同源的 rig 文本：跨自检用同一份参数，避免"改了参数只过一半"。 */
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
        System.out.println("=== COFT T2 物理线程自检 ===");

        testDeterminism100();
        testCatchupCapAndHonestLedger();
        testThreadFollowsHub();
        testCommandsReachPhysics();
        testPauseFreezesPhysics();

        System.out.println();
        System.out.println(String.format(Locale.US, "=== 结果: %d 项检查, %d 项失败 ===", checks, failed));
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- [1] 确定性：同输入 100 次 ----

    /** 固定输入序列：60 组"油门 + 交替转向 + 第二车油门"，避免任何随机源。 */
    private static void feedFixedInput(Hub hub, int groups) {
        for (int i = 0; i < groups; i++) {
            hub.submit(Command.THROTTLE, 0f, 1f, 0f);
            hub.submit(Command.STEER, 0f, (i % 2 == 0) ? 0.4f : -0.4f, 0f);
            hub.submit(Command.THROTTLE, 1f, 0.7f, 0f);
        }
    }

    private static void testDeterminism100() {
        System.out.println();
        System.out.println("[1] 同输入 100 次重跑：轨迹摘要逐位一致");
        long first = 0L;
        boolean same = true;
        long exec = 0L;
        long lag = -1L;
        long cmd = 0L;
        for (int run = 0; run < 100; run++) {
            Hub hub = new Hub();
            PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 4);
            feedFixedInput(hub, 60);
            for (long t = Hub.MAX_CATCHUP; t <= 600L; t += Hub.MAX_CATCHUP) {
                w.pumpTo(t);
            }
            long d = w.digest();
            if (run == 0) {
                first = d;
            } else if (d != first) {
                same = false;
            }
            exec = w.executedSteps();
            lag = w.lagSteps();
            cmd = w.commandsApplied();
        }
        check("100 次重跑摘要一致（同输入 ⟺ 同轨迹）", same,
                "digest=" + String.format(Locale.US, "%016x", first));
        check("600 步跑满、零落后（无静默跳步）", exec == 600L && lag == 0L,
                "exec=" + exec + " lag=" + lag);
        check("180 条命令全数进入物理", cmd == 180L, "cmd=" + cmd);
    }

    // ---- [2] 追赶封顶 + 如实记账 + 不灌大步 ----

    private static void testCatchupCapAndHonestLedger() {
        System.out.println();
        System.out.println("[2] 追赶封顶：落后只记账不灌大步（轨迹与逐段推进者一致）");

        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 1);
        hub.submit(Command.THROTTLE, 0f, 1f, 0f);

        long exec = w.pumpTo(1000L);
        check("单轮追赶封顶 MAX_CATCHUP", exec == Hub.MAX_CATCHUP, "exec=" + exec);
        check("步号只推进到封顶值", w.step() == Hub.MAX_CATCHUP, "step=" + w.step());
        check("落后如实记账（995 步）", w.lagSteps() == 1000L - Hub.MAX_CATCHUP, "lag=" + w.lagSteps());
        check("执行步数与步号一笔账（无静默跳步）", w.executedSteps() == w.step(),
                "exec=" + w.executedSteps() + " step=" + w.step());

        long lag0 = w.lagSteps();
        w.pumpTo(3000L);
        check("继续追仍封顶，落后持续累计", w.step() == Hub.MAX_CATCHUP * 2L
                && w.lagSteps() == lag0 + (3000L - Hub.MAX_CATCHUP * 2L),
                "step=" + w.step() + " lag=" + w.lagSteps());

        // 反证：丢掉的步不产生位移 —— 与"老老实实逐段推进到同步号"的轨迹摘要必须一致。
        Hub h2 = new Hub();
        PhysicsWorker w2 = PhysicsWorker.fromRigText(h2, RIG_TEXT, 1);
        h2.submit(Command.THROTTLE, 0f, 1f, 0f);
        for (long t = Hub.MAX_CATCHUP; t <= Hub.MAX_CATCHUP * 2L; t += Hub.MAX_CATCHUP) {
            w2.pumpTo(t);
        }
        check("落后丢弃不灌大步：轨迹摘要与逐段推进者一致", w.digest() == w2.digest(),
                String.format(Locale.US, "%016x vs %016x", w.digest(), w2.digest()));
        check("（对照）两者落后量不同 —— 证明摘要只认物理状态、不认记账",
                w.lagSteps() != w2.lagSteps(),
                "lag=" + w.lagSteps() + " vs " + w2.lagSteps());
    }

    // ---- [3] 线程模式：追步号 + 快照并发无撕裂 ----

    private static void testThreadFollowsHub() throws Exception {
        System.out.println();
        System.out.println("[3] 线程模式：物理追中枢步号、渲染侧并发取件无撕裂");

        final Hub hub = new Hub();
        final PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 4);
        final Snapshot dst = new Snapshot();
        final AtomicBoolean stop = new AtomicBoolean(false);
        final AtomicInteger okReads = new AtomicInteger();
        final AtomicInteger staleReads = new AtomicInteger();
        final AtomicInteger torn = new AtomicInteger();

        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                Snapshot mine = new Snapshot();
                while (!stop.get()) {
                    if (w.readSnapshot(mine)) {
                        okReads.incrementAndGet();
                        if (!mine.selfConsistent()) {
                            torn.incrementAndGet();
                        }
                    } else {
                        staleReads.incrementAndGet();
                    }
                }
            }
        }, "t2-reader");
        reader.setDaemon(true);

        hub.start();
        w.start();
        reader.start();
        Thread.sleep(1000);
        long hs = hub.step();
        long ps = w.step();

        check("中枢在跑", hs > 50L, "hub step=" + hs);
        check("物理跟上中枢（滞后 ≤ 2 步）", ps > 0L && hs - ps <= 2L,
                "hub=" + hs + " phys=" + ps);
        check("两侧都无崩溃", hub.crash() == null && w.crash() == null,
                String.valueOf(hub.crash()) + " / " + String.valueOf(w.crash()));

        boolean got = w.readSnapshot(dst);
        long psAfter = w.step();
        check("渲染侧读到物理快照", got, String.valueOf(got));
        check("快照 step 不超前于物理已推进步号", dst.step > 0L && dst.step <= psAfter,
                "snap=" + dst.step + " phys=" + psAfter);
        check("快照自洽（seal 校验和吻合）", dst.selfConsistent(), "checksum=" + dst.checksum);
        check("车数与车号映射正确", dst.cars == 4 && dst.carId[0] == 0 && dst.carId[3] == 3,
                "cars=" + dst.cars);
        check("T2 不猜插值：alpha = 0（口径留给 T4）", dst.alpha == 0f, "alpha=" + dst.alpha);
        check("并发读取中无一次撕裂", torn.get() == 0,
                "ok=" + okReads.get() + " stale=" + staleReads.get() + " torn=" + torn.get());
        check("读者确实读到过快照（未被饿死）", okReads.get() > 0, "ok=" + okReads.get());

        String rep = w.report();
        stop.set(true);
        reader.join(2000);
        w.stop();
        hub.stop();
        check("物理线程干净退出", w.awaitStop(2000), rep);
        check("中枢线程干净退出", hub.awaitStop(2000), hub.report());
    }

    // ---- [4] 命令真的进了物理 ----

    private static void testCommandsReachPhysics() {
        System.out.println();
        System.out.println("[4] 命令链路：中枢投递 → 物理消费 → 快照可见");

        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 2);
        Snapshot s = new Snapshot();
        check("未推进前无有效快照（绝不假造）", !w.readSnapshot(s), "hasValue=" + w.readSnapshot(s));

        w.pumpTo(Hub.MAX_CATCHUP);
        check("推进后可读到快照", w.readSnapshot(s), s.toString());

        hub.submit(Command.THROTTLE, 0f, 1f, 0f);
        for (long t = 10L; t <= 300L; t += Hub.MAX_CATCHUP) {
            w.pumpTo(t);
        }
        w.readSnapshot(s);
        check("油门命令真的进了物理：车 0 有速度", s.speed[0] > 1f, "v0=" + s.speed[0]);
        check("未下命令的车 1 静止", s.speed[1] == 0f, "v1=" + s.speed[1]);
        check("车 0 确实产生位移", s.x[0] != 0f || s.z[0] != 0f,
                "x=" + s.x[0] + " z=" + s.z[0]);

        hub.submit(Command.THROTTLE, 0f, 0f, 0f);
        hub.submit(Command.BRAKE, 0f, 1f, 0f);
        for (long t = 305L; t <= 900L; t += Hub.MAX_CATCHUP) {
            w.pumpTo(t);
        }
        w.readSnapshot(s);
        check("刹车命令生效：车 0 停住", Math.abs(s.speed[0]) < 0.05f, "v0=" + s.speed[0]);

        long drop0 = w.commandsDropped();
        long unwired0 = w.commandsUnwired();
        hub.submit(Command.THROTTLE, 99f, 1f, 0f);   // 越界车号
        hub.submit(12345, 0f, 0f, 0f);               // 未知种类
        hub.submit(Command.FIRE, 0f, 0f, 0f);        // 已知但未接线
        hub.submit(Command.RELOAD, 0f, 0f, 0f);
        w.pumpTo(905L);
        check("越界车号 / 未知种类被显式丢弃并记账", w.commandsDropped() == drop0 + 2L,
                "drop=" + w.commandsDropped());
        check("FIRE / RELOAD 已接线（T6）：不再记未接线", w.commandsUnwired() == unwired0,
                "unwired=" + w.commandsUnwired());
        check("异常命令不崩", w.crash() == null, String.valueOf(w.crash()));
    }

    // ---- [5] 暂停即停转 ----

    private static void testPauseFreezesPhysics() throws Exception {
        System.out.println();
        System.out.println("[5] 暂停：中枢冻结步号 → 物理自然停转（不另设开关）");

        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 2);
        hub.submit(Command.THROTTLE, 0f, 1f, 0f);
        hub.start();
        w.start();
        Thread.sleep(400);

        hub.setPaused(true);
        Thread.sleep(200);
        long a = w.step();
        Thread.sleep(400);
        long b = w.step();
        check("暂停期间物理停转", a == b && a > 0L, "step " + a + " -> " + b);
        check("暂停期间物理线程仍在位（不靠停线程实现暂停）", w.isRunning(), w.report());

        hub.setPaused(false);
        Thread.sleep(400);
        check("恢复后物理继续推进", w.step() > b, "step " + b + " -> " + w.step());

        w.stop();
        hub.stop();
        check("收尾干净", w.awaitStop(2000) && hub.awaitStop(2000)
                && w.crash() == null && hub.crash() == null, w.report());
    }

    // ---- 基座 ----

    private static void check(String name, boolean pass, String detail) {
        checks++;
        if (pass) {
            System.out.println("[PASS] " + name + (detail == null ? "" : "  <" + detail + ">"));
        } else {
            failed++;
            System.out.println("[FAIL] " + name + "  <" + detail + ">");
        }
    }
}
