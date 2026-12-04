package coft.tools;

import java.lang.reflect.Field;
import java.util.List;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.GroundHeight;
import coft.sim.HitQueue;
import coft.sim.RigParser;
import coft.sim.RigSpec;

/** 共享 RigSpec + A 在前：看 B 恢复后板 0 坑场与队列。 */
public final class T6CraterProbe4 {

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

    private static Object rf(Object o, String name) throws Exception {
        Field f = findField(o.getClass(), name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static Field findField(Class<?> c, String name) throws NoSuchFieldException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                // 继续向上
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void dumpPlate(RigSpec rig, int p, String tag) throws Exception {
        Object[] craters = (Object[]) rf(rig, "craters");
        Object cf = craters[p];
        if (cf == null) {
            System.out.println("  " + tag + " plate" + p + " null");
            return;
        }
        int cc = (Integer) cf.getClass().getMethod("cellCount").invoke(cf);
        long dg = (Long) cf.getClass().getMethod("digest").invoke(cf);
        System.out.println("  " + tag + " plate" + p + " cells=" + cc + " digest=" + dg);
    }

    public static void main(String[] args) throws Exception {
        RigSpec baseRig = RigParser.parse(BASE_RIG);
        RigSpec targetRig = RigParser.parse(TARGET_RIG);

        // A 段：共享 targetRig，直跑 200
        Hub ha = new Hub();
        PhysicsWorker a = new PhysicsWorker(ha, rigs4(baseRig, targetRig), GroundHeight.FLAT);
        putAt(a, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(a, car, car * 1.5f, 0f);
        }
        pump(a, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(ha, 30, car);
        }
        pump(a, 200);
        System.out.println("A 终局 craterV=" + a.craterVersion());
        dumpPlate(targetRig, 0, "A 后 target");

        // B 段：同一 rig 对象
        Hub hb = new Hub();
        PhysicsWorker b = new PhysicsWorker(hb, rigs4(baseRig, targetRig), GroundHeight.FLAT);
        dumpPlate(targetRig, 0, "B@0");
        putAt(b, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(b, car, car * 1.5f, 0f);
        }
        pump(b, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(hb, 30, car);
        }
        pump(b, 60);
        System.out.println("B@60 craterV=" + b.craterVersion() + " ck=" + b.checkpointStep());
        dumpPlate(targetRig, 0, "B@60");

        HitQueue hits = (HitQueue) rf(b, "hits");
        System.out.println("B@60 pending=" + hits.pending() + " trace=" + hits.trace());

        boolean ok = b.recoverTo(200);
        System.out.println("recoverTo(200)=" + ok + " replayed=" + b.replayedSteps());
        System.out.println("after replay V=" + b.craterVersion() + " pending=" + hits.pending());
        dumpPlate(targetRig, 0, "B 恢复后");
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
