package coft.tools;

import coft.content.ContentShell;
import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.GroundHeight;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.SaveBlob;

/**
 * M5 内容壳自检：命令入口（AIM/FIRE/RELOAD/DRIVE/BRAKE）、车列表、状态面板、事件流。
 *
 * 全部离线可跑，不碰 MC。范式沿用 T6FireSelfTest：worker + pump 按步号推进。
 */
public final class M5ContentSelfTest {

    private static final String SHOOTER = "# 主战\n"
            + "name = MBT\n"
            + "mass = 30400\npower = 500\nmaxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\n"
            + "trackForce = 185000\nbrakeForce = 120000\nspringK = 310000\ndamperC = 42000\n"
            + "travelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\ncomHeight = 0.92\n"
            + "turretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\nmuzzleSpeed = 792\n"
            + "shellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\nnormalGainDeg = 5\n"
            + "ammo.0.kind = KE_FULL\nammo.0.speed = 792\nammo.0.mass = 6.8\nammo.0.caliber = 75\n"
            + "ammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "ammo.1.kind = HEAT\nammo.1.speed = 620\nammo.1.mass = 7.4\nammo.1.caliber = 75\n"
            + "ammo.1.reloadSec = 0.8\nammo.1.count = 30\n";

    private static final String TARGET = "# 高靶\n"
            + "name = Target\n"
            + "mass = 30400\npower = 500\nmaxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\n"
            + "trackForce = 185000\nbrakeForce = 120000\nspringK = 310000\ndamperC = 42000\n"
            + "travelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\ncomHeight = 0.92\n"
            + "turretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\nmuzzleSpeed = 792\n"
            + "shellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\nnormalGainDeg = 5\n"
            + "ammo.0.kind = KE_FULL\nammo.0.speed = 792\nammo.0.mass = 6.8\nammo.0.caliber = 75\n"
            + "ammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "hullL = 6.5\nhullW = 3.0\nhullH = 3.0\n"
            + "armor.0.zone = FRONT\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = -3.25\n"
            + "armor.0.hw = 6\narmor.0.hh = 3\narmor.0.hd = 0.5\narmor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) {
        check("rig 文本解析车名", rigNames());
        check("越界车号一律拒绝投递", outOfRangeRejected());
        check("命令入口接线：AIM/FIRE/RELOAD 不被 unwired 计数", entryConsumed());
        check("入口开火链路命中 + 事件流", fireViaEntry());
        check("reload 换弹种改变火力行为", reloadChangesBehavior());
        check("面板刷新与确定性", panelDeterministic());
        check("存档/恢复走内容壳后现场一致", saveRestoreThroughShell());
        summary();
    }

    // ---- 用例 ----

    private static boolean rigNames() {
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        if (!"MBT".equals(rigs[0].name) || !"Target".equals(rigs[1].name)) {
            return false;
        }
        RigSpec anon = RigParser.parse("mass = 10000\n");
        return anon.name == null;
    }

    private static boolean outOfRangeRejected() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        boolean ok = true;
        ok &= !shell.aim(9, 0f, 0f);
        ok &= !shell.fire(-1, 0f, 0f);
        ok &= !shell.reload(2, 0);
        ok &= !shell.drive(9, 0.5f, 0f);
        ok &= !shell.brake(9, 1f);
        ok &= shell.aim(0, 0f, 0f);
        ok &= shell.fire(1, 0f, 0f);
        ok &= shell.reload(0, 1);
        ok &= shell.drive(0, 0.3f, 0.1f);
        ok &= shell.brake(1, 0.5f);
        w.stop();
        return ok;
    }

    private static boolean entryConsumed() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        long before = w.commandsUnwired();
        shell.aim(0, 12f, 5f);
        shell.fire(0, 12f, 5f);
        shell.reload(0, 1);
        pump(w, 30);
        boolean consumed = w.commandsUnwired() == before;
        w.stop();
        return consumed;
    }

    private static boolean fireViaEntry() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        w.body(1).x = 0f;
        w.body(1).z = 25f;
        pump(w, 39);
        shell.fire(0, 0f, 0f);
        // 事件只在命中当步保留；逐步推进并在命中步抓取，不能 90 步后才读。
        String eventText = "";
        for (int i = 0; i < 90; i++) {
            pump(w, w.step() + 1);
            shell.refresh();
            if (shell.snapshot().events > 0) {
                eventText = shell.eventsText();
                break;
            }
        }
        pump(w, 90);
        boolean ok = w.firedShots() == 1 && w.shellImpacts() == 1 && w.hitsSubmitted() == 1
                && w.craterVersion() >= 1;
        ok &= eventText.contains("PENETRATED");
        w.stop();
        return ok;
    }

    private static boolean reloadChangesBehavior() {
        long ke = runWithAmmo(0);
        long heat = runWithAmmo(1);
        return ke != heat;
    }

    private static long runWithAmmo(int ammoIdx) {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        w.body(1).x = 0f;
        w.body(1).z = 25f;
        pump(w, 39);
        shell.reload(0, ammoIdx);
        pump(w, 2);
        shell.fire(0, 0f, 0f);
        pump(w, 90);
        long d = w.fireDigest();
        w.stop();
        return d;
    }

    private static boolean panelDeterministic() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        w.body(1).x = 0f;
        w.body(1).z = 25f;
        pump(w, 39);
        shell.fire(0, 0f, 0f);
        String e1 = "";
        for (int i = 0; i < 90; i++) {
            pump(w, w.step() + 1);
            shell.refresh();
            if (shell.snapshot().events > 0) { e1 = shell.eventsText(); break; }
        }
        pump(w, 90);
        shell.refresh();
        String p1 = shell.panel();
        boolean ok = shell.snapshot().step > 0 && shell.snapshot().cars == 2;
        ok &= p1.contains("[0]") && p1.contains("MBT") && p1.contains("Target");
        ok &= p1.contains("step=") && p1.contains("craterV=");
        ok &= e1.contains("PENETRATED");
        // 同输入重跑一次，面板逐位一致
        String p2 = rerunPanel();
        ok &= p1.equals(p2);
        w.stop();
        return ok;
    }

    private static String rerunPanel() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        w.body(1).x = 0f;
        w.body(1).z = 25f;
        pump(w, 39);
        shell.fire(0, 0f, 0f);
        pump(w, 90);
        shell.refresh();
        String p = shell.panel();
        w.stop();
        return p;
    }

    private static boolean saveRestoreThroughShell() {
        Hub hub = new Hub();
        RigSpec[] rigs = new RigSpec[]{RigParser.parse(SHOOTER), RigParser.parse(TARGET)};
        PhysicsWorker w = new PhysicsWorker(hub, rigs, GroundHeight.FLAT);
        ContentShell shell = new ContentShell(hub, rigs);
        w.body(1).x = 0f;
        w.body(1).z = 25f;
        pump(w, 39);
        shell.fire(0, 0f, 0f);
        pump(w, 90);
        long digestA = w.digest();
        long craterA = w.craterVersion();
        byte[] blob = w.exportSave();
        Hub hub2 = new Hub();
        PhysicsWorker w2 = new PhysicsWorker(hub2, rigs, GroundHeight.FLAT);
        w2.restoreSave(blob);
        boolean ok = w2.digest() == digestA && w2.craterVersion() == craterA;
        ContentShell shell2 = new ContentShell(hub2, rigs);
        ok &= shell2.refresh();
        ok &= shell2.panel().contains("craterV=" + craterA);
        w.stop();
        w2.stop();
        return ok;
    }

    // ---- 基础设施 ----

    private static void pump(PhysicsWorker w, long target) {
        int stuck = 0;
        while (w.step() < target) {
            if (w.pumpTo(target) == 0L && ++stuck > 3) {
                throw new IllegalStateException("stuck at " + w.step());
            }
        }
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            pass++;
            System.out.println("  [PASS] " + name);
        } else {
            fail++;
            System.out.println("  [FAIL] " + name);
        }
    }

    private static void summary() {
        System.out.println();
        System.out.println("=== M5 内容壳自检：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail != 0) {
            throw new AssertionError("M5 内容壳自检失败 " + fail + " 项");
        }
        System.out.println("M5 内容壳自检全部通过。");
    }
}
