package coft.tools;

import java.util.Locale;

import coft.loop.Command;
import coft.loop.CommandRing;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.loop.Snapshot;
import coft.loop.Watchdog;
import coft.sim.RigState;

/**
 * T3 离线自检：看门狗 + 降级冻结 + 命令日志重放恢复（PLAN-THREAD §4 / §6 的 T3）。
 *
 * 验收门槛：
 *   ① 人为停转：100ms 报警、300ms 冻结降级，**中枢帧率曲线纹丝不动**；
 *   ② 重放恢复后行为摘要与停转前**逐位一致**，且恢复后继续推进不漂移；
 *   ③ 恢复不了的情形（无 checkpoint、日志空洞、目标非法）必须**如实拒绝**并记账。
 *
 * 手法说明：停转用"物理侧不再推进"来构造（真线程 + 不再 pump），因为它正是线上唯一的失效形态；
 * 中枢照常跑，看门狗靠"连续多少中枢步没有新 physSeq"判定 —— 判据里没有墙钟。
 */
public final class T3WatchdogSelfTest {

    private static int checks;
    private static int failed;

    /** 与 M3SimSelfTest / T2PhysicsSelfTest 同源的 rig 文本。 */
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
        System.out.println("=== COFT T3 看门狗与重放恢复自检 ===");

        testWatchdogThresholds();
        testStallFreezesAndHubKeepsRunning();
        testReplayRecovery();
        testRecoveryRefusesHonestly();
        testCheckpointAndRollback();

        System.out.println();
        System.out.println(String.format(Locale.US, "=== 结果: %d 项检查, %d 项失败 ===", checks, failed));
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- [1] 看门狗档位：离线合成步号，精确卡边界 ----

    private static void testWatchdogThresholds() {
        System.out.println();
        System.out.println("[1] 看门狗档位：6 步报警 / 18 步降级，判据只认中枢步号");

        Watchdog wd = new Watchdog();

        int st = Watchdog.OK;
        for (long s = 1L; s <= 100L; s++) {
            st = wd.observe(s, 0L, false);         // 物理还没出过第一份快照
        }
        check("未起跑不算停转（开机不误报）", st == Watchdog.OK && !wd.degraded() && !wd.frozen(),
                wd.report());

        check("第一份快照到达即 OK", wd.observe(101L, 2L, true) == Watchdog.OK, wd.report());

        for (long s = 102L; s <= 106L; s++) {
            st = wd.observe(s, 2L, true);          // idle = 5 步
        }
        check("停滞 5 步：仍 OK（100ms 档未到）", st == Watchdog.OK && !wd.degraded(),
                "state=" + wd.stateName());

        st = wd.observe(107L, 2L, true);           // idle = 6 步
        check("停滞 6 步：STALLED（≈100ms）", st == Watchdog.STALLED && !wd.degraded(),
                "state=" + wd.stateName());

        for (long s = 108L; s <= 118L; s++) {
            st = wd.observe(s, 2L, true);          // idle = 17 步
        }
        check("停滞 17 步：仍 STALLED（300ms 档未到）", st == Watchdog.STALLED && !wd.degraded()
                && !wd.frozen(), "state=" + wd.stateName());

        st = wd.observe(119L, 2L, true);           // idle = 18 步
        check("停滞 18 步：LOST + 冻结 + 降级（≈300ms）",
                st == Watchdog.LOST && wd.frozen() && wd.degraded(), wd.report());

        st = wd.observe(120L, 4L, true);           // 物理又出新快照
        check("physSeq 重新跳动 → 档位回 OK", st == Watchdog.OK, wd.report());
        check("但降级不许被悄悄抹掉", wd.degraded() && !wd.frozen(), wd.report());
        wd.clearDegraded();
        check("恢复动作后显式解除降级", !wd.degraded(), wd.report());

        long stallNs = (long) Watchdog.STALL_TICKS * Hub.STEP_NS;
        long lostNs = (long) Watchdog.LOST_TICKS * Hub.STEP_NS;
        check("门槛换算 = 100ms / 300ms",
                stallNs >= 99_000_000L && stallNs <= 101_000_000L
                        && lostNs >= 299_000_000L && lostNs <= 301_000_000L,
                (stallNs / 1_000_000L) + "ms / " + (lostNs / 1_000_000L) + "ms");
        check("档位变迁计数准确（3 次变迁、1 次 LOST、1 次回位）",
                wd.transitions() == 3L && wd.lostCount() == 1L && wd.recovered() == 1L, wd.report());
    }

    // ---- [2] 现场停转：中枢照常跑 + 快照定格 + 降级 ----

