package coft.flight.aircraft;

import coft.flight.math.Quat;
import coft.flight.math.Vec3;

public final class AircraftDynamicsTest {
    private AircraftDynamicsTest() {
    }

    public static void main(String[] args) {
        MassProperties diag = new MassProperties(1000.0, 100.0, 200.0, 300.0);
        check(diag.massKg() == 1000.0, "mass");
        check(diag.ixx() == 100.0 && diag.iyy() == 200.0 && diag.izz() == 300.0, "diagonal inertia");
        check(diag.ixy() == 0.0 && diag.ixz() == 0.0 && diag.iyz() == 0.0, "diagonal off-diagonal");
        Vec3 v = new Vec3(1, 2, 3);
        Vec3 out = new Vec3();
        diag.inertiaMul(v, out);
        checkVec(out, 100, 400, 900, "diag inertiaMul");
        diag.inverseInertiaMul(out, out);
        checkVec(out, 1, 2, 3, "diag inverseInertiaMul alias");

        MassProperties full = new MassProperties(1000.0, 400.0, 500.0, 600.0, 50.0, -20.0, 30.0);
        check(full.ixy() == 50.0 && full.ixz() == -20.0 && full.iyz() == 30.0, "full inertia getters");
        Vec3 m = new Vec3(1, 2, 3);
        full.inertiaMul(m, out);
        checkVec(out, 440, 1140, 1840, "full inertiaMul");
        full.inverseInertiaMul(out, out);
        checkVec(out, 1, 2, 3, "full inverse round trip");

        Vec3 omega = new Vec3(0, 0, 0);
        Vec3 moment = new Vec3(0, 0, 300);
        diag.angularAcceleration(moment, omega, out);
        checkVec(out, 0, 0, 1, "alpha z");
        omega.set(1, 2, 3);
        Vec3 zeroMoment = new Vec3();
        diag.angularAcceleration(zeroMoment, omega, out);
        checkVec(out, -6, 3, -2.0 / 3.0, "gyroscopic euler");
        Vec3 aliasedMoment = new Vec3(0, 0, 300);
        diag.angularAcceleration(aliasedMoment, new Vec3(), aliasedMoment);
        checkVec(aliasedMoment, 0, 0, 1, "angularAcceleration out alias");

        check(MassProperties.ofDiagonal(10, 1, 2, 3).iyy() == 2, "ofDiagonal");
        expectFail(() -> new MassProperties(0, 1, 1, 1));
        expectFail(() -> new MassProperties(-1, 1, 1, 1));
        expectFail(() -> new MassProperties(Double.NaN, 1, 1, 1));
        expectFail(() -> new MassProperties(1, Double.POSITIVE_INFINITY, 1, 1));
        expectFail(() -> new MassProperties(1, 0, 1, 1));
        expectFail(() -> new MassProperties(1, 1, 1, 1, 1, 0, 0));
        expectFail(() -> new MassProperties(1, 1, 1, 1, 0, 2, 0));
        expectFail(() -> new MassProperties(1, 1, 1, 1, Double.NaN, 0, 0));

        AircraftState state = new AircraftState();
        state.positionNed.set(10, 20, -30);
        state.velocityNed.set(1, -2, 3);
        state.angularVelocityBody.set(0.4, -0.6, 0.8);
        AircraftState copy = state.copy();
        checkVec(copy.positionNed, 10, 20, -30, "copy position");
        checkVec(copy.velocityNed, 1, -2, 3, "copy velocity");
        checkQuat(copy.attitude, 1, 0, 0, 0, "copy attitude");
        checkVec(copy.angularVelocityBody, 0.4, -0.6, 0.8, "copy angular velocity");
        copy.positionNed.set(999, 999, 999);
        checkVec(state.positionNed, 10, 20, -30, "copy is deep");
        AircraftState target = new AircraftState();
        target.copyFrom(state);
        checkVec(target.velocityNed, 1, -2, 3, "copyFrom");

        AircraftStateDerivative derivative = new AircraftStateDerivative();
        derivative.dPositionNed.set(9, 9, 9);
        derivative.dVelocityNed.set(9, 9, 9);
        derivative.dAttitude.set(9, 9, 9, 9);
        derivative.dAngularVelocityBody.set(9, 9, 9);
        RigidBody6Dof.derivative(state, diag, new Vec3(), new Vec3(), derivative);
        checkVec(derivative.dPositionNed, 1, -2, 3, "dPosition = velocity");
        checkVec(derivative.dVelocityNed, 0, 0, RigidBody6Dof.STANDARD_GRAVITY_MPS2, "default gravity");
        checkQuat(derivative.dAttitude, 0, 0.2, -0.3, 0.4, "attitude derivative identity");
        checkVec(derivative.dAngularVelocityBody, 0.48, 0.32, 0.08, "gyro from state omega");

        AircraftState identity = new AircraftState();
        RigidBody6Dof.derivative(identity, diag, new Vec3(1000, 0, 0), new Vec3(), 0, 0, 0, derivative);
        checkVec(derivative.dVelocityNed, 1, 0, 0, "thrust body x identity");

        AircraftState yaw = new AircraftState();
        yaw.attitude.setFromAxisAngle(new Vec3(0, 0, 1), Math.PI / 2.0);
        RigidBody6Dof.derivative(yaw, diag, new Vec3(1000, 0, 0), new Vec3(), new Vec3(), derivative);
        checkVec(derivative.dVelocityNed, 0, 1, 0, "yaw 90 rotates body thrust to east");
        checkVec(yaw.positionNed, 0, 0, 0, "derivative does not mutate state");

        AircraftState spin = new AircraftState();
        spin.angularVelocityBody.set(1, 2, 3);
        RigidBody6Dof.derivative(spin, diag, new Vec3(), new Vec3(), new Vec3(), derivative);
        checkVec(derivative.dAngularVelocityBody, -6, 3, -2.0 / 3.0, "gyroscopic in rigid body");
        RigidBody6Dof.derivative(spin, diag, new Vec3(), new Vec3(0, 0, 300), new Vec3(), derivative);
        checkVec(derivative.dAngularVelocityBody, -6, 3, 1.0 - 2.0 / 3.0, "torque adds to gyro");

        AircraftState free = new AircraftState();
        RigidBody6Dof.derivative(free, diag, new Vec3(), new Vec3(), new Vec3(0, 0, -5), derivative);
        checkVec(derivative.dVelocityNed, 0, 0, -5, "custom gravity vector");
        RigidBody6Dof.derivative(free, diag, new Vec3(), new Vec3(), 0, 0, -4, derivative);
        checkVec(derivative.dVelocityNed, 0, 0, -4, "custom gravity scalar");
        RigidBody6Dof.derivative(free, diag, new Vec3(), new Vec3(),
                new Vec3(1, 2, 3), derivative);
        checkVec(derivative.dVelocityNed, 1, 2, 3, "gravity vector with zero force");
        derivative.setZero();
        checkVec(derivative.dPositionNed, 0, 0, 0, "derivative setZero");

        AircraftStateDerivative d1 = new AircraftStateDerivative();
        AircraftStateDerivative d2 = new AircraftStateDerivative();
        d2.dPositionNed.set(1, 2, 3);
        d2.dVelocityNed.set(-1, 0.5, 2);
        d2.dAttitude.set(0, 1, 0, 0);
        d2.dAngularVelocityBody.set(0.5, -1, 2);
        d1.addScaled(d2, 2.0);
        checkVec(d1.dPositionNed, 2, 4, 6, "addScaled position");
        checkVec(d1.dVelocityNed, -2, 1, 4, "addScaled velocity");
        checkQuat(d1.dAttitude, 0, 2, 0, 0, "addScaled attitude");
        checkVec(d1.dAngularVelocityBody, 1, -2, 4, "addScaled angular velocity");
        AircraftStateDerivative d3 = new AircraftStateDerivative(d2);
        checkVec(d3.dPositionNed, 1, 2, 3, "derivative copy constructor");
        d3.copyFrom(d1);
        checkVec(d3.dVelocityNed, -2, 1, 4, "derivative copyFrom");

        System.out.println("AircraftDynamicsTest OK");
    }

    private static void checkVec(Vec3 v, double x, double y, double z, String what) {
        check(v.x, x, what + ".x");
        check(v.y, y, what + ".y");
        check(v.z, z, what + ".z");
    }

    private static void checkQuat(Quat q, double w, double x, double y, double z, String what) {
        check(q.w, w, what + ".w");
        check(q.x, x, what + ".x");
        check(q.y, y, what + ".y");
        check(q.z, z, what + ".z");
    }

    private static void check(double actual, double expected, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-9) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private static void expectFail(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
