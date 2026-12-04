package coft.tools;

import java.lang.reflect.Field;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.ArmorPenetration;
import coft.sim.GroundHeight;
import coft.sim.LiveShell;
import coft.sim.RigParser;
import coft.sim.RigSpec;
import coft.sim.TurretServo;

/**
 * 板子围坦克 · 弹道方向验证（用户提议的直观验证法）。
 *
 * 在目标车四周立 4 面捕弹墙 + 1 块顶板，真实开一炮后：
 *  1. 从在飞弹丸轨迹实测弹道方向（含俯仰）；
 *  2. 用该方向对板阵做几何射线追踪，列出会穿过的板与命中点；
 *  3. 打到落定，报真实落点落在哪块板附近。
 * 换不同命令俯仰角（0 / +5 / -3）对比穿板差异，一眼看出弹道是否随俯仰走。
 */
public final class T6BoardProbe {

    private static final String SHOOTER_RIG =
            "hullL = 6.5\nhullW = 3.0\nhullH = 3.0\nmass = 30400\npower = 500\n"
            + "maxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\ntrackForce = 185000\nbrakeForce = 120000\n"
            + "springK = 310000\ndamperC = 42000\ntravelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 60\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 60\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n";

    private static final String TARGET_RIG =
            "hullL = 6.5\nhullW = 3.0\nhullH = 3.0\nmass = 30400\npower = 500\n"
            + "maxSpeedFwd = 15.5\nmaxSpeedRev = 5.2\ntrackForce = 185000\nbrakeForce = 120000\n"
            + "springK = 310000\ndamperC = 42000\ntravelMax = 0.28\nfrictionStatic = 1.1\nfrictionSlide = 0.7\n"
            + "comHeight = 0.92\nturretRate = 24\nelevMin = -8\nelevMax = 20\nelevRate = 10\n"
            + "muzzleSpeed = 60\nshellMass = 6.8\ncaliber = 75\nshellDragCd = 0.30\npenCoeff = 1.0\n"
            + "normalGainDeg = 5\nammo.0.kind = KE_FULL\nammo.0.speed = 60\nammo.0.mass = 6.8\n"
            + "ammo.0.caliber = 75\nammo.0.reloadSec = 0.5\nammo.0.count = 60\n"
            + "armor.0.zone = FRONT\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = -3.25\n"
            + "armor.0.hw = 6\narmor.0.hh = 3\narmor.0.hd = 0.5\narmor.0.layerCount = 6\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            + "damageMemory = 1\n";

    /** 板阵：目标中心 (0,6) 四周 4 面墙 + 1 块顶板（板坐标即世界系，限 ±10m）。 */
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
            // 北墙：目标后方（弹道前进方向），法线 z
            + "armor.0.zone = HULL_REAR\narmor.0.x = 0\narmor.0.y = 0\narmor.0.z = 9.5\n"
            + "armor.0.hw = 3.5\narmor.0.hh = 2.5\narmor.0.hd = 0.05\narmor.0.layerCount = 1\n"
            + "armor.0.slopeDeg = 0\narmor.0.facingDeg = 0\narmor.0.ricochetDeg = 68\n"
            // 南墙：射手侧（目标前方），法线 z
            + "armor.1.zone = HULL_FRONT\narmor.1.x = 0\narmor.1.y = 0\narmor.1.z = 2.5\n"
            + "armor.1.hw = 3.5\narmor.1.hh = 2.5\narmor.1.hd = 0.05\narmor.1.layerCount = 1\n"
            + "armor.1.slopeDeg = 0\narmor.1.facingDeg = 0\narmor.1.ricochetDeg = 68\n"
            // 东墙：法线 x
            + "armor.2.zone = HULL_SIDE_L\narmor.2.x = 3.5\narmor.2.y = 0\narmor.2.z = 6\n"
            + "armor.2.hw = 0.05\narmor.2.hh = 2.5\narmor.2.hd = 3.5\narmor.2.layerCount = 1\n"
            + "armor.2.slopeDeg = 0\narmor.2.facingDeg = 0\narmor.2.ricochetDeg = 68\n"
            // 西墙：法线 x
            + "armor.3.zone = HULL_SIDE_R\narmor.3.x = -3.5\narmor.3.y = 0\narmor.3.z = 6\n"
            + "armor.3.hw = 0.05\narmor.3.hh = 2.5\narmor.3.hd = 3.5\narmor.3.layerCount = 1\n"
            + "armor.3.slopeDeg = 0\narmor.3.facingDeg = 0\narmor.3.ricochetDeg = 68\n"
            // 顶板：法线 y
            + "armor.4.zone = HULL_TOP\narmor.4.x = 0\narmor.4.y = 2.6\narmor.4.z = 6\n"
            + "armor.4.hw = 3.5\narmor.4.hh = 0.05\narmor.4.hd = 3.5\narmor.4.layerCount = 1\n"
            + "armor.4.slopeDeg = 0\narmor.4.facingDeg = 0\narmor.4.ricochetDeg = 68\n";

    private static final String[] PLATE_NAMES = {"北墙", "南墙", "东墙", "西墙", "顶板"};