    private static void testStallFreezesAndHubKeepsRunning() throws Exception {
        System.out.println();
        System.out.println("[2] 现场停转：中枢不被拖住、快照定格、降级置位");

        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(hub, RIG_TEXT, 4);
        hub.start();
        Thread.sleep(300L);
        check("物理未起跑期间：OK 且不冻结（不把还没开跑当成挂了）",
                hub.watchdog().state() == Watchdog.OK && !hub.degraded() && !hub.frozen(),
                hub.report());

        w.pumpTo(5L);                              // 出一份快照，然后物理"停转"（不再推进）
        long h0 = hub.step();
        Thread.sleep(400L);
        long h1 = hub.step();
        check("中枢照常跑：物理停转 400ms 未拖住中枢节拍", h1 - h0 >= 15L,
                "hub " + h0 + " -> " + h1);

        check("看门狗判 LOST", hub.watchdog().state() == Watchdog.LOST, hub.watchdog().report());
        check("降级置位 + 已冻结", hub.degraded() && hub.frozen(), hub.report());
        check("定格步号 = 停转前最后一份（5）", hub.frozenStep() == 5L,
                "frozenStep=" + hub.frozenStep());

        Snapshot s = new Snapshot();
        boolean got = hub.readSnapshot(s);
        check("冻结期间仍能取件（画面定格，不是没数据）", got && s.step == 5L, s.toString());
        check("定格快照自洽 + 车数完整",
                s.selfConsistent() && hub.frozenSnapshot().selfConsistent() && s.cars == 4,
                "checksum=" + s.checksum);

        hub.stop();
        check("中枢收尾干净（看门狗没把中枢拖出异常）",
                hub.awaitStop(2000L) && hub.crash() == null, hub.report());
    }

    // ---- [3] 重放恢复：摘要逐位一致 + 恢复后不漂移 ----

    private static void testReplayRecovery() throws Exception {
        System.out.println();
        System.out.println("[3] 重放恢复：与停转前逐位一致，恢复后继续推进不漂移");

        // 参照组：全程不掉线
        Hub h0 = new Hub();
        PhysicsWorker w0 = PhysicsWorker.fromRigText(h0, RIG_TEXT, 4);
        feedFixedInput(h0, 30);
        for (long t = Hub.MAX_CATCHUP; t <= 205L; t += Hub.MAX_CATCHUP) {
            w0.pumpTo(t);
        }

        // 实验组：同一份命令、同一驱动节奏，跑到 205 后停转
        Hub h1 = new Hub();
        PhysicsWorker w1 = PhysicsWorker.fromRigText(h1, RIG_TEXT, 4);
        feedFixedInput(h1, 30);
        for (long t = Hub.MAX_CATCHUP; t <= 205L; t += Hub.MAX_CATCHUP) {
            w1.pumpTo(t);
        }
        check("两组同驱动到 205 步：摘要一致（后面才有得比）",
                w0.digest() == w1.digest() && w1.step() == 205L, hex(w0.digest(), w1.digest()));

        long preDigest = w1.digest();
        long preApplied = w1.commandsApplied();
        long preLogWritten = w1.commandLog().written();
        RigState[] pre = new RigState[4];
        for (int i = 0; i < 4; i++) {
            pre[i] = new RigState();
            pre[i].capture(w1.body(i));
        }

        // 真停转：中枢在跑、物理不再推进 → 看门狗定格
        h1.start();
        Thread.sleep(400L);
        check("停转被捕获并定格在 205",
                h1.frozen() && h1.degraded() && h1.frozenStep() == 205L, h1.report());
        check("停转期间物理侧无崩溃", w1.crash() == null, w1.report());

        long ck = w1.checkpointStep();
        check("checkpoint = 205 之前最近的间隔点（180）", ck == 180L, "ck=" + ck);

        boolean ok = w1.recoverTo(h1.frozenStep());   // 唯一写者 = 物理侧
        check("重放恢复成功", ok, w1.report());
        check("恢复后步号回位", w1.step() == 205L, "step=" + w1.step());
        check("恢复后 digest 与停转前逐位一致", w1.digest() == preDigest, hex(preDigest, w1.digest()));
        check("恢复后每辆车状态逐字段一致", allMatch(pre, w1), "车辆状态位比对");
        check("恢复后命令计数与停转前一致", w1.commandsApplied() == preApplied,
                "cmd=" + w1.commandsApplied() + " vs " + preApplied);
        check("重放步数单独记账（205-180=25）", w1.replayedSteps() == 25L,
                "rpl=" + w1.replayedSteps());
        check("重放不受 MAX_CATCHUP 封顶（一次跨 25 步）",
                w1.replayedSteps() > Hub.MAX_CATCHUP, "rpl=" + w1.replayedSteps());
        check("恢复不破坏历史日志（回滚只截掉未来）",
                w1.commandLog().written() == preLogWritten,
                w1.commandLog().written() + " vs " + preLogWritten);

        Snapshot s = new Snapshot();
        check("恢复发布快照 = 复原态", w1.readSnapshot(s) && s.step == 205L && s.selfConsistent(),
                s.toString());

        h1.clearDegraded();
        check("恢复动作后解除降级与冻结", !h1.degraded() && !h1.frozen(), h1.report());

        // 恢复后带新命令继续推进：与从未停转的参照组逐位一致
        for (int i = 0; i < 10; i++) {
            h0.submit(Command.THROTTLE, 0f, 0.9f, 0f);
            h0.submit(Command.STEER, 0f, -0.3f, 0f);
            h1.submit(Command.THROTTLE, 0f, 0.9f, 0f);
            h1.submit(Command.STEER, 0f, -0.3f, 0f);
        }
        for (long t = 210L; t <= 300L; t += Hub.MAX_CATCHUP) {
            w0.pumpTo(t);
            w1.pumpTo(t);
        }
        check("恢复后继续推进：与从未停转者逐位一致",
                w0.digest() == w1.digest() && w0.step() == w1.step() && w1.step() == 300L,
                hex(w0.digest(), w1.digest()));
        check("全程无崩溃", w1.crash() == null && h1.crash() == null, w1.report());

        h1.stop();
        check("中枢收尾干净", h1.awaitStop(2000L), h1.report());
    }

