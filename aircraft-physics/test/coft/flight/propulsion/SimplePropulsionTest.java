package coft.flight.propulsion;

import coft.flight.aircraft.AircraftState;
import coft.flight.math.Vec3;

import java.util.ArrayList;
import java.util.List;

public final class SimplePropulsionTest {
    private SimplePropulsionTest() {
    }

    public static void main(String[] args) {
        ThrustSource s1 = new ThrustSource("main", 0, 1, 2, 1, 0, 0, 1000);
        check("main".equals(s1.id()), "thrust source id");
        check(s1.rx() == 0 && s1.ry() == 1 && s1.rz() == 2, "thrust source position");
        check(s1.dirX() == 1 && s1.dirY() == 0 && s1.dirZ() == 0, "thrust source direction");
        check(s1.maxThrustN() == 1000, "thrust source max");

        SimplePropulsion single = new SimplePropulsion(s1);
        check(single.sourceCount() == 1 && single.sources().get(0) == s1, "single source count");
        AircraftState state = new AircraftState();
        state.positionNed.set(1, 2, 3);
        state.velocityNed.set(4, 5, 6);
        state.angularVelocityBody.set(0.1, 0.2, 0.3);
        AircraftState before = state.copy();
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        single.addForce(state, 0.5, force, moment);
        checkVec(force, 500, 0, 0, "single half throttle force");
        checkVec(moment, 0, 1000, -500, "single half throttle moment");
        checkStateUnchanged(before, state, "propulsion does not mutate state");

        Vec3 initialForce = new Vec3(1, -2, 3);
        Vec3 initialMoment = new Vec3(4, -5, 6);
        single.addForce(state, 0.5, initialForce, initialMoment);
        checkVec(initialForce, 501, -2, 3, "addForce accumulates force");
        checkVec(initialMoment, 4, 995, -494, "addForce accumulates moment");

        ThrustSource s2 = new ThrustSource("aux", 0, -1, 0, 0, 0, -1, 500);
        SimplePropulsion multi = new SimplePropulsion(s1, s2);
        force.set(0, 0, 0);
        moment.set(0, 0, 0);
        multi.addForce(state, 1.0, force, moment);
        checkVec(force, 1000, 0, -500, "multi source force");
        checkVec(moment, 500, 2000, -1000, "multi source moment");
        check(multi.sourceCount() == 2 && multi.sources().size() == 2, "multi source count");

        force.set(0, 0, 0);
        moment.set(0, 0, 0);
        single.addForce(state, 0.0, force, moment);
        checkVec(force, 0, 0, 0, "zero throttle force");
        checkVec(moment, 0, 0, 0, "zero throttle moment");
        single.addForce(state, -0.5, force, moment);
        checkVec(force, 0, 0, 0, "negative throttle clamps zero");
        single.addForce(state, 1.0, force, moment);
        checkVec(force, 1000, 0, 0, "one throttle force");
        single.addForce(state, 2.0, force, moment);
        checkVec(force, 2000, 0, 0, "over throttle clamps one");

        Vec3 guardForce = new Vec3(7, 8, 9);
        Vec3 guardMoment = new Vec3(10, 11, 12);
        expectFail(() -> single.addForce(state, Double.NaN, guardForce, guardMoment));
        expectFail(() -> single.addForce(state, Double.POSITIVE_INFINITY, guardForce, guardMoment));
        expectFail(() -> single.addForce(state, Double.NEGATIVE_INFINITY, guardForce, guardMoment));
        checkVec(guardForce, 7, 8, 9, "exception leaves force unchanged");
        checkVec(guardMoment, 10, 11, 12, "exception leaves moment unchanged");

        SimplePropulsion emptyVarargs = new SimplePropulsion();
        SimplePropulsion emptyList = new SimplePropulsion(List.of());
        check(emptyVarargs.sourceCount() == 0 && emptyList.sourceCount() == 0, "empty source count");
        check(emptyVarargs.sources().isEmpty() && emptyList.sources().isEmpty(), "empty sources");
        Vec3 keepForce = new Vec3(1, 2, 3);
        Vec3 keepMoment = new Vec3(4, 5, 6);
        emptyVarargs.addForce(state, 1.0, keepForce, keepMoment);
        emptyList.addForce(state, 0.5, keepForce, keepMoment);
        checkVec(keepForce, 1, 2, 3, "empty varargs leaves force");
        checkVec(keepMoment, 4, 5, 6, "empty varargs leaves moment");
        Propulsion.NONE.addForce(state, 1.0, keepForce, keepMoment);
        checkVec(keepForce, 1, 2, 3, "Propulsion.NONE leaves force");
        checkVec(keepMoment, 4, 5, 6, "Propulsion.NONE leaves moment");

        List<ThrustSource> mutable = new ArrayList<>();
        mutable.add(s1);
        SimplePropulsion fromList = new SimplePropulsion(mutable);
        mutable.clear();
        check(fromList.sourceCount() == 1 && fromList.sources().get(0) == s1, "list defensive copy");
        expectUnsupported(() -> fromList.sources().add(s1));
        expectUnsupported(() -> fromList.sources().clear());

        ThrustSource[] array = {s1};
        SimplePropulsion fromArray = new SimplePropulsion(array);
        array[0] = s2;
        check(fromArray.sourceCount() == 1 && fromArray.sources().get(0) == s1, "varargs defensive copy");

        expectFail(() -> new SimplePropulsion((ThrustSource[]) null));
        expectFail(() -> new SimplePropulsion((List<ThrustSource>) null));
        expectFail(() -> new SimplePropulsion(s1, null));
        List<ThrustSource> nullElement = new ArrayList<>();
        nullElement.add(null);
        expectFail(() -> new SimplePropulsion(nullElement));

        expectFail(() -> new ThrustSource(" ", 0, 0, 0, 1, 0, 0, 1));
        expectFail(() -> new ThrustSource(null, 0, 0, 0, 1, 0, 0, 1));
        expectFail(() -> new ThrustSource("x", Double.NaN, 0, 0, 1, 0, 0, 1));
        expectFail(() -> new ThrustSource("x", 0, Double.POSITIVE_INFINITY, 0, 1, 0, 0, 1));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, Double.NaN, 0, 0, 1));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 0, 0, 0, 1));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 1, 0, 0.1, 1));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 1, 0, 0, 0));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 1, 0, 0, -1));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 1, 0, 0, Double.NaN));
        expectFail(() -> new ThrustSource("x", 0, 0, 0, 1, 0, 0, Double.POSITIVE_INFINITY));

        System.out.println("SimplePropulsionTest OK");
    }

    private static void checkStateUnchanged(AircraftState before, AircraftState after, String what) {
        checkClose(before.positionNed.x, after.positionNed.x, what + " position.x");
        checkClose(before.positionNed.y, after.positionNed.y, what + " position.y");
        checkClose(before.positionNed.z, after.positionNed.z, what + " position.z");
        checkClose(before.velocityNed.x, after.velocityNed.x, what + " velocity.x");
        checkClose(before.velocityNed.y, after.velocityNed.y, what + " velocity.y");
        checkClose(before.velocityNed.z, after.velocityNed.z, what + " velocity.z");
        checkClose(before.angularVelocityBody.x, after.angularVelocityBody.x, what + " omega.x");
        checkClose(before.angularVelocityBody.y, after.angularVelocityBody.y, what + " omega.y");
        checkClose(before.angularVelocityBody.z, after.angularVelocityBody.z, what + " omega.z");
    }

    private static void checkVec(Vec3 v, double x, double y, double z, String what) {
        checkClose(v.x, x, what + ".x");
        checkClose(v.y, y, what + ".y");
        checkClose(v.z, z, what + ".z");
    }

    private static void checkClose(double actual, double expected, String what) {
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

    private static void expectUnsupported(Runnable action) {
        try {
            action.run();
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected UnsupportedOperationException");
    }
}
