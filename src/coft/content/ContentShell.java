package coft.content;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.Snapshot;
import coft.sim.RigSpec;

/**
 * 内容壳：逻辑侧 → 内容层的语义化命令入口与只读状态查询。
 *
 * 分层铁律沿用项目口径：中枢只翻译输入、不解释物理；物理只消费命令、不回问中枢。
 * 本类只做两件事——把"人话"翻成命令投进 Hub 的命令环，以及把最新快照整理成
 * 车列表 / 状态面板 / 事件流给内容层显示。不持有物理状态、不写任何仿真数据、
 * 不碰 MC 的任何类。纯 Java 离线可用。
 *
 * 命令入口的投递语义：
 *   aim   —— AIM：只驱动伺服追踪瞄准线，不击发（FIRE 之前的"举枪"）。
 *   fire  —— FIRE：先驱动伺服到该指向，膛内有弹即击发；弹道方向 = 击发时实际指向。
 *   reload—— RELOAD：换弹种（b<0 或缺省 = 装当前弹种）。
 *   drive —— THROTTLE + STEER 组合。
 *   brake —— BRAKE。
 * 所有入口返回是否成功投递；车号越界或 Hub 未运行一律 false，不抛异常。
 */
public final class ContentShell {

    private final Hub hub;
    private final RigSpec[] rigs;
    private final Snapshot snap = new Snapshot();

    public ContentShell(Hub hub, RigSpec[] rigs) {
        if (hub == null || rigs == null) {
            throw new IllegalArgumentException("hub / rigs 不许为空");
        }
        if (rigs.length == 0 || rigs.length > Snapshot.MAX_CARS) {
            throw new IllegalArgumentException("车数需在 1.." + Snapshot.MAX_CARS + "，实际 " + rigs.length);
        }
        this.hub = hub;
        this.rigs = rigs;
    }

    // ==================== 命令入口 ====================

    /** 举枪：伺服追踪 (azDeg, elDeg) 瞄准线，不击发。 */
    public boolean aim(int car, float azDeg, float elDeg) {
        return submit(Command.AIM, car, (float) Math.toRadians(azDeg), (float) Math.toRadians(elDeg));
    }

    /** 开火：先伺服到 (azDeg, elDeg)，膛内有弹即击发。 */
    public boolean fire(int car, float azDeg, float elDeg) {
        return submit(Command.FIRE, car, (float) Math.toRadians(azDeg), (float) Math.toRadians(elDeg));
    }

    /** 换弹种：目标弹种下标（<0 = 装当前弹种）。 */
    public boolean reload(int car, int ammoIdx) {
        return submit(Command.RELOAD, car, ammoIdx, 0f);
    }

    /** 油门 + 转向组合（各投一条，两条都成功才算成功）。 */
    public boolean drive(int car, float throttle, float steer) {
        boolean t = submit(Command.THROTTLE, car, clamp01(throttle), 0f);
        boolean s = submit(Command.STEER, car, clamp11(steer), 0f);
        return t && s;
    }

    /** 刹车。 */
    public boolean brake(int car, float brake) {
        return submit(Command.BRAKE, car, clamp01(brake), 0f);
    }

    private boolean submit(int kind, int car, float b, float c) {
        if (car < 0 || car >= rigs.length) {
            return false;
        }
        return hub.submit(kind, car, b, c);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float clamp11(float v) {
        return v < -1f ? -1f : (v > 1f ? 1f : v);
    }

    // ==================== 车列表 ====================

    public int carCount() {
        return rigs.length;
    }

    /** 车名：rig 文本里写了 name 就用，没写就给 car-N。 */
    public String carName(int i) {
        String n = rigs[i].name;
        return (n == null || n.isEmpty()) ? "car-" + i : n;
    }

    // ==================== 状态面板 ====================

    /** 读最新发布快照（只读）。失败（尚无快照）返回 false，面板保持旧值。 */
    public boolean refresh() {
        return hub.readSnapshot(snap);
    }

    /** 最近一次 refresh 的快照（只读引用，勿改）。 */
    public Snapshot snapshot() {
        return snap;
    }

    /** 组装状态面板文本：全局一行 + 每车一行（确定性顺序，同输入同输出）。 */
    public String panel() {
        StringBuilder sb = new StringBuilder(256);
        sb.append(String.format("step=%d t=%.3fs craterV=%d eraV=%d events=%d dropped=%d stale=%d paused=%s",
                snap.step, snap.step * Hub.STEP_SEC, snap.craterVersion, snap.eraVersion,
                snap.events, hub.dropped(), hub.staleReads(), hub.paused() ? "true" : "false"));
        for (int i = 0; i < snap.cars; i++) {
            sb.append('\n');
            sb.append(String.format("[%d] %-8s x=%8.1f z=%8.1f v=%5.1f yaw=%6.1f turret=%6.1f/%5.1f hp=%3.0f%% %s",
                    snap.carId[i], carName(i), snap.x[i], snap.z[i], snap.speed[i],
                    Math.toDegrees(snap.yaw[i]), Math.toDegrees(snap.turretYaw[i]),
                    Math.toDegrees(snap.turretPitch[i]), snap.hpFrac[i] * 100f,
                    snap.alive[i] != 0 ? "alive" : "dead"));
        }
        return sb.toString();
    }

    /** 最近事件流文本（每行一条；事件数组是环，按写入顺序输出）。 */
    public String eventsText() {
        StringBuilder sb = new StringBuilder(128);
        for (int i = 0; i < snap.events; i++) {
            String kind;
            switch (snap.eventKind[i]) {
                case Snapshot.EV_PENETRATED:
                    kind = "PENETRATED";
                    break;
                case Snapshot.EV_BLOCKED:
                    kind = "BLOCKED";
                    break;
                case Snapshot.EV_RICOCHET:
                    kind = "RICOCHET";
                    break;
                case Snapshot.EV_ERA:
                    kind = "ERA";
                    break;
                default:
                    kind = "EV_" + snap.eventKind[i];
                    break;
            }
            sb.append(String.format("step=%d car=%d %s value=%.2f%n",
                    snap.step, snap.eventCar[i], kind, snap.eventValue[i]));
        }
        return sb.toString();
    }
}
