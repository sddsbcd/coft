package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.loop.Snapshot;
import coft.sim.AmmoSpec;
import coft.sim.DamageModel;
import coft.sim.GroundHeight;
import coft.sim.HitQueue;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/**
 * T6 火力链路自检：命令→击发→外弹道→命中→清算→摘要→回滚。
 *
 * 这里验的不是"弹道公式对不对"（那是 M3FireSelfTest 的活），而是**整条链路
 * 在物理线程里接起来之后：**
 *   ① 命令按步号消费、方向取击发时实际指向（伺服还在转就开火 = 打偏，不是幻觉命中）；
 *   ② 命中帧出首板事件、车内账交给队列分帧落（快照 HUD 能读到）；
 *   ③ 全程逐位确定：同输入两份跑完全一致，摘要对火力敏感；
 *   ④ 回滚（recoverTo）跨在飞弹、跨命中清算窗口、跨损伤账都能复原到逐位一致——
 *      ——这是 T6 新增的坑场/坑账/队列快照恢复的验收门槛。
 *
 * 弹种用一个快装填（0.5s = 30 步）的 KE_FULL，方便在同一窗口里打出多发。
 */
public final class T6FireSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    private static final String BASE_RIG =
            "# 中坦物理（快装填用于火力链路自检）\n"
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
            + "normalGainDeg = 5\n"
            + "ammo.0.kind = KE_FULL\n"
            + "ammo.0.speed = 792\n"
            + "ammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\n"
            + "ammo.0.reloadSec = 0.5\n"
            + "ammo.0.count = 60\n";

    /** 近距离自检目标：加高车体（1.14m 炮口高对 1.8m 车高会从顶上飞过去），正面复合板吃清算。 */
    private static final String TALL_RIG =
            "hullL = 6.5\n"
            + "hullW = 3.0\n"
            + "hullH = 3.0\n"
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
            + "normalGainDeg = 5\n"
            + "ammo.0.kind = KE_FULL\n"
            + "ammo.0.speed = 792\n"
            + "ammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\n"
            + "ammo.0.reloadSec = 0.5\n"
            + "ammo.0.count = 60\n"
            + "armor.0.zone = FRONT\n"
            + "armor.0.x = 0\n"
            + "armor.0.y = 0\n"
            + "armor.0.z = -3.25\n"
            + "armor.0.hw = 6\n"
            + "armor.0.hh = 3\n"
            + "armor.0.hd = 0.5\n"
            + "armor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\n"
            + "armor.0.facingDeg = 0\n"
            + "armor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    /** 自检用宽体目标：车体盒横向覆盖 0~6m 的射击道，正面一块大复合板吃清算。 */
    private static final String TARGET_RIG =
            "hullL = 6.5\n"
            + "hullW = 13\n"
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
            + "elevMin = -8\n"
            + "elevMax = 20\n"
            + "elevRate = 10\n"
            + "muzzleSpeed = 792\n"
            + "shellMass = 6.8\n"
            + "caliber = 75\n"
            + "shellDragCd = 0.30\n"
            + "penCoeff = 1.0\n"
            + "normalGainDeg = 5\n"
            + "ammo.0.kind = KE_FULL\n"
            + "ammo.0.speed = 792\n"
            + "ammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\n"
            + "ammo.0.reloadSec = 0.5\n"
            + "ammo.0.count = 60\n"
            + "armor.0.zone = FRONT\n"
            + "armor.0.x = 0\n"
            + "armor.0.y = 0\n"
            + "armor.0.z = -3.25\n"
            + "armor.0.hw = 6\n"
            + "armor.0.hh = 3\n"
            + "armor.0.hd = 0.5\n"
            + "armor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\n"
            + "armor.0.facingDeg = 0\n"
            + "armor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    private static final float V_MUZZLE = 792f;

    public static void main(String[] args) {
        testDirectHitChain();
        testDirectionIsActual();
        testDeterminismAndFireDigest();
        testRollbackAcrossFlyingShell();
        testRollbackAcrossPendingHits();
        testHitQueueSnapshotRestore();
        summary();
    }

    // ---- 工具 ----

    private static void fireAt(Hub hub, long tick, int car, float azRad, float elRad) {
        hub.commands().push(tick, Command.FIRE, car, azRad, elRad);
    }

    private static void aimAt(Hub hub, long tick, int car, float azRad, float elRad) {
        hub.commands().push(tick, Command.AIM, car, azRad, elRad);
    }

    private static PhysicsWorker worker(Hub hub, String rigText, int carCount) {
        if (carCount <= 0 || carCount > Snapshot.MAX_CARS) {
            throw new IllegalArgumentException("车数需在 1.." + Snapshot.MAX_CARS + "，实际 " + carCount);
        }
        RigSpec[] rs = new RigSpec[carCount];
        for (int i = 0; i < carCount; i++) {
            rs[i] = RigParser.parse(rigText);
        }
        // 火力链路自检要求 25m/400m 的确定性：注入平地，杜绝"车停在山腰、弹从地下出膛"。
        return new PhysicsWorker(hub, rs, GroundHeight.FLAT);
    }

    private static void putAt(PhysicsWorker w, int car, float x, float z) {
        w.body(car).x = x;
        w.body(car).z = z;
    }

    /** 一炮手 + 一高车目标（近距链路用）。 */
    private static PhysicsWorker tallPair(Hub hub) {
        RigSpec base = RigParser.parse(BASE_RIG);
        RigSpec tall = RigParser.parse(TALL_RIG);
        return new PhysicsWorker(hub, new RigSpec[]{base, tall}, GroundHeight.FLAT);
    }

    private static String summaryLine(PhysicsWorker w) {
        return "digest=" + Long.toHexString(w.digest())
                + " fire=" + Long.toHexString(w.fireDigest())
                + " shots=" + w.firedShots()
                + " impacts=" + w.shellImpacts()
                + " sub=" + w.hitsSubmitted()
                + " exp=" + w.shellsExpired()
                + " blocked=" + w.fireBlockedNoSlot()
                + " kills=" + w.kills()
                + " craterV=" + w.craterVersion()
                + " eraV=" + w.eraVersion();
    }

    private static boolean sameState(PhysicsWorker a, PhysicsWorker b) {
        return a.digest() == b.digest()
                && a.fireDigest() == b.fireDigest()
                && a.firedShots() == b.firedShots()
                && a.shellImpacts() == b.shellImpacts()
                && a.hitsSubmitted() == b.hitsSubmitted()
                && a.shellsExpired() == b.shellsExpired()
                && a.fireBlockedNoSlot() == b.fireBlockedNoSlot()
                && a.kills() == b.kills()
                && a.craterVersion() == b.craterVersion()
                && a.eraVersion() == b.eraVersion();
    }

    // ---- [1] 直瞄命中链路 ----

    private static void testDirectHitChain() {
        System.out.println("\n[1] 直瞄命中：命令→击发→飞行→命中→首板事件→清算入账");

        Hub hub = new Hub();
        PhysicsWorker w = tallPair(hub);
        putAt(w, 1, 0f, 25f);              // 目标 25m 正前方
        pump(w, 39);
        fireAt(hub, 40, 0, 0f, 0f);        // 命令在 40 步被消费
        // 命中帧事件：在 41~55 步之间逐帧找（25m 平射约 1.5 步命中）
        int foundKind = 0;
        int foundCar = -1;
        Snapshot s = new Snapshot();
        for (long t = 41; t <= 55 && foundKind == 0; t++) {
            w.pumpTo(t);
            if (w.readSnapshot(s) && s.events > 0) {
                foundKind = s.eventKind[0];
                foundCar = s.eventCar[0];
            }
        }
        pump(w, 90);

        check("一次击发", w.firedShots() == 1, "shots=" + w.firedShots());
        check("一发命中车体", w.shellImpacts() == 1, "impacts=" + w.shellImpacts());
        check("一发入清算队列", w.hitsSubmitted() == 1, "sub=" + w.hitsSubmitted());
        check("无空膛/无阻塞", w.fireBlockedNoSlot() == 0, "blocked=" + w.fireBlockedNoSlot());
        check("无超程弹", w.shellsExpired() == 0, "exp=" + w.shellsExpired());
        check("命中帧出首板事件", foundKind != 0,
                "kind=" + foundKind);
        check("事件落在目标车(1)", foundCar == 1, "car=" + foundCar);
        check("事件是击穿/阻挡/跳弹三选一",
                foundKind == Snapshot.EV_PENETRATED || foundKind == Snapshot.EV_BLOCKED
                        || foundKind == Snapshot.EV_RICOCHET,
                "kind=" + foundKind);
        check("清算入账", w.hitsSubmitted() == 1, "sub=" + w.hitsSubmitted());
        check("车体摘要可见（digest 不是零摘要）", w.digest() != 0L, "digest=0");
        check("火力摘要可见", w.fireDigest() != 0L, "fireDigest=0");
    }

    // ---- [2] 方向取实际指向 ----

    private static void testDirectionIsActual() {
        System.out.println("\n[2] 方向=击发时实际指向：伺服还在转就开火 = 打偏");

        Hub hub = new Hub();
        PhysicsWorker w = worker(hub, BASE_RIG, 2);  // 窄车目标：半宽 1.5m，击发时偏 >2m 必脱靶
        putAt(w, 1, 0f, 25f);
        pump(w, 9);
        float az = (float) Math.toRadians(17.2f);
        aimAt(hub, 10, 0, az, 0f);          // Command 契约为弧度；期望方位 17.2°，伺服 24°/s
        pump(w, 39);
        fireAt(hub, 40, 0, az, 0f);         // 30 步（0.5s）后击发 → 炮塔还没转到
        // 击发瞬间快照必须在继续推进前读（pumpTo 不能回退）
        Snapshot s = new Snapshot();
        pump(w, 41);
        w.readSnapshot(s);
        check("击发瞬间炮塔确实没转到位（远小于命令 17.2°）",
                s.turretYaw[0] < 16f, "turretYaw=" + s.turretYaw[0]);
        pump(w, 90);

        check("仍击发成功", w.firedShots() == 1, "shots=" + w.firedShots());
        check("方向没到 17.2° 就开火 → 脱靶", w.shellImpacts() == 0, "impacts=" + w.shellImpacts());
        check("脱靶弹最后超程收尸", w.shellsExpired() == 1, "exp=" + w.shellsExpired());

        pump(w, 140);
        w.readSnapshot(s);
        check("继续转 → 最终收敛到 17.2°",
                Math.abs(s.turretYaw[0] - 17.2f) < 1.5f, "turretYaw=" + s.turretYaw[0]);
    }

    // ---- [3] 确定性与摘要敏感 ----

    private static void testDeterminismAndFireDigest() {
        System.out.println("\n[3] 逐位确定 + 火力摘要敏感");

        Hub ha = new Hub();
        PhysicsWorker a = tallPair(ha);
        putAt(a, 1, 0f, 25f);
        pump(a, 39);
        fireAt(ha, 40, 0, 0f, 0f);
        pump(a, 150);

        Hub hb = new Hub();
        PhysicsWorker b = tallPair(hb);
        putAt(b, 1, 0f, 25f);
        pump(b, 39);
        fireAt(hb, 40, 0, 0f, 0f);
        pump(b, 150);

        Hub hc = new Hub();
        PhysicsWorker c = tallPair(hc);
        putAt(c, 1, 0f, 25f);
        pump(c, 150);                     // 不开火对照

        check("同输入两份逐位一致（摘要/计数器/坑/时代全同）", sameState(a, b),
                "\n  A: " + summaryLine(a) + "\n  B: " + summaryLine(b));
        check("火力开/关 → 火力摘要不同", a.fireDigest() != c.fireDigest(),
                "同 fireDigest？");
        check("火力开/关 → 总摘要不同", a.digest() != c.digest(), "同 digest？");
        check("不开火对照：确实没开火", c.firedShots() == 0 && c.shellImpacts() == 0,
                "C shots=" + c.firedShots() + " impacts=" + c.shellImpacts());
        check("开火侧有命中且有清算", a.shellImpacts() == 1 && a.hitsSubmitted() == 1,
                "A impacts=" + a.shellImpacts() + " sub=" + a.hitsSubmitted());
    }

    // ---- [4] 回滚跨在飞弹 ----

    private static void testRollbackAcrossFlyingShell() {
        System.out.println("\n[4] 回滚跨在飞弹：recoverTo 时弹还在天上，复原后照常命中");

        Hub ha = new Hub();
        PhysicsWorker a = worker(ha, BASE_RIG, 2);
        putAt(a, 1, 0f, 400f);
        pump(a, 164);
        fireAt(ha, 165, 0, 0f, 0f);        // 400m 飞行 ~30 步 → 命中 ~196
        pump(a, 200);

        Hub hb = new Hub();
        PhysicsWorker b = worker(hb, BASE_RIG, 2);
        putAt(b, 1, 0f, 400f);
        pump(b, 164);
        fireAt(hb, 165, 0, 0f, 0f);
        pump(b, 200);                     // ck=180：此刻弹在飞（180 < 命中 ~196）
        check("回滚前检查点在弹道上（180 < 196）", b.checkpointStep() == 180L,
                "ck=" + b.checkpointStep());
        boolean ok = b.recoverTo(200);
        check("回滚成功", ok, "recoverTo=false");
        check("只重放 181..200", b.replayedSteps() == 20L, "replay=" + b.replayedSteps());
        check("回滚计数 +1", b.recoveries() == 1L, "recoveries=" + b.recoveries());
        check("直跑 vs 回滚：逐位一致（含命中与清算）", sameState(a, b),
                "\n  A: " + summaryLine(a) + "\n  B: " + summaryLine(b));
        check("回滚侧命中确实发生（弹没丢）",
                b.shellImpacts() == 1 && b.hitsSubmitted() == 1,
                "B impacts=" + b.shellImpacts() + " sub=" + b.hitsSubmitted());
    }

    // ---- [5] 回滚跨命中清算窗口 ----

    private static void testRollbackAcrossPendingHits() {
        System.out.println("\n[5] 回滚跨命中清算窗口：检查点时刻票未结完（坑场/队列快照复原）");

        RigSpec targetRigA = RigParser.parse(TARGET_RIG);
        RigSpec baseRigA = RigParser.parse(BASE_RIG);

        Hub ha = new Hub();
        PhysicsWorker a = new PhysicsWorker(ha, rigs4(baseRigA, targetRigA), GroundHeight.FLAT);
        putAt(a, 4, 0f, 400f);             // 目标 400m
        for (int car = 0; car < 4; car++) {
            putAt(a, car, car * 1.5f, 0f);   // 四车横排 0/1.5/3/4.5m
        }
        pump(a, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(ha, 30, car, 0f, 0f);   // 400m 飞行 30.0 步 → 命中恰在 60 步
        }
        pump(a, 200);

        RigSpec targetRigB = RigParser.parse(TARGET_RIG);
        RigSpec baseRigB = RigParser.parse(BASE_RIG);

        Hub hb = new Hub();
        PhysicsWorker b = new PhysicsWorker(hb, rigs4(baseRigB, targetRigB), GroundHeight.FLAT);
        putAt(b, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(b, car, car * 1.5f, 0f);
        }
        pump(b, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(hb, 30, car, 0f, 0f);
        }
        pump(b, 60);                      // 停在 ck=60：命中恰在清算窗口前沿
        check("检查点恰在清算窗口上", b.checkpointStep() == 60L, "ck=" + b.checkpointStep());
        boolean ok = b.recoverTo(200);
        check("回滚成功", ok, "recoverTo=false");
        check("重放 61..200", b.replayedSteps() == 140L, "replay=" + b.replayedSteps());
        check("直跑 vs 回滚：逐位一致", sameState(a, b),
                "\n  A: " + summaryLine(a) + "\n  B: " + summaryLine(b));
        check("四发全中全入队", a.shellImpacts() == 4 && a.hitsSubmitted() == 4,
                "A impacts=" + a.shellImpacts() + " sub=" + a.hitsSubmitted());
        check("清算窗口真实落账（车内后效 MJ > 0）", a.energyAbsorbedMJ() > 0.5f,
                "absorbed=" + a.energyAbsorbedMJ());
        check("损伤记忆在场（坑场确实参与了清算）", a.craterVersion() >= 1,
                "craterV=" + a.craterVersion());
    }

    private static RigSpec[] rigs4(RigSpec base, RigSpec target) {
        return new RigSpec[]{base, base, base, base, target};
    }

    // ---- [6] HitQueue 快照/恢复逐位 ----

    private static void testHitQueueSnapshotRestore() {
        System.out.println("\n[6] 命中队列快照/恢复：票在途截断 → 复原 → 终局逐位一致");

        RigSpec rig = RigParser.parse(BASE_RIG);
        rig.defaultArmor();

        // A：一口气跑完
        DamageModel dmA = new DamageModel(rig);
        HitQueue qA = new HitQueue();
        AmmoSpec ammo = rig.defaultAmmo();
        qA.submit("car0", dmA, ammo, V_MUZZLE, 0f, 1.5f, 0f, 0f, -1f, 0f, 0L);  // 打车顶向下：穿顶甲→车内账→穿底甲
        long stepA = 0L;
        while (!qA.idle() && stepA < 5000) {
            qA.pump(stepA++, 4);
        }

        // B：中途截断 + 快照 + 复原
        DamageModel dmB = new DamageModel(rig);
        HitQueue qB = new HitQueue();
        qB.submit("car0", dmB, ammo, V_MUZZLE, 0f, 1.5f, 0f, 0f, -1f, 0f, 0L);  // 同上：顶→底穿甲
        qB.pump(0L, 1);                    // 只推 1 量子：票必然还在途
        check("截断点票未结（快照抓到在途状态）", qB.pending() > 0, "pending=" + qB.pending());
        HitQueue.QueueSnap snap = qB.snapshot();
        qB.pump(0L, 4);                    // 再推 4 帧：若恢复失败，这里的状态就丢了
        qB.restore(snap);
        long stepB = 0L;
        while (!qB.idle() && stepB < 5000) {
            qB.pump(stepB++, 4);
        }

        check("恢复后票结清", qB.idle(), "idle=false");
        check("恢复后无违规", qB.violations() == 0, "violations=" + qB.violations());
        check("在途票 → 恢复 → 终局逐位一致",
                qA.ledger().equals(qB.ledger()),
                "\n  A: " + qA.ledger() + "\n  B: " + qB.ledger());
        check("车内账逐位一致", dmA.hitsTaken() == dmB.hitsTaken(),
                "A=" + dmA.hitsTaken() + " B=" + dmB.hitsTaken());

        // 恢复后 seqGen 继续：下一票序号不撞
        qB.submit("car1", dmB, ammo, V_MUZZLE, 0f, 1.5f, 0f, 0f, -1f, 0f, 0L);  // 新票仍要在途才算 pending==1
        check("恢复后能继续入新票（seq 不撞）", qB.pending() == 1, "pending=" + qB.pending());
    }

    // ---- 汇总 ----

    /** pumpTo 单次最多推 MAX_CATCHUP 步（线程适配语义），自检要同步跑到目标步就循环泵。 */
    private static void pump(PhysicsWorker w, long target) {
        int stuck = 0;
        while (w.step() < target) {
            if (w.pumpTo(target) == 0L && ++stuck > 3) {
                throw new IllegalStateException("pump 卡在 step=" + w.step() + " target=" + target);
            }
        }
    }

    private static void check(String label, boolean cond, String detail) {
        if (cond) {
            pass++;
            System.out.println("  [PASS] " + label);
        } else {
            fail++;
            failures.add(label + " :: " + detail);
            System.out.println("  [FAIL] " + label + " :: " + detail);
        }
    }

    private static void summary() {
        System.out.println();
        System.out.println("=== T6 火力链路自检：通过 " + pass + " / 失败 " + fail + " ===");
        for (String f : failures) {
            System.out.println("  失败项：" + f);
        }
        if (fail == 0) {
            System.out.println("T6 火力链路自检全部通过。");
        } else {
            System.exit(1);
        }
    }
}
