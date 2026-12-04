package coft.tools;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import coft.loop.Command;
import coft.loop.CommandRing;
import coft.loop.Hub;
import coft.loop.Snapshot;
import coft.loop.SnapshotSlot;

/**
 * T1 离线自检：中枢线程 + 三条通道骨架（不依赖 MC / GL，纯 Java）。
 *
 * 验收门槛（PLAN-THREAD §6 的 T1）：并发压力三档 ——
 *   ① 生产者快 / 消费者慢　② 消费者整帧不取　③ 乱序与 seq 冲突
 * 要求：中枢侧永不被阻塞、丢帧不崩、快照读侧永不读到撕裂数据。
 */
public final class T1HubSelfTest {

    private static int checks;
    private static int failed;

    public static void main(String[] args) throws Exception {
        System.out.println("=== COFT T1 中枢与通道自检 ===");

        testRingFifo();
        testRingOverflow();
        testSeqLockNoTear();
        testHubBeat();
        testHubNotBlocked();
        testPauseAndStop();

        System.out.println();
        System.out.println(String.format(Locale.US, "=== 结果: %d 项检查, %d 项失败 ===", checks, failed));
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- [1] 命令环：FIFO ----

    private static void testRingFifo() {
        System.out.println();
        System.out.println("[1] 命令环：严格 FIFO、空环不阻塞");
        CommandRing ring = new CommandRing();
        boolean fifo = true;
        String detail = "";
        for (int i = 0; i < 1000; i++) {
            if (!ring.push(i, Command.THROTTLE, i, 0f, 0f)) {
                fifo = false;
                detail = "第 " + i + " 条投递失败";
                break;
            }
        }
        Command out = new Command();
        for (int i = 0; i < 1000 && fifo; i++) {
            if (!ring.poll(out) || out.tick != i || out.kind != Command.THROTTLE || out.a != i) {
                fifo = false;
                detail = "第 " + i + " 条取回不符: " + out;
            }
        }
        check("1000 条 FIFO 逐条一致", fifo, detail);
        check("消费后环空", ring.isEmpty(), ring.report());
        check("空环 poll 返回 false（不假造命令）", !ring.poll(out), ring.report());
        check("投递/取出计数对账", ring.pushed() == 1000 && ring.popped() == 1000, ring.report());
    }

    // ---- [2] 命令环：满则丢最新 + 投递不阻塞 ----

    private static void testRingOverflow() {
        System.out.println();
        System.out.println("[2] 命令环：满则丢最新，投递永不阻塞（档①生产者快 / 消费者不来）");
        CommandRing ring = new CommandRing();
        for (int i = 0; i < CommandRing.CAP; i++) {
            ring.push(i, Command.BRAKE, i, 0f, 0f);
        }
        check("填满后 isFull", ring.isFull(), ring.report());
        check("再投递被拒（丢的是最新那条）", !ring.push(9999L, Command.BRAKE, 0f, 0f, 0f), ring.report());
        check("首次丢弃记账 = 1", ring.dropped() == 1, "dropped=" + ring.dropped());

        Command out = new Command();
        ring.poll(out);
        check("老命令仍在队首（保序优先于保新）", out.tick == 0, "首条 tick=" + out.tick);

        long t0 = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) {
            ring.push(0L, Command.BRAKE, 0f, 0f, 0f);
        }
        double ms = (System.nanoTime() - t0) / 1e6;
        check("满环投递 100 万次 < 200ms（不阻塞）", ms < 200.0, String.format(Locale.US, "%.2fms", ms));
        check("丢弃逐条记账（无静默丢弃）", ring.dropped() == 1_000_000L, "dropped=" + ring.dropped());
        System.out.println("       " + ring.report());
    }

    // ---- [3] 快照 seqlock：单写多读并发无撕裂 ----

    private static void testSeqLockNoTear() throws Exception {
        System.out.println();
        System.out.println("[3] 快照 seqlock：单写多读并发，永不撕裂（档③ seq 冲突）");
        final SnapshotSlot slot = new SnapshotSlot();
        final Snapshot src = new Snapshot();
        final int rounds = 200_000;
        final AtomicBoolean tearing = new AtomicBoolean(false);
        final AtomicBoolean stop = new AtomicBoolean(false);
        final AtomicInteger readerOk = new AtomicInteger();
        final AtomicInteger readerStale = new AtomicInteger();

        Thread[] readers = new Thread[4];
        for (int r = 0; r < readers.length; r++) {
            readers[r] = new Thread(new Runnable() {
                @Override
                public void run() {
                    Snapshot dst = new Snapshot();
                    while (!stop.get()) {
                        if (slot.readInto(dst)) {
                            readerOk.incrementAndGet();
                            if (!dst.selfConsistent()) {
                                tearing.set(true);
                            }
                        } else {
                            readerStale.incrementAndGet();
                        }
                    }
                }
            }, "reader-" + r);
            readers[r].setDaemon(true);
            readers[r].start();
        }

        for (int i = 1; i <= rounds; i++) {
            src.step = i;
            src.cars = Snapshot.MAX_CARS;
            for (int k = 0; k < Snapshot.MAX_CARS; k++) {
                src.carId[k] = k;
                src.x[k] = i;          // 自洽对：x = i, z = -i，撕裂必然被抓出来
                src.z[k] = -i;
            }
            slot.publish(src);
        }
        stop.set(true);
        for (Thread t : readers) {
            t.join(2000);
        }

        check("20 万轮发布中无一次撕裂", !tearing.get(), String.format(Locale.US, "ok=%d", readerOk.get()));
        check("读者确实读到过快照（读侧未被饿死）", readerOk.get() > 0, "ok=" + readerOk.get());
        check("写者发布计数对账", slot.publishes() == rounds, slot.report());
        System.out.println("       " + slot.report());

        SnapshotSlot fresh = new SnapshotSlot();
        Snapshot d = new Snapshot();
        check("尚无发布时 readInto=false（绝不假造数据）", !fresh.readInto(d), fresh.report());

        Snapshot one = new Snapshot();
        one.step = 7L;
        one.cars = Snapshot.MAX_CARS;
        for (int k = 0; k < Snapshot.MAX_CARS; k++) {
            one.x[k] = 7f;
            one.z[k] = -7f;
        }
        fresh.publish(one);
        boolean readBack = fresh.readInto(d);
        check("发布后读回一致", readBack && d.step == 7L && d.selfConsistent(),
                "step=" + d.step + " cars=" + d.cars);
    }

