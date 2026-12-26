package coft.flight.aircraft;

import coft.flight.math.Quat;
import coft.flight.math.Vec3;

/**
 * 飞机刚体核心状态。位置/速度在世界 NED 系，姿态四元数表示机体到世界，
 * 角速度在机体 FRD 系；位置指 CG。
 */
public final class AircraftState {
    public final Vec3 positionNed = new Vec3();
    public final Vec3 velocityNed = new Vec3();
    public final Quat attitude = new Quat();
    public final Vec3 angularVelocityBody = new Vec3();

    public AircraftState() {
    }

    public AircraftState(AircraftState other) {
        copyFrom(other);
    }

    public AircraftState copyFrom(AircraftState other) {
        positionNed.set(other.positionNed);
        velocityNed.set(other.velocityNed);
        attitude.set(other.attitude);
        angularVelocityBody.set(other.angularVelocityBody);
        return this;
    }

    public AircraftState copy() {
        return new AircraftState(this);
    }
}