    // ---- [4] 恢复不了就如实拒绝 ----

    private static void testRecoveryRefusesHonestly() {
        System.out.println();
        System.out.println("[4] 恢复失败路径：一律如实拒绝并记账，绝不半复原");

        Hub h = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(h, RIG_TEXT, 2);

        check("无 checkpoint 时拒绝恢复", !w.recoverTo(10L) && w.recoveryFailures() == 1L,
                w.report());

        for (long t = 5L; t <= 30L; t += 5L) {
            w.pumpTo(t);
        }
        long ck = w.checkpointStep();
        check("checkpoint 落在 30", ck == 30L && w.checkpoints() >= 1L, "ck=" + ck);
        long d0 = w.digest();

        check("target 早于 checkpoint：拒绝", !w.recoverTo(20L) && w.recoveryFailures() == 2L,
                w.report());
        check("拒绝后状态未变（不许半复原）", w.digest() == d0 && w.step() == 30L,
                hex(d0, w.digest()));

        // 制造日志空洞：灌爆定容环
        for (int round = 0; round < 5; round++) {
            for (int i = 0; i < CommandRing.CAP; i++) {
                h.submit(Command.THROTTLE, 0f, 0.5f, 0f);
            }
            w.pumpTo(w.step() + 1L);
        }
        check("日志被环覆盖：记下被覆盖记录的最大施加步号",
                w.commandLog().dropped() > 0L && w.commandLog().lastDroppedStep() > ck,
                w.commandLog().report());

        long d1 = w.digest();
        long s1 = w.step();
        check("日志有空洞：拒绝恢复（这比假装成功值钱）",
                !w.recoverTo(s1) && w.recoveryFailures() == 3L, w.report());
        check("拒绝后状态仍未变", w.digest() == d1 && w.step() == s1, hex(d1, w.digest()));
        check("失败全程无崩溃、计数只增不改", w.crash() == null, w.report());
    }

    // ---- [5] checkpoint 纪律与回滚 ----

    private static void testCheckpointAndRollback() {
        System.out.println();
        System.out.println("[5] checkpoint 纪律：步号不越界、回滚再复原逐位一致");

        Hub h = new Hub();
        PhysicsWorker w = PhysicsWorker.fromRigText(h, RIG_TEXT, 2);
        h.submit(Command.THROTTLE, 0f, 1f, 0f);
        for (long t = Hub.MAX_CATCHUP; t <= 600L; t += Hub.MAX_CATCHUP) {
            w.pumpTo(t);              // 单轮封顶 5 步：整段推进必须按封顶步长驱动
        }
        check("每 30 步一份 checkpoint（600/30=20 份）", w.checkpoints() == 20L,
                "ck=" + w.checkpoints());
        check("checkpoint 步号不超前于已推进步号",
                w.checkpointStep() == 600L && w.checkpointStep() <= w.step(),
                "ck=" + w.checkpointStep() + " step=" + w.step());

        long d605 = 0L;
        w.pumpTo(605L);
        d605 = w.digest();

        check("回滚 5 步再复原：摘要仍逐位一致（205→600 段同理）",
                w.recoverTo(605L) && w.digest() == d605 && w.step() == 605L,
                hex(d605, w.digest()));
        check("回滚本身也不受封顶限制（605→600）",
                w.recoverTo(600L) && w.step() == 600L && w.digest() != d605,
                "step=" + w.step());
        check("回滚后再复原到 605 仍一致（日志被正确截断）",
                w.recoverTo(605L) && w.digest() == d605, hex(d605, w.digest()));
        check("恢复与推进都不越权：无崩溃", w.crash() == null && h.crash() == null, w.report());
    }

    // ---- 基座 ----

    /** 固定输入序列（与 T2 同口径，避免"改了参数只过一半"）。 */
    private static void feedFixedInput(Hub hub, int groups) {
        for (int i = 0; i < groups; i++) {
            hub.submit(Command.THROTTLE, 0f, 1f, 0f);
            hub.submit(Command.STEER, 0f, (i % 2 == 0) ? 0.4f : -0.4f, 0f);
            hub.submit(Command.THROTTLE, 1f, 0.7f, 0f);
        }
    }

    private static boolean allMatch(RigState[] pre, PhysicsWorker w) {
        for (int i = 0; i < pre.length; i++) {
            if (!pre[i].matches(w.body(i))) {
                return false;
            }
        }
        return true;
    }

    private static String hex(long a, long b) {
        return String.format(Locale.US, "%016x vs %016x", a, b);
    }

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
