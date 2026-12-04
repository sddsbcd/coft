package coft.tools;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.GroundHeight;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/** 对照实验：共享/独立 RigSpec × 有无前置 A 段，看 B 终局 craterV。 */
public final class T6CraterProbe3 {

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

    private static void fireAt(Hub hub, long tick, int car) {
        hub.commands().push(tick, Command.FIRE, car, 0f, 0f);
    }

    /** 跑 B 场景；share=true 时复用传入的 rig，否则重新 parse。beforeA=true 先跑 A 段（同 rig 池）。 */
    private static long runB(RigSpec baseRig, RigSpec targetRig, boolean share, boolean beforeA) {
        if (beforeA) {
            Hub ha = new Hub();
            RigSpec ab = RigParser.parse(BASE_RIG);
            RigSpec at = RigParser.parse(TARGET_RIG);
            PhysicsWorker a = new PhysicsWorker(ha, rigs4(ab, at), GroundHeight.FLAT);
            putAt(a, 4, 0f, 400f);
            for (int car = 0; car < 4; car++) {
                putAt(a, car, car * 1.5f, 0f);
            }
            pump(a, 29);
            for (int car = 0; car < 4; car++) {
                fireAt(ha, 30, car);
            }
            pump(a, 200);
        }
        RigSpec bb = share ? baseRig : RigParser.parse(BASE_RIG);
        RigSpec tt = share ? targetRig : RigParser.parse(TARGET_RIG);
        Hub hb = new Hub();
        PhysicsWorker b = new PhysicsWorker(hb, rigs4(bb, tt), GroundHeight.FLAT);
        putAt(b, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(b, car, car * 1.5f, 0f);
        }
        pump(b, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(hb, 30, car);
        }
        pump(b, 60);
        boolean ok = b.recoverTo(200);
        return ok ? b.craterVersion() : -1L;
    }

    public static void main(String[] args) {
        System.out.println("share=false beforeA=false -> " + runB(null, null, false, false));
        System.out.println("share=false beforeA=true  -> " + runB(null, null, false, true));
        RigSpec b1 = RigParser.parse(BASE_RIG);
        RigSpec t1 = RigParser.parse(TARGET_RIG);
        System.out.println("share=true  beforeA=false -> " + runB(b1, t1, true, false));
        RigSpec b2 = RigParser.parse(BASE_RIG);
        RigSpec t2 = RigParser.parse(TARGET_RIG);
        System.out.println("share=true  beforeA=true  -> " + runB(b2, t2, true, true));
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