    // ---- [4] 中枢节拍 ----

    private static void testHubBeat() throws Exception {
        System.out.println();
        System.out.println("[4] 中枢节拍：定步 1/60，步号对齐墙钟、不累积漂移");
        Hub hub = new Hub();
        hub.start();
        long t0 = System.nanoTime();
        Thread.sleep(1200);
        double wall = (System.nanoTime() - t0) / 1e9;
        long step = hub.step();
        long expect = Math.round(wall * 60.0);
        check("1.2s 后步号 ≈ 墙钟步数", Math.abs(step - expect) <= 3,
                "step=" + step + " expect=" + expect);
        check("无崩溃", hub.crash() == null, String.valueOf(hub.crash()));
        check("dropped = 0（没追不上的时间）", hub.dropped() == 0, "dropped=" + hub.dropped());
        hub.stop();
        boolean stopped = hub.awaitStop(2000);
        long finalStep = hub.step();     // 停机后步号不再变，断言取同一瞬间的值
        check("仿真时间 = 步号 / 60", Math.abs(hub.simTimeSec() - finalStep / 60f) < 1e-4f,
                String.format(Locale.US, "t=%.4f step=%d", hub.simTimeSec(), finalStep));
        check("stop 后线程干净退出", stopped && !hub.isRunning(), hub.report());
        System.out.println("       " + hub.report());
    }

    // ---- [5] 中枢不被阻塞（三档压力一次过） ----

    private static void testHubNotBlocked() throws Exception {
        System.out.println();
        System.out.println("[5] 中枢不被阻塞：狂投命令 + 消费者整帧不取 + 慢消费者");
        Hub hub = new Hub();
        hub.start();
        Thread.sleep(200);

        // 档① 生产者狂投，物理侧完全不消费
        long s1 = hub.step();
        long t0 = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) {
            hub.submit(Command.THROTTLE, 1f, 0f, 0f);
        }
        double ms = (System.nanoTime() - t0) / 1e6;
        check("满环下投递 100 万次 < 300ms", ms < 300.0, String.format(Locale.US, "%.2fms", ms));
        check("丢弃如实记账", hub.commands().dropped() > 0, hub.commands().report());

        // 档② 消费者整帧不取：中枢步号照推进
        Thread.sleep(300);
        long s2 = hub.step();
        check("消费者整帧不取时步号照常推进", s2 > s1, "step " + s1 + " -> " + s2);

        // 档③ 慢消费者：每 50ms 才取一批
        final Hub h = hub;
        Thread slow = new Thread(new Runnable() {
            @Override
            public void run() {
                Command out = new Command();
                long end = System.nanoTime() + 400_000_000L;
                while (System.nanoTime() < end) {
                    while (h.commands().poll(out)) {
                        // 消费（模拟慢物理）
                    }
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }, "slow-consumer");
        slow.setDaemon(true);
        slow.start();
        long s3 = hub.step();
        Thread.sleep(450);
        long s4 = hub.step();
        check("慢消费者期间中枢仍在定步推进", s4 - s3 >= 20, "推进 " + (s4 - s3) + " 步");
        slow.join(2000);
        check("慢消费者未影响中枢节拍（dropped = 0）", hub.dropped() == 0, "dropped=" + hub.dropped());
        check("无崩溃", hub.crash() == null, String.valueOf(hub.crash()));
        hub.stop();
        hub.awaitStop(2000);
        System.out.println("       " + hub.report());
        System.out.println("       " + hub.commands().report());
    }

    // ---- [6] 暂停 / 恢复 / 收尾 ----

    private static void testPauseAndStop() throws Exception {
        System.out.println();
        System.out.println("[6] 暂停 / 恢复 / 收尾");
        Hub hub = new Hub();
        hub.start();
        Thread.sleep(200);
        hub.setPaused(true);
        Thread.sleep(120);
        long p1 = hub.step();
        Thread.sleep(300);
        long p2 = hub.step();
        check("暂停期间步号冻结（物理自然停转）", Math.abs(p2 - p1) <= 1, "step " + p1 + " -> " + p2);
        check("暂停时线程仍在位（不靠停线程实现暂停）", hub.isRunning(), hub.report());

        hub.setPaused(false);
        Thread.sleep(300);
        long p3 = hub.step();
        check("恢复后继续推进且不暴走补帧", p3 > p2 + 10 && p3 - p2 < 40, "step " + p2 + " -> " + p3);

        hub.stop();
        check("第一次 stop：干净退出", hub.awaitStop(2000) && !hub.isRunning(), hub.report());
        hub.stop();
        check("重复 stop 幂等（不抛）", !hub.isRunning(), hub.report());
        check("全程无崩溃", hub.crash() == null, String.valueOf(hub.crash()));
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
