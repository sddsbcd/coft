package coft.flight.unit;

import java.util.Objects;

/**
 * 飞机物理 unit 的只读快照（NED/FRD，SI 单位）。
 *
 * <p>这是 P0 适配器自己的快照载体：调用方复用同一个实例，写侧用
 * {@link AircraftPhysicsUnit#copySnapshot(AircraftSnapshot)} 一次填满。
 * 它不暴露 {@code AircraftState} 或 solver 内部对象；Hub 把数据发布到渲染
 * 通道时，应再复制一次（后续 Hub 接线做）。</p>
 */
public final class AircraftSnapshot {
    /** 飞机编号，与命令里的 a 一致。 */
    public int aircraftIndex;
    /** 最近一次 step 收到的 Hub 步号；尚未 step 时为 -1。 */
    public long hubTick = -1L;
    /** 飞机内部仿真 tick（每次 step 加 1）。 */
    public long simulationTick;

    /** NED 位置，m。 */
    public double posNedX;
    public double posNedY;
    public double posNedZ;
    /** NED 速度，m/s。 */
    public double velNedX;
    public double velNedY;
    public double velNedZ;
    /** 机体到世界的姿态四元数 (w,x,y,z)。 */
    public double quatW = 1.0;
    public double quatX;
    public double quatY;
    public double quatZ;
    /** 机体角速度 (p,q,r)，rad/s。 */
    public double omegaBodyX;
    public double omegaBodyY;
    public double omegaBodyZ;

    /** P0 零风空速 |velocityNed|，m/s。 */
    public double airspeedMps;
    /** 迎角 atan2(v_body.z, v_body.x)，rad。 */
    public double alphaRad;
    /** 侧滑角 atan2(v_body.y, hypot(v_body.x, v_body.z))，rad。 */
    public double betaRad;
    /** 最后一步使用的油门 [0,1]。 */
    public double throttle;

    /** 最后锁存的 PilotCommand；P0 未使用的 flap/gear 也保留。 */
    public double commandPitch;
    public double commandRoll;
    public double commandYaw;
    public double commandThrottle;
    public double commandFlap;
    public double commandGear;

    /** 各控制面当前偏角，rad；长度 = AircraftSimulation.controlSurfaceCount()。 */
    public final double[] controlPositionsRad;

    public AircraftSnapshot(int controlSurfaceCount) {
        if (controlSurfaceCount < 0) {
            throw new IllegalArgumentException("controlSurfaceCount 不能为负: " + controlSurfaceCount);
        }
        this.controlPositionsRad = new double[controlSurfaceCount];
    }

    /** 清到未运行状态，保留数组容量。 */
    public void clear() {
        aircraftIndex = 0;
        hubTick = -1L;
        simulationTick = 0L;
        posNedX = 0.0;
        posNedY = 0.0;
        posNedZ = 0.0;
        velNedX = 0.0;
        velNedY = 0.0;
        velNedZ = 0.0;
        quatW = 1.0;
        quatX = 0.0;
        quatY = 0.0;
        quatZ = 0.0;
        omegaBodyX = 0.0;
        omegaBodyY = 0.0;
        omegaBodyZ = 0.0;
        airspeedMps = 0.0;
        alphaRad = 0.0;
        betaRad = 0.0;
        throttle = 0.0;
        commandPitch = 0.0;
        commandRoll = 0.0;
        commandYaw = 0.0;
        commandThrottle = 0.0;
        commandFlap = 0.0;
        commandGear = 0.0;
        java.util.Arrays.fill(controlPositionsRad, 0.0);
    }

    /** 整体复制；两份快照的控制面数量必须一致。 */
    public void copyFrom(AircraftSnapshot other) {
        Objects.requireNonNull(other, "other");
        if (controlPositionsRad.length != other.controlPositionsRad.length) {
            throw new IllegalArgumentException("快照控制面数量不匹配: "
                    + controlPositionsRad.length + " != " + other.controlPositionsRad.length);
        }
        aircraftIndex = other.aircraftIndex;
        hubTick = other.hubTick;
        simulationTick = other.simulationTick;
        posNedX = other.posNedX;
        posNedY = other.posNedY;
        posNedZ = other.posNedZ;
        velNedX = other.velNedX;
        velNedY = other.velNedY;
        velNedZ = other.velNedZ;
        quatW = other.quatW;
        quatX = other.quatX;
        quatY = other.quatY;
        quatZ = other.quatZ;
        omegaBodyX = other.omegaBodyX;
        omegaBodyY = other.omegaBodyY;
        omegaBodyZ = other.omegaBodyZ;
        airspeedMps = other.airspeedMps;
        alphaRad = other.alphaRad;
        betaRad = other.betaRad;
        throttle = other.throttle;
        commandPitch = other.commandPitch;
        commandRoll = other.commandRoll;
        commandYaw = other.commandYaw;
        commandThrottle = other.commandThrottle;
        commandFlap = other.commandFlap;
        commandGear = other.commandGear;
        System.arraycopy(other.controlPositionsRad, 0, controlPositionsRad, 0,
                controlPositionsRad.length);
    }
}
