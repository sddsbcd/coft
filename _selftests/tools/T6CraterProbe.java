package coft.tools;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.GroundHeight;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/** [5] 坑版本时间线探针：找 A/B craterV 差 1 的帧。 */
public final class T6CraterProbe {

    private static final String BASE_RIG =
            "hullL = 6.5\nhullW = 3.0\nhullH = 3.0\nmass = 30400\npower = 500\n"
            + "maxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\ntrackForce = 185000\nbrakeForce = 120000\n"
            + "springK = 310000\ndamperC = 42000\ntravelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 792\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 792\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n";

    private static final String TARGET_RIG =
            "hullL = 6.5\nhullW = 13\nhullH = 1.8\nmass = 30400\npower = 500\n"
            + "maxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\ntrackForce = 185000\nbrakeForce = 120000\n"
            + "springK = 310000\ndamperC = 42000\ntravelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 792\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 792\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "armor.0.zone = FRONT\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = -3.25\n"
            + "armor.0.hw = 6\narmor.0.hh = 3\narmor.0.hd = 0.5\narmor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    private static RigSpec[] rigs4(RigSpec base, RigSpec target) {
        return new RigSpec[] { base, base, base, base, target };
    }

    private static void putAt(PhysicsWorker w, int car, float x, float z) {
        w.body(car).x = x;
        w.body(car).z = z;
    }

    private static void fireAt(Hub hub, long tick, int car, float azRad, float elRad) {
        hub.commands().push(tick, Command.FIRE, car, azRad, elRad);
    }

    public static void main(String[] args) {
        RigSpec targetRig = RigParser.parse(TARGET_RIG);
        RigSpec baseRig = RigParser.parse(BASE_RIG);

        Hub ha = new Hub();
        PhysicsWorker a = new PhysicsWorker(ha, rigs4(baseRig, targetRig), GroundHeight.FLAT);
        putAt(a, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(a, car, car * 1.5f, 0f);
        }
        pump(a, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(ha, 30, car, 0f, 0f);
        }
        System.out.println("--- A 直跑 ---");
        long lastA = -1;
        for (long s = 30; s <= 200; s++) {
            pump(a, s);
            long cv = a.craterVersion();
            if (cv != lastA) {
                System.out.println("  step=" + s + " craterV=" + cv);
                lastA = cv;
            }
        }
        System.out.println("A 终局 craterV=" + a.craterVersion());

        Hub hb = new Hub();
        PhysicsWorker b = new PhysicsWorker(hb, rigs4(baseRig, targetRig), GroundHeight.FLAT);
        putAt(b, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(b, car, car * 1.5f, 0f);
        }
        pump(b, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(hb, 30, car, 0f, 0f);
        }
        System.out.println("--- B 到 60 ---");
        for (long s = 30; s <= 60; s++) {
            pump(b, s);
            long cv = b.craterVersion();
            if (s % 5 == 0 || cv != 0) {
                System.out.println("  step=" + s + " craterV=" + cv + " ck=" + b.checkpointStep());
            }
        }
        System.out.println("B@60 craterV=" + b.craterVersion() + " ck=" + b.checkpointStep());
        boolean ok = b.recoverTo(200);
        System.out.println("recoverTo(200)=" + ok);
        System.out.println("--- B 重放 ---");
        long lastB = -1;
        for (long s = 61; s <= 200; s++) {
            pump(b, s);
            long cv = b.craterVersion();
            if (cv != lastB) {
                System.out.println("  step=" + s + " craterV=" + cv);
                lastB = cv;
            }
        }
        System.out.println("B 终局 craterV=" + b.craterVersion());
    }

    private static void pump(PhysicsWorker w, long target) {
        int stuck = 0;
        while (w.step() < target) {
            if (w.pumpTo(target) == 0L && ++stuck > 3) {
                throw new IllegalStateException("pump 卡在 step=" + w.step() + " target=" + target);
            }
        }
    }
}
