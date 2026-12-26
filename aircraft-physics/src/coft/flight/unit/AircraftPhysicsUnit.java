package coft.flight.unit;

import coft.flight.aircraft.AircraftCheckpoint;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.aircraft.AircraftState;
import coft.flight.controls.PilotCommand;
import coft.flight.math.Vec3;
import coft.loop.Command;
import coft.loop.PhysicsUnit;

import java.util.Objects;

/**
 * 飞机物理的 Hub 单元适配器（P0）。
 *
 * <p>一个实例只拥有一架飞机、一个 {@link AircraftSimulation}，并且是它唯一的写者。
 * 它自身不读 UI/网络，也不读系统时钟：命令通过 {@link #accept(Command)} 从
 * 中枢命令通道翻译成 {@link PilotCommand} 锁存；{@link #step(long)} 每 tick
 * 只推进仿真一次，快照通过 {@link #copySnapshot(AircraftSnapshot)} 复制出去。</p>
 *
 * <p>命令号见 {@link Command#AIRCRAFT_THROTTLE}、{@link Command#AIRCRAFT_PITCH}、
 * {@link Command#AIRCRAFT_ROLL}、{@link Command#AIRCRAFT_YAW}、
 * {@link Command#AIRCRAFT_RESET}；{@code a} 为飞机编号，必须等于构造时的
 * {@link #aircraftIndex()}。命令值超出范围时按边界钳制（NaN 视为 0），
 * 这与 Hub 命令入口的容错口径一致；合法命令才返回 true。</p>
 */
public final class AircraftPhysicsUnit extends PhysicsUnit {
    public static final String UNIT_NAME = "aircraft";
    /** 1ms：P0 42-cell 包实测约 0.16ms mean，留出手机宿主抖动余量。 */
    public static final long BUDGET_NS = 1_000_000L;

    private final int aircraftIndex;
    private final AircraftSimulation simulation;
    private final AircraftCheckpoint snapshotCheckpoint;
    private final Vec3 velocityBody = new Vec3();
    private PilotCommand command = PilotCommand.NEUTRAL;
    private long lastHubTick = -1L;

    public AircraftPhysicsUnit(AircraftSimulation simulation) {
        this(0, simulation);
    }

    public AircraftPhysicsUnit(int aircraftIndex, AircraftSimulation simulation) {
        super(UNIT_NAME, BUDGET_NS);
        if (aircraftIndex < 0) {
            throw new IllegalArgumentException("aircraftIndex 不能为负: " + aircraftIndex);
        }
        this.simulation = Objects.requireNonNull(simulation, "simulation");
        this.aircraftIndex = aircraftIndex;
        this.snapshotCheckpoint = simulation.newCheckpoint();
    }

    public int aircraftIndex() {
        return aircraftIndex;
    }

    /** 飞机命令 kind 是否由飞机模块消费（与具体 aircraftIndex 无关）。 */
    public static boolean isAircraftCommandKind(int kind) {
        return switch (kind) {
            case Command.AIRCRAFT_THROTTLE,
                 Command.AIRCRAFT_PITCH,
                 Command.AIRCRAFT_ROLL,
                 Command.AIRCRAFT_YAW,
                 Command.AIRCRAFT_RESET -> true;
            default -> false;
        };
    }

    /** 仅集成/配平初始化用：非测试代码应优先走 {@link #accept(Command)}。 */
    public AircraftSimulation simulation() {
        return simulation;
    }

    /** 当前内容包的控制面数量，供快照槽预分配。 */
    public int controlSurfaceCount() {
        return simulation.controlSurfaceCount();
    }

    /** 当前锁存的 PilotCommand；本对象只在物理写者线程读取。 */
    public PilotCommand command() {
        return command;
    }

