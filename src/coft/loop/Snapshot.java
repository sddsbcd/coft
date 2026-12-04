package coft.loop;

/**
 * 物理 → 渲染 的只读快照（PLAN-THREAD §3 第 3 条最小集）。
 *
 * 纪律：只装渲染与 HUD 要的东西；只允许裸 float / long / int 与定长数组；禁止任何引用。
 * 渲染侧是"有新的就用、没有就用旧的"，所以快照必须是**自洽的一份**，不许半新半旧 ——
 * 撕裂检测（x[k] 与 z[k] 同源）就靠"同一份数据里字段必须互相自洽"这条性质。
 */
public final class Snapshot {

    public static final int MAX_CARS = 8;
    public static final int MAX_EVENTS = 32;

    /** 当帧命中结论事件（HUD 即时反馈用，不改仿真状态）。 */
    public static final int EV_NONE = 0;
    public static final int EV_PENETRATED = 1;   // 击穿
    public static final int EV_BLOCKED = 2;      // 未穿
    public static final int EV_RICOCHET = 3;     // 跳弹
    public static final int EV_ERA = 4;          // 爆反触发
    /** 命中详情揭晓（命中后约 0.5s）：value=后效能量MJ，value2=首板穿深mm，value3=等效厚度mm。 */
    public static final int EV_DETAIL = 5;

    /** 步号：中枢时间源，与 Hub.step() 同源。 */
    public long step;
    /** 渲染插值系数 [0,1)：物理落后渲染时补平滑，不许 render 自己算时间。 */
    public float alpha;
    /** 损伤版本号（M4 要用时再传实际位图 diff，这里先只传版本）。 */
    public long craterVersion;
    public long eraVersion;

    public int cars;
    public final int[] carId = new int[MAX_CARS];
    public final float[] x = new float[MAX_CARS];
    public final float[] z = new float[MAX_CARS];
    /** 偏航 deg（与 RigBody 同单位）。 */
    public final float[] yaw = new float[MAX_CARS];
    public final float[] speed = new float[MAX_CARS];
    /** 炮塔世界方位 deg。 */
    public final float[] turretYaw = new float[MAX_CARS];
    /** 炮塔俯仰 deg。 */
    public final float[] turretPitch = new float[MAX_CARS];

    // ---- T5：第三条轴与姿态（车踩上地形之后，渲染才画得对） ----
    /** 车体参考面（轮心平面）高度 m。 */
    public final float[] y = new float[MAX_CARS];
    /** 俯仰 deg，正 = 抬头（沿车头方向的地形局部坡度）。 */
    public final float[] pitch = new float[MAX_CARS];
    /** 侧倾 deg，正 = 右侧抬起。 */
    public final float[] roll = new float[MAX_CARS];
    /** 悬挂最大压缩量 m（HUD 与轮位动画用；触底时贴近 travelMax）。 */
    public final float[] suspTravel = new float[MAX_CARS];

    // ---- T6：火力链路（炮塔指向 + 存活 + 血线 + 命中事件） ----
    /** 车是否存活（1 = 能动能开火；0 = 损伤模型判毁）。 */
    public final byte[] alive = new byte[MAX_CARS];
    /** 整车最重伤部件血线 0..1（HUD 血条；1 = 无伤）。 */
    public final float[] hpFrac = new float[MAX_CARS];

    public int events;
    public final int[] eventKind = new int[MAX_EVENTS];
    public final int[] eventCar = new int[MAX_EVENTS];
    public final float[] eventValue = new float[MAX_EVENTS];
    public final float[] eventValue2 = new float[MAX_EVENTS];
    public final float[] eventValue3 = new float[MAX_EVENTS];

    public void clear() {
        checksum = 0L;
        step = 0L;
        alpha = 0f;
        craterVersion = 0L;
        eraVersion = 0L;
        cars = 0;
        events = 0;
        for (int i = 0; i < MAX_CARS; i++) {
            carId[i] = 0;
            x[i] = 0f;
            z[i] = 0f;
            yaw[i] = 0f;
            speed[i] = 0f;
            turretYaw[i] = 0f;
            turretPitch[i] = 0f;
            y[i] = 0f;
            pitch[i] = 0f;
            roll[i] = 0f;
            suspTravel[i] = 0f;
            alive[i] = 0;
            hpFrac[i] = 0f;
        }
        for (int i = 0; i < MAX_EVENTS; i++) {
            eventKind[i] = EV_NONE;
            eventCar[i] = 0;
            eventValue[i] = 0f;
            eventValue2[i] = 0f;
            eventValue3[i] = 0f;
        }
    }

