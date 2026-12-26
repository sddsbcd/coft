package coft.flight.aircraft;

import coft.flight.math.Vec3;

/**
 * 固定步长 6DOF RK4 积分器。
 * <p>每个 stage 都通过 {@link RigidBodyForceModel} 重新求力和力矩；
 * 重力作为世界 NED 加速度单独传入。本类持有可复用的 stage/导数对象，
 * 构造一次后可每步零分配调用。step 结束时归一化姿态四元数；中间 stage
 * 的四元数不归一化，以保持严格 RK4 阶数。</p>
 * <p>本类不保存跨步状态；相同初始状态、dt 和力模型序列会得到相同结果。</p>
 */
public final class RigidBodyRk4 {
    private final AircraftState stage = new AircraftState();
    private final AircraftStateDerivative k1 = new AircraftStateDerivative();
    private final AircraftStateDerivative k2 = new AircraftStateDerivative();
    private final AircraftStateDerivative k3 = new AircraftStateDerivative();
    private final AircraftStateDerivative k4 = new AircraftStateDerivative();
    private final AircraftStateDerivative sum = new AircraftStateDerivative();
    private final Vec3 forceScratch = new Vec3();
    private final Vec3 momentScratch = new Vec3();

    public RigidBodyRk4() {
    }

    public void step(AircraftState state, MassProperties mass,
                     RigidBodyForceModel forces, double dt) {
        step(state, mass, forces, 0.0, 0.0,
            RigidBody6Dof.STANDARD_GRAVITY_MPS2, dt);
    }

    public void step(AircraftState state, MassProperties mass,
                     RigidBodyForceModel forces, Vec3 gravityNedMps2, double dt) {
        step(state, mass, forces, gravityNedMps2.x, gravityNedMps2.y,
            gravityNedMps2.z, dt);
    }

    /**
     * 推进一个固定步长。dt 必须为正有限值；state 原地更新，结束时 attitude 已归一化。
     * 重力参数为 NED 加速度（m/s²），默认重载使用 (0,0,+9.80665)。
     */
    public void step(AircraftState state, MassProperties mass,
                     RigidBodyForceModel forces,
                     double gravityN, double gravityE, double gravityD,
                     double dt) {
        if (!Double.isFinite(dt) || dt <= 0.0) {
            throw new IllegalArgumentException("dt 必须为正有限值: " + dt);
        }
        evaluate(state, mass, forces, gravityN, gravityE, gravityD, k1);

        combine(state, k1, 0.5 * dt, stage);
        evaluate(stage, mass, forces, gravityN, gravityE, gravityD, k2);

        combine(state, k2, 0.5 * dt, stage);
        evaluate(stage, mass, forces, gravityN, gravityE, gravityD, k3);

        combine(state, k3, dt, stage);
        evaluate(stage, mass, forces, gravityN, gravityE, gravityD, k4);

        sum.copyFrom(k1);
        sum.addScaled(k2, 2.0);
        sum.addScaled(k3, 2.0);
        sum.addScaled(k4, 1.0);
        double h6 = dt / 6.0;
        state.positionNed.addScaled(sum.dPositionNed, h6);
        state.velocityNed.addScaled(sum.dVelocityNed, h6);
        state.attitude.addScaled(sum.dAttitude, h6);
        state.angularVelocityBody.addScaled(sum.dAngularVelocityBody, h6);
        state.attitude.normalize();
    }

    private void evaluate(AircraftState s, MassProperties mass,
                          RigidBodyForceModel forces,
                          double gravityN, double gravityE, double gravityD,
                          AircraftStateDerivative out) {
        forceScratch.setZero();
        momentScratch.setZero();
        forces.evaluate(s, forceScratch, momentScratch);
        RigidBody6Dof.derivative(s, mass, forceScratch, momentScratch,
            gravityN, gravityE, gravityD, out);
    }

    private static void combine(AircraftState base, AircraftStateDerivative k,
                                double scale, AircraftState out) {
        out.copyFrom(base);
        out.positionNed.addScaled(k.dPositionNed, scale);
        out.velocityNed.addScaled(k.dVelocityNed, scale);
        out.attitude.addScaled(k.dAttitude, scale);
        out.angularVelocityBody.addScaled(k.dAngularVelocityBody, scale);
    }
}
