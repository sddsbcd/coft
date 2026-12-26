package coft.flight.aircraft;

import coft.flight.math.Quat;
import coft.flight.math.Vec3;

public final class RigidBodyRk4Test {
    private RigidBodyRk4Test() {
    }

    private static final double G = RigidBody6Dof.STANDARD_GRAVITY_MPS2;

    public static void main(String[] args) {
        MassProperties mass = new MassProperties(1000.0, 100.0, 200.0, 300.0);
        RigidBodyRk4 rk4 = new RigidBodyRk4();
        int[] calls = {0};
        RigidBodyForceModel zeroCounted = (state, force, moment) -> calls[0]++;

        AircraftState badDtState = new AircraftState();
        badDtState.positionNed.set(1, 2, 3);
        badDtState.velocityNed.set(4, 5, 6);
        badDtState.angularVelocityBody.set(0.1, 0.2, 0.3);
        expectFail(() -> rk4.step(badDtState, mass, zeroCounted, 0.0));
        expectFail(() -> rk4.step(badDtState, mass, zeroCounted, -0.1));
        expectFail(() -> rk4.step(badDtState, mass, zeroCounted, Double.NaN));
        expectFail(() -> rk4.step(badDtState, mass, zeroCounted, Double.POSITIVE_INFINITY));
        expectFail(() -> rk4.step(badDtState, mass, zeroCounted, 0.0, 0.0, 0.0, 0.0));
        check(calls[0] == 0, "invalid dt must not call force model");
        checkVec(badDtState.positionNed, 1, 2, 3, "invalid dt leaves state unchanged");

        AircraftState fall = new AircraftState();
        rk4.step(fall, mass, zeroCounted, 1.0);
        check(calls[0] == 4, "one step calls force model 4 stages");
        checkVec(fall.positionNed, 0, 0, 0.5 * G, "free fall position after 1s");
        checkVec(fall.velocityNed, 0, 0, G, "free fall velocity after 1s");
        checkVec(fall.angularVelocityBody, 0, 0, 0, "free fall no spin");
        checkQuat(fall.attitude, 1, 0, 0, 0, "free fall attitude identity");
        checkTrue(len(fall.attitude) == 1.0, "free fall attitude normalized");

        AircraftState manySteps = new AircraftState();
        double dt = 1.0 / 60.0;
        for (int i = 0; i < 60; i++) {
            rk4.step(manySteps, mass, zeroCounted, dt);
        }
        checkClose(manySteps.positionNed.z, 0.5 * G, 1e-12, "60Hz free fall position");
        checkClose(manySteps.velocityNed.z, G, 1e-12, "60Hz free fall velocity");
        check(calls[0] == 4 + 4 * 60, "force model called every stage of every step");

        AircraftState customVector = new AircraftState();
        rk4.step(customVector, mass, zeroCounted, new Vec3(1, 2, 3), 1.0);
        checkVec(customVector.velocityNed, 1, 2, 3, "custom gravity vector velocity");
        checkVec(customVector.positionNed, 0.5, 1, 1.5, "custom gravity vector position");
        AircraftState customScalar = new AircraftState();
        rk4.step(customScalar, mass, zeroCounted, 0, 0, -5, 1.0);
        checkVec(customScalar.velocityNed, 0, 0, -5, "custom gravity scalar velocity");
        checkVec(customScalar.positionNed, 0, 0, -2.5, "custom gravity scalar position");

        AircraftState yaw = new AircraftState();
        yaw.attitude.setFromAxisAngle(new Vec3(0, 0, 1), Math.PI / 2.0);
        RigidBodyForceModel thrust = (state, force, moment) -> force.set(1000, 0, 0);
        rk4.step(yaw, mass, thrust, new Vec3(), 1.0);
        checkVec(yaw.velocityNed, 0, 1, 0, "yaw 90 body thrust velocity");
        checkVec(yaw.positionNed, 0, 0.5, 0, "yaw 90 body thrust position");
        checkQuatClose(yaw.attitude, new Quat().setFromAxisAngle(new Vec3(0, 0, 1), Math.PI / 2.0),
                1e-12, "yaw 90 attitude preserved with zero omega");
        checkTrue(Math.abs(len(yaw.attitude) - 1.0) < 1e-12, "yaw attitude normalized");

        AircraftState spin = new AircraftState();
        spin.angularVelocityBody.set(0, 0, 1);
        RigidBodyForceModel zero = (state, force, moment) -> {};
        RigidBodyRk4 spinRk4 = new RigidBodyRk4();
        for (int i = 0; i < 1000; i++) {
            spinRk4.step(spin, mass, zero, new Vec3(), 0.001);
        }
        checkQuatClose(spin.attitude, new Quat().setFromAxisAngle(new Vec3(0, 0, 1), 1.0),
                1e-9, "constant omega z rotates 1 rad");
        checkVec(spin.angularVelocityBody, 0, 0, 1, "constant omega preserved");
        checkTrue(Math.abs(len(spin.attitude) - 1.0) < 1e-12, "spin attitude normalized");

        AircraftState accel = new AircraftState();
        RigidBodyForceModel torqueZ = (state, force, moment) -> moment.set(0, 0, 300);
        RigidBodyRk4 accelRk4 = new RigidBodyRk4();
        for (int i = 0; i < 1000; i++) {
            accelRk4.step(accel, mass, torqueZ, new Vec3(), 0.001);
        }
        checkClose(accel.angularVelocityBody.z, 1.0, 1e-9, "constant torque omega z");
        checkClose(accel.angularVelocityBody.x, 0.0, 1e-12, "torque omega x stays zero");
        checkClose(accel.angularVelocityBody.y, 0.0, 1e-12, "torque omega y stays zero");
        checkQuatClose(accel.attitude, new Quat().setFromAxisAngle(new Vec3(0, 0, 1), 0.5),
                1e-9, "constant torque rotates 0.5 rad");
        checkTrue(Math.abs(len(accel.attitude) - 1.0) < 1e-12, "torque attitude normalized");

        MassProperties bodyMass = new MassProperties(1000.0, 1000.0, 1500.0, 2000.0);
        AircraftState body = new AircraftState();
        body.attitude.setFromAxisAngle(new Vec3(0.3, -0.5, 0.8), 0.9);
        body.angularVelocityBody.set(0.5, -0.2, 0.1);
        Vec3 initialHBody = new Vec3();
        bodyMass.inertiaMul(body.angularVelocityBody, initialHBody);
        double initialEnergy = 0.5 * body.angularVelocityBody.dot(initialHBody);
        Vec3 initialHWorld = new Vec3(initialHBody.x, initialHBody.y, initialHBody.z);
        body.attitude.rotate(initialHWorld);
        RigidBodyRk4 bodyRk4 = new RigidBodyRk4();
        double maxHRel = 0;
        double maxERel = 0;
        double maxNormErr = 0;
        for (int i = 0; i < 2400; i++) {
            bodyRk4.step(body, bodyMass, zero, new Vec3(), 1.0 / 240.0);
            Vec3 hBody = new Vec3();
            bodyMass.inertiaMul(body.angularVelocityBody, hBody);
            double energy = 0.5 * body.angularVelocityBody.dot(hBody);
            Vec3 hWorld = new Vec3(hBody.x, hBody.y, hBody.z);
            body.attitude.rotate(hWorld);
            double hErr = sub(hWorld, initialHWorld).length() / initialHWorld.length();
            double eErr = Math.abs(energy - initialEnergy) / Math.abs(initialEnergy);
            double nErr = Math.abs(len(body.attitude) - 1.0);
            maxHRel = Math.max(maxHRel, hErr);
            maxERel = Math.max(maxERel, eErr);
            maxNormErr = Math.max(maxNormErr, nErr);
        }
        checkTrue(maxHRel < 1e-9, "torque-free angular momentum drift " + maxHRel);
        checkTrue(maxERel < 1e-9, "torque-free energy drift " + maxERel);
        checkTrue(maxNormErr < 1e-12, "torque-free quaternion norm drift " + maxNormErr);

        AircraftState determinismA = new AircraftState();
        determinismA.positionNed.set(4, -5, 6);
        determinismA.velocityNed.set(7, 8, -9);
        determinismA.attitude.setFromAxisAngle(new Vec3(0.2, 0.7, -0.4), 0.8);
        determinismA.angularVelocityBody.set(0.3, -0.6, 0.9);
        RigidBodyForceModel combined = (state, force, moment) -> {
            force.set(100, -50, 20);
            moment.set(3, -4, 5);
        };
        AircraftState determinismB = determinismA.copy();
        RigidBodyRk4 rkA = new RigidBodyRk4();
        RigidBodyRk4 rkB = new RigidBodyRk4();
        AircraftState warmup = new AircraftState();
        rkA.step(warmup, mass, combined, new Vec3(0, 0, 9.8), 0.01);
        rkA.step(determinismA, mass, combined, new Vec3(0, 0, 9.8), 0.01);
        rkB.step(determinismB, mass, combined, new Vec3(0, 0, 9.8), 0.01);
        checkVecExact(determinismA.positionNed, determinismB.positionNed, "reuse determinism position");
        checkVecExact(determinismA.velocityNed, determinismB.velocityNed, "reuse determinism velocity");
        checkVecExact(determinismA.angularVelocityBody, determinismB.angularVelocityBody,
                "reuse determinism angular velocity");
        checkQuatExact(determinismA.attitude, determinismB.attitude, "reuse determinism attitude");

        checkTrue(bodyRk4 != null, "body integrator");
        System.out.println("RigidBodyRk4Test OK");
    }

