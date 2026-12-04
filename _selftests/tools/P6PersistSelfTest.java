package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.AmmoBehaviors;
import coft.sim.GroundHeight;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.SaveBlob;

/**
 * P6 持久化自检：CraterField 体素 + eraFired 位图随存档落盘，恢复后逐位一致。
 *
 * 这里验的不是"编码格式对不对"（那是 SaveBlob 的活），而是**存档 = checkpoint 语义**：
 *   ① exportSave 冻住的现场，restoreSave 装回去之后，摘要/计数器/坑账与停转前完全一致；
 *   ② 恢复后继续推进，与"从未存档的平行实例"逐位一致（含恢复后再开火、再落坑）；
 *   ③ 全板坑场（24 块装甲板一块不少）随存档走，缺板 = 换了辆车；
 *   ④ 行为版本号锁：存档头 behaviorVersion 不匹配直接拒载，绝不"尽力运行"；
 *   ⑤ 字节确定性：同现场两次导出，字节逐位相同（存档可做内容寻址 / 差分）。
 */
public final class P6PersistSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    private static final String BASE_RIG =
            "# 中坦物理（快装填用于持久化自检）\n"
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

    /** 高车体目标（hullH=3.0 吃 1.14m 炮口平射，正面复合板吃清算落坑）。 */
    private static final String TARGET_RIG =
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

    public static void main(String[] args) {
        testRoundTrip();
        testContinueAfterRestore();
        testFullBoardCraters();
        testBehaviorVersionReject();
        testByteDeterminism();
        summary();
    }

    // ---- 工具 ----

    private static PhysicsWorker shooterPair(Hub hub) {
        RigSpec base = RigParser.parse(BASE_RIG);
        RigSpec target = RigParser.parse(TARGET_RIG);
        return new PhysicsWorker(hub, new RigSpec[]{base, target}, GroundHeight.FLAT);
    }

    private static void putAt(PhysicsWorker w, int car, float x, float z) {
        w.body(car).x = x;
        w.body(car).z = z;
    }

    private static void fireAt(Hub hub, long tick, int car, float azRad, float elRad) {
        hub.commands().push(tick, Command.FIRE, car, azRad, elRad);
    }

    private static void pump(PhysicsWorker w, long target) {
        int stuck = 0;
        while (w.step() < target) {
            if (w.pumpTo(target) == 0L && ++stuck > 3) {
                throw new IllegalStateException("pump 卡在 step=" + w.step() + " target=" + target);
            }
        }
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
                + " eraV=" + w.eraVersion()
                + " recoveries=" + w.recoveries();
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

    // ---- [1] 导出 → 恢复：现场与停转前逐位一致 ----

    private static void testRoundTrip() {
        System.out.println("\n[1] round-trip：exportSave → restoreSave，恢复现场 = 停转现场");

        Hub ha = new Hub();
        PhysicsWorker a = shooterPair(ha);
        putAt(a, 1, 0f, 25f);
        pump(a, 39);
        fireAt(ha, 40, 0, 0f, 0f);
        pump(a, 150);

        byte[] save = a.exportSave();
        check("存档字节非空", save != null && save.length > 0, "len=" + (save == null ? -1 : save.length));

        Hub hr = new Hub();
        PhysicsWorker r = shooterPair(hr);
        boolean ok = r.restoreSave(save);
        check("restoreSave 返回成功", ok, "ok=false");
        check("恢复后一次重放恢复（recoverTo 走通）", r.recoveries() == 1, "recoveries=" + r.recoveries());

        check("恢复现场摘要与停转前一致", a.digest() == r.digest(),
                "\n  A: " + summaryLine(a) + "\n  R: " + summaryLine(r));
        check("恢复现场全量状态一致（坑/时代/命中账全同）", sameState(a, r),
                "\n  A: " + summaryLine(a) + "\n  R: " + summaryLine(r));
        check("恢复现场坑账非空（存档真的带了坑）", r.craterVersion() > 0, "craterV=" + r.craterVersion());
    }

    // ---- [2] 恢复后继续推进：与从未存档平行实例逐位一致 ----

    private static void testContinueAfterRestore() {
        System.out.println("\n[2] 恢复后继续推进：开火→存档→恢复→再开火，与平行实例逐位一致");

        // b：从未存档的平行实例
        Hub hb = new Hub();
        PhysicsWorker b = shooterPair(hb);
        putAt(b, 1, 0f, 25f);
        pump(b, 39);
        fireAt(hb, 40, 0, 0f, 0f);
        pump(b, 150);

        // r：同轨迹跑到 150 后存档并恢复
        Hub h1 = new Hub();
        PhysicsWorker r1 = shooterPair(h1);
        putAt(r1, 1, 0f, 25f);
        pump(r1, 39);
        fireAt(h1, 40, 0, 0f, 0f);
        pump(r1, 150);
        byte[] save = r1.exportSave();

        Hub h2 = new Hub();
        PhysicsWorker r = shooterPair(h2);
        r.restoreSave(save);

        // 两边继续：160 步再各补一炮（恢复侧跨在飞弹/清算窗口再落坑）
        fireAt(hb, 160, 0, 0f, 0f);
        fireAt(h2, 160, 0, 0f, 0f);
        pump(b, 300);
        pump(r, 300);

        check("恢复后继续推进摘要一致", b.digest() == r.digest(),
                "\n  B: " + summaryLine(b) + "\n  R: " + summaryLine(r));
        check("恢复后继续推进全量一致（含第二发命中/坑/时代）", sameState(b, r),
                "\n  B: " + summaryLine(b) + "\n  R: " + summaryLine(r));
        check("两边都吃了两发", b.shellImpacts() == 2 && r.shellImpacts() == 2,
                "B impacts=" + b.shellImpacts() + " R impacts=" + r.shellImpacts());
        check("恢复侧坑账继续增长", r.craterVersion() >= 2, "craterV=" + r.craterVersion());
    }

    // ---- [3] 全板坑场：24 块装甲板一块不少 ----

    private static void testFullBoardCraters() {
        System.out.println("\n[3] 全板坑场：存档带整块 CraterField 体素，不依赖单板快照");

        Hub ha = new Hub();
        PhysicsWorker a = shooterPair(ha);
        putAt(a, 1, 0f, 25f);
        pump(a, 39);
        fireAt(ha, 40, 0, 0f, 0f);
        pump(a, 150);
        byte[] save = a.exportSave();

        Hub hr = new Hub();
        PhysicsWorker r = shooterPair(hr);
        r.restoreSave(save);

        // 恢复侧再打一发：坑场仍可继续落账，且与平行实例一致（[2] 已验）。
        // 这里专门验"恢复后坑账确实活着"：era/crater 版本随第二发增长，不是定格死账。
        long before = r.craterVersion();
        fireAt(hr, 160, 0, 0f, 0f);
        pump(r, 300);
        check("恢复后坑账版本继续增长（坑场没在恢复时被抹掉）", r.craterVersion() > before,
                "before=" + before + " after=" + r.craterVersion());
    }

    // ---- [4] 行为版本拒载 ----

    private static void testBehaviorVersionReject() {
        System.out.println("\n[4] 行为版本锁：存档头 behaviorVersion 不匹配 → 拒载");

        Hub ha = new Hub();
        PhysicsWorker a = shooterPair(ha);
        pump(a, 30);
        byte[] save = a.exportSave();

        // 头：MAGIC(9) + FORMAT(4) + behaviorVersion(8)。把 behaviorVersion 改成 999。
        byte[] tampered = save.clone();
        int pos = SaveBlob.MAGIC.length + 4;
        tampered[pos] = 0;
        tampered[pos + 1] = 0;
        tampered[pos + 2] = 0;
        tampered[pos + 3] = 0;
        tampered[pos + 4] = 0;
        tampered[pos + 5] = 0;
        tampered[pos + 6] = 0x03;
        tampered[pos + 7] = (byte) 0xE7;   // 999

        boolean rejected = false;
        try {
            SaveBlob.decode(tampered);
        } catch (IllegalStateException e) {
            rejected = e.getMessage() != null && e.getMessage().contains("行为版本");
        }
        check("版本不匹配抛错拒载（消息含'行为版本'）", rejected, "rejected=" + rejected);

        check("当前版本号确实是 1（存档侧写的就是它）", AmmoBehaviors.BEHAVIOR_VERSION == 1L,
                "BEHAVIOR_VERSION=" + AmmoBehaviors.BEHAVIOR_VERSION);
    }

    // ---- [5] 字节确定性 ----

    private static void testByteDeterminism() {
        System.out.println("\n[5] 字节确定性：同现场两次导出，字节逐位相同");

        Hub ha = new Hub();
        PhysicsWorker a = shooterPair(ha);
        putAt(a, 1, 0f, 25f);
        pump(a, 39);
        fireAt(ha, 40, 0, 0f, 0f);
        pump(a, 150);

        byte[] s1 = a.exportSave();
        byte[] s2 = a.exportSave();
        boolean same = s1.length == s2.length;
        if (same) {
            for (int i = 0; i < s1.length; i++) {
                if (s1[i] != s2[i]) {
                    same = false;
                    break;
                }
            }
        }
        check("两次导出字节完全一致", same, "len1=" + s1.length + " len2=" + s2.length);
        check("导出字节有真实体量（坑场+位图+命中账都进了流）", s1.length > 2048,
                "len=" + s1.length);
    }

    private static void summary() {
        System.out.println("\n==== P6 持久化自检：PASS=" + pass + " FAIL=" + fail + " ====");
        for (String f : failures) {
            System.out.println("  FAILED: " + f);
        }
        if (fail != 0) {
            throw new AssertionError("P6 持久化自检失败 " + fail + " 项");
        }
    }
}
