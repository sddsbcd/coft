package coft.flight.aircraft;

import coft.flight.math.Vec3;

/**
 * 6DOF 刚体平动/转动导数。
 * <p>力、力矩均为体轴 FRD、相对 CG；力不含重力，重力以世界 NED 加速度传入。
 * 默认重载使用标准重力 (0, 0, +9.80665) m/s²。姿态四元数约定为机体到世界，
 * 调用方需保持其为单位四元数（积分后 normalize）。</p>
 */
public final class RigidBody6Dof {
    public static final double STANDARD_GRAVITY_MPS2 = 9.80665;

    private RigidBody6Dof() {
    }

    public static void derivative(AircraftState state, MassProperties mass,
                                  Vec3 forceBodyN, Vec3 momentBodyNm,
                                  AircraftStateDerivative out) {
        derivative(state, mass, forceBodyN, momentBodyNm,
            0.0, 0.0, STANDARD_GRAVITY_MPS2, out);
    }

    public static void derivative(AircraftState state, MassProperties mass,
                                  Vec3 forceBodyN, Vec3 momentBodyNm,
                                  Vec3 gravityNedMps2, AircraftStateDerivative out) {
        derivative(state, mass, forceBodyN, momentBodyNm,
            gravityNedMps2.x, gravityNedMps2.y, gravityNedMps2.z, out);
    }

    public static void derivative(AircraftState state, MassProperties mass,
                                  Vec3 forceBodyN, Vec3 momentBodyNm,
                                  double gravityN, double gravityE, double gravityD,
                                  AircraftStateDerivative out) {
        out.dPositionNed.set(state.velocityNed);

        double qw = state.attitude.w;
        double qx = state.attitude.x;
        double qy = state.attitude.y;
        double qz = state.attitude.z;
        double vx = forceBodyN.x;
        double vy = forceBodyN.y;
        double vz = forceBodyN.z;
        double tx = 2.0 * (qy * vz - qz * vy);
        double ty = 2.0 * (qz * vx - qx * vz);
        double tz = 2.0 * (qx * vy - qy * vx);
        double fwx = vx + qw * tx + (qy * tz - qz * ty);
        double fwy = vy + qw * ty + (qz * tx - qx * tz);
        double fwz = vz + qw * tz + (qx * ty - qy * tx);
        double invMass = 1.0 / mass.massKg();
        out.dVelocityNed.set(
            fwx * invMass + gravityN,
            fwy * invMass + gravityE,
            fwz * invMass + gravityD);

        state.attitude.derivative(state.angularVelocityBody, out.dAttitude);
        mass.angularAcceleration(momentBodyNm, state.angularVelocityBody,
            out.dAngularVelocityBody);
    }
}