    /** 整体复制（写侧发布、读侧取件都走这里），不含分配。 */
    public void copyFrom(Snapshot o) {
        checksum = o.checksum;
        step = o.step;
        alpha = o.alpha;
        craterVersion = o.craterVersion;
        eraVersion = o.eraVersion;
        cars = o.cars;
        events = o.events;
        System.arraycopy(o.carId, 0, carId, 0, MAX_CARS);
        System.arraycopy(o.x, 0, x, 0, MAX_CARS);
        System.arraycopy(o.z, 0, z, 0, MAX_CARS);
        System.arraycopy(o.yaw, 0, yaw, 0, MAX_CARS);
        System.arraycopy(o.speed, 0, speed, 0, MAX_CARS);
        System.arraycopy(o.turretYaw, 0, turretYaw, 0, MAX_CARS);
        System.arraycopy(o.turretPitch, 0, turretPitch, 0, MAX_CARS);
        System.arraycopy(o.y, 0, y, 0, MAX_CARS);
        System.arraycopy(o.pitch, 0, pitch, 0, MAX_CARS);
        System.arraycopy(o.roll, 0, roll, 0, MAX_CARS);
        System.arraycopy(o.suspTravel, 0, suspTravel, 0, MAX_CARS);
        System.arraycopy(o.alive, 0, alive, 0, MAX_CARS);
        System.arraycopy(o.hpFrac, 0, hpFrac, 0, MAX_CARS);
        System.arraycopy(o.eventKind, 0, eventKind, 0, MAX_EVENTS);
        System.arraycopy(o.eventCar, 0, eventCar, 0, MAX_EVENTS);
        System.arraycopy(o.eventValue, 0, eventValue, 0, MAX_EVENTS);
        System.arraycopy(o.eventValue2, 0, eventValue2, 0, MAX_EVENTS);
        System.arraycopy(o.eventValue3, 0, eventValue3, 0, MAX_EVENTS);
    }

    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    /**
     * 内容校验和：写侧发布时由 {@link #seal()} 钉上，读侧用它验"手里这一份是完整的一份"。
     *
     * 早期版本用 `x[i] == -z[i]` 当撕裂探针，那只是 T1 占位——物理接管后 x/z 是真实位姿，
     * 该式恒不成立会变成假报警。改为对**全部载荷字段**做 FNV-1a：既与坐标解耦，
     * 又能抓住"半新半旧"（撕裂）与写侧漏填。
     */
    public long checksum;

    /** 写侧：填完字段后钉校验和。{@link SnapshotSlot#publish} 会主动调用，写侧不必记着。 */
    public void seal() {
        checksum = computeChecksum();
    }

    private long computeChecksum() {
        long h = FNV_OFFSET;
        h = mix(h, step);
        h = mix(h, craterVersion);
        h = mix(h, eraVersion);
        h = mix(h, Float.floatToRawIntBits(alpha) & 0xffffffffL);
        h = mix(h, cars);
        h = mix(h, events);
        for (int i = 0; i < cars; i++) {
            h = mix(h, carId[i]);
            h = mixf(h, x[i]);
            h = mixf(h, z[i]);
            h = mixf(h, yaw[i]);
            h = mixf(h, speed[i]);
            h = mixf(h, turretYaw[i]);
            h = mixf(h, turretPitch[i]);
            h = mixf(h, y[i]);
            h = mixf(h, pitch[i]);
            h = mixf(h, roll[i]);
            h = mixf(h, suspTravel[i]);
            h = mix(h, alive[i]);
            h = mixf(h, hpFrac[i]);
        }
        for (int i = 0; i < events; i++) {
            h = mix(h, eventKind[i]);
            h = mix(h, eventCar[i]);
            h = mixf(h, eventValue[i]);
            h = mixf(h, eventValue2[i]);
            h = mixf(h, eventValue3[i]);
        }
        return h;
    }

    private static long mix(long h, long v) {
        return (h ^ v) * FNV_PRIME;
    }

    private static long mixf(long h, float f) {
        return mix(h, Float.floatToRawIntBits(f) & 0xffffffffL);
    }

    /** 读侧与自检用：手里这份是否自洽（校验和吻合 = 不是撕裂数据）。 */
    public boolean selfConsistent() {
        return checksum == computeChecksum();
    }

    @Override
    public String toString() {
        return "snap(step=" + step + " cars=" + cars + " events=" + events + ")";
    }
}