    /**
     * 直接设置初始/配平命令；正常飞行应通过 {@link #accept(Command)} 更新命令。
     */
    public void setPilotCommand(PilotCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("command 不能为 null");
        }
        this.command = command;
    }

    /**
     * 翻译一条 Hub 命令。只有本飞机编号的飞机命令会被消费并返回 true；
     * 其它命令（例如车辆命令）返回 false，交给别的 unit。
     */
    public boolean accept(Command c) {
        if (c == null) {
            throw new IllegalArgumentException("command 不能为 null");
        }
        // 必须严格相等：0.9f 这类非整数编号不能截断成 0 后被误接收。
        // 浮点编号也必须能表示成精确整数，避免大编号精度丢失后误匹配。
        if (c.a != aircraftIndex) {
            return false;
        }
        switch (c.kind) {
            case Command.AIRCRAFT_THROTTLE -> {
                command = new PilotCommand(command.pitch(), command.roll(), command.yaw(),
                        clamp(c.b, 0.0, 1.0), command.flap(), command.gear());
                return true;
            }
            case Command.AIRCRAFT_PITCH -> {
                command = new PilotCommand(clamp(c.b, -1.0, 1.0), command.roll(), command.yaw(),
                        command.throttle(), command.flap(), command.gear());
                return true;
            }
            case Command.AIRCRAFT_ROLL -> {
                command = new PilotCommand(command.pitch(), clamp(c.b, -1.0, 1.0), command.yaw(),
                        command.throttle(), command.flap(), command.gear());
                return true;
            }
            case Command.AIRCRAFT_YAW -> {
                command = new PilotCommand(command.pitch(), command.roll(), clamp(c.b, -1.0, 1.0),
                        command.throttle(), command.flap(), command.gear());
                return true;
            }
            case Command.AIRCRAFT_RESET -> {
                reset();
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** 复位到零状态/零控制面，并把锁存命令清成 neutral。 */
    public void reset() {
        simulation.reset();
        command = PilotCommand.NEUTRAL;
        lastHubTick = -1L;
    }

    @Override
    public void step(long tick) {
        lastHubTick = tick;
        simulation.step(command);
    }

    /** 新建与当前控制面数量匹配的快照容器。 */
    public AircraftSnapshot newSnapshot() {
        return new AircraftSnapshot(simulation.controlSurfaceCount());
    }

    /**
     * 把当前状态复制到 out（out 长度必须匹配控制面数量）。不分配对象；
     * 只在物理写者线程调用，或由集成层在安全点调用。
     */
    public void copySnapshot(AircraftSnapshot out) {
        if (out == null) {
            throw new IllegalArgumentException("out 不能为 null");
        }
        if (out.controlPositionsRad.length != simulation.controlSurfaceCount()) {
            throw new IllegalArgumentException("快照控制面数量不匹配: "
                    + out.controlPositionsRad.length + " != " + simulation.controlSurfaceCount());
        }
        simulation.saveCheckpoint(snapshotCheckpoint);
        AircraftState state = snapshotCheckpoint.state;
        out.aircraftIndex = aircraftIndex;
        out.hubTick = lastHubTick;
        out.simulationTick = snapshotCheckpoint.tick;
        out.posNedX = state.positionNed.x;
        out.posNedY = state.positionNed.y;
        out.posNedZ = state.positionNed.z;
        out.velNedX = state.velocityNed.x;
        out.velNedY = state.velocityNed.y;
        out.velNedZ = state.velocityNed.z;
        out.quatW = state.attitude.w;
        out.quatX = state.attitude.x;
        out.quatY = state.attitude.y;
        out.quatZ = state.attitude.z;
        out.omegaBodyX = state.angularVelocityBody.x;
        out.omegaBodyY = state.angularVelocityBody.y;
        out.omegaBodyZ = state.angularVelocityBody.z;

        velocityBody.set(state.velocityNed);
        state.attitude.rotateInverse(velocityBody);
        double speed = Math.sqrt(state.velocityNed.x * state.velocityNed.x
                + state.velocityNed.y * state.velocityNed.y
                + state.velocityNed.z * state.velocityNed.z);
        out.airspeedMps = speed;
        if (speed > 1e-9) {
            out.alphaRad = Math.atan2(velocityBody.z, velocityBody.x);
            out.betaRad = Math.atan2(velocityBody.y,
                    Math.hypot(velocityBody.x, velocityBody.z));
        } else {
            out.alphaRad = 0.0;
            out.betaRad = 0.0;
        }
        out.throttle = command.throttle();
        out.commandPitch = command.pitch();
        out.commandRoll = command.roll();
        out.commandYaw = command.yaw();
        out.commandThrottle = command.throttle();
        out.commandFlap = command.flap();
        out.commandGear = command.gear();
        System.arraycopy(snapshotCheckpoint.controlPositions, 0, out.controlPositionsRad, 0,
                out.controlPositionsRad.length);
    }

    private static double clamp(float value, double min, double max) {
        if (Float.isNaN(value)) {
            return 0.0;
        }
        double v = value;
        if (v < min) {
            return min;
        }
        if (v > max) {
            return max;
        }
        return v;
    }
}
