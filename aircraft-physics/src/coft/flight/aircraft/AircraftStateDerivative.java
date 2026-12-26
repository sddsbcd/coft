package coft.flight.aircraft;

import coft.flight.math.Quat;
import coft.flight.math.Vec3;

/**
 * AircraftState 对时间的导数，供积分器使用。
 * dAttitude 是四元数导数，不是单位四元数。
 */
public final class AircraftStateDerivative {
    public final Vec3 dPositionNed = new Vec3();
    public final Vec3 dVelocityNed = new Vec3();
    public final Quat dAttitude = new Quat(0.0, 0.0, 0.0, 0.0);
    public final Vec3 dAngularVelocityBody = new Vec3();

    public AircraftStateDerivative() {
    }

    public AircraftStateDerivative(AircraftStateDerivative other) {
        copyFrom(other);
    }

    public AircraftStateDerivative setZero() {
        dPositionNed.setZero();
        dVelocityNed.setZero();
        dAttitude.set(0.0, 0.0, 0.0, 0.0);
        dAngularVelocityBody.setZero();
        return this;
    }

    public AircraftStateDerivative copyFrom(AircraftStateDerivative other) {
        dPositionNed.set(other.dPositionNed);
        dVelocityNed.set(other.dVelocityNed);
        dAttitude.set(other.dAttitude);
        dAngularVelocityBody.set(other.dAngularVelocityBody);
        return this;
    }

    /** this += other * scale，供 RK4 线性组合。 */
    public AircraftStateDerivative addScaled(AircraftStateDerivative other, double scale) {
        dPositionNed.addScaled(other.dPositionNed, scale);
        dVelocityNed.addScaled(other.dVelocityNed, scale);
        dAttitude.addScaled(other.dAttitude, scale);
        dAngularVelocityBody.addScaled(other.dAngularVelocityBody, scale);
        return this;
    }
}
