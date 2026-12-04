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

/** 反射探针：查 recoverTo 后 hits 队列与坑场的真实状态。 */
public final class T6CraterProbe2 {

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

    public static void main(String[] args) throws Exception {
        RigSpec targetRig = RigParser.parse(TARGET_RIG);
        RigSpec baseRig = RigParser.parse(BASE_RIG);

        Hub hb = new Hub();
        PhysicsWorker b = new PhysicsWorker(hb, rigs4(baseRig, targetRig), GroundHeight.FLAT);
        putAt(b, 4, 0f, 400f);
        for (int car = 0; car < 4; car++) {
            putAt(b, car, car * 1.5f, 0f);
        }
        pump(b, 29);
        for (int car = 0; car < 4; car++) {
            fireAt(hb, 30, car);
        }
        pump(b, 60);
        System.out.println("B@60 ck=" + b.checkpointStep() + " craterV=" + b.craterVersion()
                + " impacts=" + b.shellImpacts() + " sub=" + b.hitsSubmitted());

        HitQueue hits = (HitQueue) rf(b, "hits");
        System.out.println("B@60 hits.pending=" + hits.pending() + " trace=" + hits.trace());
        List<?> q = (List<?>) rf(hits, "q");
        System.out.println("B@60 q.size=" + q.size());
        for (int i = 0; i < q.size(); i++) {
            Object t = q.get(i);
            long seq = (Long) t.getClass().getMethod("seq").invoke(t);
            int quanta = (Integer) t.getClass().getMethod("quanta").invoke(t);
            System.out.println("  ticket seq=" + seq + " quanta=" + quanta);
        }

        boolean ok = b.recoverTo(200);
        System.out.println("recoverTo(200)=" + ok + " step=" + b.step() + " replayed=" + b.replayedSteps());
        System.out.println("after replay: craterV=" + b.craterVersion()
                + " impacts=" + b.shellImpacts() + " sub=" + b.hitsSubmitted()
                + " pending=" + hits.pending());
        if (hits.pending() > 0) {
            System.out.println("after replay trace=" + hits.trace());
        }

        // 坑场：target 车（rigs[4]）
        RigSpec[] rigs = (RigSpec[]) rf(b, "rigs");
        System.out.println("targetRig armorCount=" + rigs[4].armorCount);
        for (int p = 0; p < rigs[4].armorCount; p++) {
            Object cf = null;
            try {
                Object[] craters = (Object[]) rf(rigs[4], "craters");
                cf = craters[p];
            } catch (Exception e) {
                cf = rigs[4].getClass().getMethod("craterAt", int.class).invoke(rigs[4], p);
            }
            if (cf != null) {
                int cc = (Integer) cf.getClass().getMethod("cellCount").invoke(cf);
                long dg = (Long) cf.getClass().getMethod("digest").invoke(cf);
                System.out.println("  plate " + p + " cells=" + cc + " digest=" + dg);
            } else {
                System.out.println("  plate " + p + " null");
            }
        }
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
