package coft.tools;

import coft.loop.Hub;
import coft.loop.Command;
import coft.loop.PhysicsWorker;
import coft.sim.GroundHeight;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.LiveShell;

/**
 * 板阵+目标车闭环探针：目标车放回包围圈，0° 平射，看弹撞在哪、命中判定是否落账。
 *
 * 板阵布局（世界系，目标车中心 (0,6)，armor 板坐标限 ±10m）：
 *   北墙 z=8.5（车后 2.5m）  东墙 x=2.5  西墙 x=-2.5  顶板 y=3.2
 *   南墙不放——射手从南侧开炮，弹道入口必须留门。
 *
 * 目标车：hullL=2 小车，FRONT 单层板 hh=2.5（覆盖弹道高度 y≈2.42）。
 * 预期 0° 平射：弹出膛 z=3.5 → 1.5m 后撞 FRONT 板（z=5）→ 命中落账。
 */
public final class T6BoardHitProbe {

    private static final String SHOOTER_RIG =
            "hullL = 6.5\nhullW = 3\nhullH = 1.8\nmass = 30000\npower = 500\n"
            + "maxSpeedFwd = 5\nmaxSpeedRev = 2\ntrackForce = 1000\nbrakeForce = 500\n"
            + "springK = 10000\ndamperC = 1000\ntravelMax = 0.1\nfrictionStatic = 1.0\nfrictionSlide = 0.5\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 60\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 60\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "armor.0.zone = FRONT\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = -3.25\n"
            + "armor.0.hw = 6\narmor.0.hh = 3\narmor.0.hd = 0.5\narmor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    /** 目标小车：FRONT 单层 50mm，板高 2.5m（覆盖弹道高度 2.42）。 */
    private static final String CAR_RIG =
            "hullL = 3\nhullW = 2\nhullH = 3\nmass = 5000\npower = 100\n"
            + "maxSpeedFwd = 5\nmaxSpeedRev = 2\ntrackForce = 1000\nbrakeForce = 500\n"
            + "trackLength = 1.0\n"
            + "barrelFwd = 0.5\nmuzzleH = 0.5\n"
            + "springK = 10000\ndamperC = 1000\ntravelMax = 0.1\nfrictionStatic = 1.0\nfrictionSlide = 0.5\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 60\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 60\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "armor.0.zone = FRONT\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = -1\n"
            + "armor.0.hw = 1.5\narmor.0.hh = 2.5\narmor.0.hd = 0.05\narmor.0.layerCount = 1\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    /** 板阵：只放北墙/东西墙/顶板，南侧给弹道留门。 */
    private static final String BOARD_RIG =
            "hullL = 4\nhullW = 1\nhullH = 1\nmass = 1000\npower = 100\n"
            + "maxSpeedFwd = 5\nmaxSpeedRev = 2\ntrackForce = 1000\nbrakeForce = 500\n"
            + "trackLength = 1.0\n"
            + "barrelFwd = 0.5\nmuzzleH = 0.5\n"
            + "springK = 10000\ndamperC = 1000\ntravelMax = 0.1\nfrictionStatic = 1.0\nfrictionSlide = 0.5\n"
            + "comHeight = 0.5\nturretRate = 10\nelevMin = -10\nelevMax = 10\nelevRate = 5\n"
            + "muzzleSpeed = 100\nshellMass = 1\ncaliber = 10\nshellDragCd = 0.3\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 100\nammo.0.mass = 1\n"
            + "ammo.0.caliber = 10\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            // 北墙：目标后方（弹道出口），法线 z
            + "armor.0.zone = HULL_REAR\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = 8.5\n"
            + "armor.0.hw = 2.5\narmor.0.hh = 2.5\narmor.0.hd = 0.05\narmor.0.layerCount = 1\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            // 东墙：法线 x
            + "armor.1.zone = HULL_SIDE_L\narmor.1.x = 2.5\narmor.1.y = 0\narmor.1.z = 6\n"
            + "armor.1.hw = 0.05\narmor.1.hh = 2.5\narmor.1.hd = 2.5\narmor.1.layerCount = 1\n"
            + "armor.1.slopeDeg = 0\narmor.1.facingDeg = 0\narmor.1.ricochetDeg = 68\n"
            // 西墙：法线 x
            + "armor.2.zone = HULL_SIDE_R\narmor.2.x = -2.5\narmor.2.y = 0\narmor.2.z = 6\n"
            + "armor.2.hw = 0.05\narmor.2.hh = 2.5\narmor.2.hd = 2.5\narmor.2.layerCount = 1\n"
            + "armor.2.slopeDeg = 0\narmor.2.facingDeg = 0\narmor.2.ricochetDeg = 68\n"
            // 顶板：法线 y
            + "armor.3.zone = HULL_TOP\narmor.3.x = 0\narmor.3.y = 3.2\narmor.3.z = 6\n"
            + "armor.3.hw = 2.5\narmor.3.hh = 0.05\narmor.3.hd = 2.5\narmor.3.layerCount = 1\n"
            + "armor.3.slopeDeg = 0\narmor.3.facingDeg = 0\narmor.3.ricochetDeg = 68\n";

    public static void main(String[] args) throws Exception {
        Hub hub = new Hub();
        PhysicsWorker w = new PhysicsWorker(hub,
                new RigSpec[]{RigParser.parse(SHOOTER_RIG), RigParser.parse(CAR_RIG)},
                GroundHeight.FLAT);
        // 目标车放板阵中心 (0,6)
        w.body(1).x = 0f;
        w.body(1).z = 6f;

        pump(w, 9);
        hub.commands().push(10L, Command.AIM, 0, 0f, 0f);   // 0° 平射
        pump(w, 100);
        hub.commands().push(101L, Command.FIRE, 0, 0f, 0f);
        pump(w, 101);   // 击发

        LiveShell[] shells = (LiveShell[]) rf(w, "shells");
        long start = 102L;
        boolean hit = false;
        for (long t = start; t <= start + 80; t++) {
            pump(w, t);
            for (int i = 0; i < shells.length; i++) {
                LiveShell s = shells[i];
                if (s != null) {
                    if (!s.live) {
                        System.out.printf("t=%d 弹终止: 最后位置=(%.2f, %.2f, %.2f) owner=%d firedStep=%d live=%b%n",
                                t, s.x, s.y, s.z, s.owner, s.firedStep, s.live);
                        hit = true;
                    } else if (t == start || t % 10 == 0) {
                        System.out.printf("t=%d 弹在飞: (%.2f, %.2f, %.2f) owner=%d firedStep=%d%n",
                                t, s.x, s.y, s.z, s.owner, s.firedStep);
                    }
                }
            }
            if (hit) {
                break;
            }
        }
        pump(w, 160);
        System.out.printf("结算: firedShots=%d impacts=%d sub=%d exp=%d%n",
                w.firedShots(), w.shellImpacts(), w.hitsSubmitted(), w.shellsExpired());
    }

    private static void pump(PhysicsWorker w, long step) throws Exception {
        w.pumpTo(step);
    }

    private static Object rf(Object o, String name) throws Exception {
        java.lang.reflect.Field f = null;
        Class<?> c = o.getClass();
        while (c != null && f == null) {
            try {
                f = c.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        if (f == null) {
            throw new NoSuchFieldException(name);
        }
        f.setAccessible(true);
        return f.get(o);
    }
}