    public static void main(String[] args) throws Exception {
        RigSpec boardRig = RigParser.parse(BOARD_RIG);
        System.out.println("板阵：目标中心 (0,6) 围板数=" + boardRig.armorCount
                + "（0北 1南 2东 3西 4顶）");

        float[] els = {0f, 5f, -3f};
        for (float el : els) {
            run(el, boardRig);
        }
    }

    private static void run(float cmdEl, RigSpec boardRig) throws Exception {
        Hub hub = new Hub();
        PhysicsWorker w = new PhysicsWorker(hub,
                new RigSpec[]{RigParser.parse(SHOOTER_RIG)},
                GroundHeight.FLAT);
        pump(w, 9);
        hub.commands().push(10L, Command.AIM, 0, 0f, (float) Math.toRadians(cmdEl)); // Command 契约为弧度
        pump(w, 100);                                            // 90 步 = 0.9s，俯仰 10°/s 够转到位
        hub.commands().push(101L, Command.FIRE, 0, 0f, (float) Math.toRadians(cmdEl)); // Command 契约为弧度
        pump(w, 105);                                            // 101 步击发，105 步弹飞入板阵（60m/s）

        Object[] guns = (Object[]) rf(w, "guns");
        TurretServo servo = (TurretServo) rf(guns[0], "servo");
        LiveShell[] shells = (LiveShell[]) rf(w, "shells");
        LiveShell s = null;
        for (int i = 0; i < shells.length; i++) {
            if (shells[i] != null && shells[i].live && shells[i].owner == 0) {
                s = shells[i];
                break;
            }
        }
        if (s == null) {
            System.out.printf("%n[命令俯仰=%+.0f°] 没抓到在飞弹（firedShots=%d shells=%d）%n",
                    cmdEl, w.firedShots(), shells.length);
            for (int i = 0; i < shells.length; i++) {
                if (shells[i] != null) {
                    System.out.printf("    [%d] owner=%d live=%b fired=%d xyz=(%.1f,%.1f,%.1f)%n",
                            i, shells[i].owner, shells[i].live, shells[i].firedStep,
                            shells[i].x, shells[i].y, shells[i].z);
                }
            }
            return;
        }

        // 实测弹道方向：当前帧 - 上一帧（含俯仰的真实世界方向）
        float dx = s.x - s.prevX;
        float dy = s.y - s.prevY;
        float dz = s.z - s.prevZ;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float ux = dx / len, uy = dy / len, uz = dz / len;
        float elReal = (float) Math.toDegrees(Math.asin(Math.max(-1f, Math.min(1f, uy))));
        float azReal = (float) Math.toDegrees(Math.atan2(ux, uz));

        System.out.printf("%n[命令俯仰=%+.0f°]%n", cmdEl);
        System.out.printf("  伺服实际俯仰=%+.2f°（击发时炮管指向）%n", servo.elevDeg);
        System.out.printf("  弹出生点=(%.2f, %.2f, %.2f)%n", s.originX, s.originY, s.originZ);
        System.out.printf("  实测弹道方向: az=%+.2f° el=%+.2f°  dir=(%.4f, %.4f, %.4f)%n",
                azReal, elReal, ux, uy, uz);

        // 板阵射线追踪：按实测方向从炮口射向板阵
        float[] ts = new float[16];
        int[] ids = new int[16];
        int n = ArmorPenetration.planLayers(boardRig, s.originX, s.originY, s.originZ,
                ux, uy, uz, ts, ids);
        if (n == 0) {
            System.out.println("  板阵射线：不穿任何板（弹道飞出包围圈）");
        } else {
            for (int i = 0; i < n; i++) {
                float px = s.originX + ux * ts[i];
                float py = s.originY + uy * ts[i];
                float pz = s.originZ + uz * ts[i];
                System.out.printf("  射线穿板[%s] @t=%.1fm → 命中点(%.2f, %.2f, %.2f)%n",
                        PLATE_NAMES[ids[i]], ts[i], px, py, pz);
            }
        }

        // 打到底，看真实落点
        pump(w, 200);
        boolean landed = false;
        for (int i = 0; i < shells.length; i++) {
            LiveShell it = shells[i];
            if (it != null && it.owner == 0 && !it.live && it.firedStep >= 101L) {
                System.out.printf("  实弹落点=(%.2f, %.2f, %.2f)%n", it.x, it.y, it.z);
                landed = true;
            }
        }
        if (!landed) {
            System.out.println("  实弹仍在飞（200 步内未落定）");
        }
        System.out.printf("  结算: firedShots=%d impacts=%d exp=%d%n",
                w.firedShots(), w.shellImpacts(), w.shellsExpired());
    }

    private static Object rf(Object o, String name) throws Exception {
        Field f = findField(o.getClass(), name);
        f.setAccessible(true);
        return f.get(o);
    }

    /** 嵌套反射：obj → field0 → field1（两层，够用）。 */
    private static Object rf(Object o, String f0, String f1) throws Exception {
        return rf(rf(o, f0), f1);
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

    private static void pump(PhysicsWorker w, long target) {
        int stuck = 0;
        while (w.step() < target) {
            if (w.pumpTo(target) == 0L && ++stuck > 3) {
                throw new IllegalStateException("pump 卡在 step=" + w.step() + " target=" + target);
            }
        }
    }
}