    private static Vec3 sub(Vec3 a, Vec3 b) {
        return new Vec3(a.x - b.x, a.y - b.y, a.z - b.z);
    }

    private static double len(Quat q) {
        return Math.sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z);
    }

    private static void checkVec(Vec3 v, double x, double y, double z, String what) {
        checkClose(v.x, x, 1e-9, what + ".x");
        checkClose(v.y, y, 1e-9, what + ".y");
        checkClose(v.z, z, 1e-9, what + ".z");
    }

    private static void checkVecExact(Vec3 actual, Vec3 expected, String what) {
        check(Double.doubleToLongBits(actual.x) == Double.doubleToLongBits(expected.x), what + ".x");
        check(Double.doubleToLongBits(actual.y) == Double.doubleToLongBits(expected.y), what + ".y");
        check(Double.doubleToLongBits(actual.z) == Double.doubleToLongBits(expected.z), what + ".z");
    }

    private static void checkQuat(Quat q, double w, double x, double y, double z, String what) {
        checkClose(q.w, w, 1e-9, what + ".w");
        checkClose(q.x, x, 1e-9, what + ".x");
        checkClose(q.y, y, 1e-9, what + ".y");
        checkClose(q.z, z, 1e-9, what + ".z");
    }

    private static void checkQuatClose(Quat actual, Quat expected, double tol, String what) {
        checkClose(actual.w, expected.w, tol, what + ".w");
        checkClose(actual.x, expected.x, tol, what + ".x");
        checkClose(actual.y, expected.y, tol, what + ".y");
        checkClose(actual.z, expected.z, tol, what + ".z");
    }

    private static void checkQuatExact(Quat actual, Quat expected, String what) {
        check(Double.doubleToLongBits(actual.w) == Double.doubleToLongBits(expected.w), what + ".w");
        check(Double.doubleToLongBits(actual.x) == Double.doubleToLongBits(expected.x), what + ".x");
        check(Double.doubleToLongBits(actual.y) == Double.doubleToLongBits(expected.y), what + ".y");
        check(Double.doubleToLongBits(actual.z) == Double.doubleToLongBits(expected.z), what + ".z");
    }

    private static void checkClose(double actual, double expected, double tol, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > tol) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private static void checkTrue(boolean ok, String what) {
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
