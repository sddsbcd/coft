package coft.flight.aircraft;

import coft.flight.aero.AeroSolver;
import coft.flight.controls.FlightControlSystem;
import coft.flight.controls.PilotCommand;
import coft.flight.propulsion.Propulsion;

/**
 * P0 无渲染飞机闭环：每个 60Hz tick 推进 4 个固定 RK4 子步。
 *
 * <p>顺序固定为：tick 开始锁存一次 PilotCommand；每个子步先用
 * {@code dt = TICK_SEC / SUBSTEPS} 更新作动器，再用同一组作动器位置做一个
 * RK4 子步。推力使用本 tick 锁存的油门。风为零（P0 接口暂不接风场）。
 * 内部不读系统时钟、不记录日志、热路径不分配对象；单个实例只应由同一物理
 * 写者使用，不是线程安全的。</p>
 */
public final class AircraftSimulation {
    public static final double TICK_SEC = 1.0 / 60.0;
    public static final int SUBSTEPS = 4;
    public static final double SUBSTEP_SEC = TICK_SEC / SUBSTEPS;

    private final AeroSolver aeroSolver;
    private final AircraftSpec spec;
    private final FlightControlSystem controlSystem;
    private final Propulsion propulsion;
    private final RigidBodyRk4 integrator = new RigidBodyRk4();
    private final AircraftState state = new AircraftState();
    private final RigidBodyForceModel forceModel;
    private double throttle;
    private long tick;

    /**
     * @param aeroSolver 已配置好内容表/大气/可选 wake 的气动求解器
     * @param spec       质量、惯量、推力源与控制面定义
     */
    public AircraftSimulation(AeroSolver aeroSolver, AircraftSpec spec) {
        if (aeroSolver == null) {
            throw new IllegalArgumentException("aeroSolver 不能为 null");
        }
        if (spec == null) {
            throw new IllegalArgumentException("spec 不能为 null");
        }
        this.aeroSolver = aeroSolver;
        this.spec = spec;
        this.controlSystem = spec.newControlSystem();
        this.propulsion = spec.newPropulsion();
        this.forceModel = (s, forceBodyN, momentBodyNm) -> {
            aeroSolver.solve(s, controlSystem, forceBodyN, momentBodyNm);
            propulsion.addForce(s, throttle, forceBodyN, momentBodyNm);
        };
    }

    /**
     * 推进一个 60Hz tick：锁存命令，4 个子步各更新作动器并做一次 RK4。
     * command 不能为 null；命令在本次调用内保持不变。
     */
    public void step(PilotCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("command 不能为 null");
        }
        throttle = command.throttle();
        for (int i = 0; i < SUBSTEPS; i++) {
            controlSystem.update(command, SUBSTEP_SEC);
            integrator.step(state, spec.massProperties(), forceModel, SUBSTEP_SEC);
        }
        tick++;
    }

    /** 零状态、姿态单位四元数、控制面回到轴命令 0、tick 归零。 */
    public void reset() {
        state.positionNed.setZero();
        state.velocityNed.setZero();
        state.attitude.setIdentity();
        state.angularVelocityBody.setZero();
        controlSystem.reset();
        throttle = 0.0;
        tick = 0L;
    }

    /** 复制刚体状态；不改变控制面位置与 tick（需要时在 reset 后调用）。 */
    public void setState(AircraftState source) {
        if (source == null) {
            throw new IllegalArgumentException("source 不能为 null");
        }
        state.copyFrom(source);
    }

    /**
     * 把作动器直接跳到命令目标偏角，不经过速率限制。
     * 仅用于配平/初始状态；正常运行时使用 {@link #step(PilotCommand)}。
     */
    public void snapControlsToCommand(PilotCommand command) {
        controlSystem.snapToCommand(command);
    }

    /** 内部状态对象（读写由调用方负责；测试/集成层只读使用）。 */
    public AircraftState state() {
        return state;
    }

    public long tick() {
        return tick;
    }

    public int controlSurfaceCount() {
        return controlSystem.surfaceCount();
    }

    /** 当前控制面偏角；未知 id 或空串抛 IllegalArgumentException。 */
    public double controlDeflectionRad(String controlId) {
        return controlSystem.deflectionRad(controlId);
    }

    /** 新建与当前控制面数量匹配的 checkpoint 容器。 */
    public AircraftCheckpoint newCheckpoint() {
        return new AircraftCheckpoint(controlSystem.surfaceCount());
    }

    /** 写入 state、控制面位置与 tick；out 长度必须匹配。 */
    public void saveCheckpoint(AircraftCheckpoint out) {
        if (out == null) {
            throw new IllegalArgumentException("out 不能为 null");
        }
        if (out.controlPositions.length != controlSystem.surfaceCount()) {
            throw new IllegalArgumentException("checkpoint 控制面数量不匹配: "
                    + out.controlPositions.length + " != " + controlSystem.surfaceCount());
        }
        out.state.copyFrom(state);
        controlSystem.copyPositionsTo(out.controlPositions);
        out.tick = tick;
    }

    /** 从 checkpoint 恢复 state、控制面位置与 tick；in 长度必须匹配。 */
    public void restoreCheckpoint(AircraftCheckpoint in) {
        if (in == null) {
            throw new IllegalArgumentException("in 不能为 null");
        }
        if (in.controlPositions.length != controlSystem.surfaceCount()) {
            throw new IllegalArgumentException("checkpoint 控制面数量不匹配: "
                    + in.controlPositions.length + " != " + controlSystem.surfaceCount());
        }
        controlSystem.restorePositions(in.controlPositions);
        state.copyFrom(in.state);
        tick = in.tick;
    }
}
