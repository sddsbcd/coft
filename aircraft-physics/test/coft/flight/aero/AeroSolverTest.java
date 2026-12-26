package coft.flight.aero;

import coft.flight.aircraft.AircraftState;
import coft.flight.atmosphere.ConstantAtmosphere;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.math.Vec3;

import java.util.List;
import java.util.Map;

public final class AeroSolverTest {
    private AeroSolverTest() {
    }

    private static final ConstantAtmosphere ATM = ConstantAtmosphere.SEA_LEVEL;
    private static final double RHO = 1.225;

    public static void main(String[] args) {
        testSingleWingAndOutputs();
        testAlphaAndAltitude();
        testMomentAndOffset();
        testCmMoment();
        testControls();
        testWindAndDegenerateFlow();
        testWake();
        testBlockers();
        testCellBlockerCombined();
        testSymmetry();
        testConstructorValidation();

        System.out.println("AeroSolverTest OK");
    }

    private static void testSingleWingAndOutputs() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSolver solver = solver(cell, constTable(0.5, 0.1, 0.0));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        state.positionNed.set(4, -3, -100);
        AircraftState before = state.copy();
        Vec3 force = new Vec3(99, 99, 99);
        Vec3 moment = new Vec3(99, 99, 99);
        solver.solve(state, null, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "single wing force");
        checkVec(moment, 0, 0, 0, 1e-9, "single wing moment");
        checkStateUnchanged(before, state, "solve does not mutate state");

        Vec3 force2 = new Vec3();
        Vec3 moment2 = new Vec3();
        solver.solve(state, new Vec3(0, 0, 0), ControlDeflections.NONE, force2, moment2);
        checkVec(force2, -12.25, 0, -61.25, 1e-9, "explicit zero wind force");
        checkVec(moment2, 0, 0, 0, 1e-9, "explicit zero wind moment");
        solver.solve(state, ControlDeflections.NONE, force2, moment2);
        checkVec(force2, -12.25, 0, -61.25, 1e-9, "3-arg solve wrapper force");
    }

    private static void testAlphaAndAltitude() {
        AeroTable liftOnly = new AeroTable(new double[] {-0.5, 0.5},
                new double[] {-0.5, 0.5}, new double[] {0.0, 0.0}, new double[] {0.0, 0.0});
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSolver solver = solver(cell, liftOnly);
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 2);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        solver.solve(state, ControlDeflections.NONE, force, moment);
        double alpha = Math.atan2(2.0, 10.0);
        double qA = 0.5 * RHO * (10.0 * 10.0 + 2.0 * 2.0) * 2.0;
        double lift = qA * alpha;
        double root = Math.sqrt(104.0);
        checkClose(force.x, lift * (2.0 / root), 1e-9, "nonzero alpha force x");
        checkClose(force.z, -lift * (10.0 / root), 1e-9, "nonzero alpha force z");
        checkClose(force.dot(state.velocityNed), 0.0, 1e-9, "lift-only force perpendicular to flow");

        AeroSolver isaSolver = new AeroSolver(new AeroSurface(List.of(cell), List.of()),
                tables("t", constTable(0.5, 0.1, 0.0)), IsaAtmosphere.STANDARD);
        AircraftState altitude = new AircraftState();
        altitude.positionNed.set(0, 0, -10000);
        altitude.velocityNed.set(10, 0, 0);
        isaSolver.solve(altitude, ControlDeflections.NONE, force, moment);
        double altitudeQA = 0.5 * IsaAtmosphere.STANDARD.density(10000.0) * 100.0 * 2.0;
        checkClose(force.x, -altitudeQA * 0.1, 1e-9, "ISA altitude density force x");
        checkClose(force.z, -altitudeQA * 0.5, 1e-9, "ISA altitude density force z");
    }

    private static void testMomentAndOffset() {
        AeroCell cell = wing("wing", 0, 0, 1.0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 1.0);
        AeroSolver solver = solver(cell, constTable(0.5, 0.1, 0.0));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        solver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "offset wing force");
        checkVec(moment, 0, -24.5, 0, 1e-9, "r + forceOffset moment");
    }

    private static void testCmMoment() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSolver solver = solver(cell, constTable(0.5, 0.1, 0.2));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        solver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "cm wing force");
        checkVec(moment, 0, 36.75, 0, 1e-9, "cm moment along spanAxis");
    }

    private static void testControls() {
        AeroTable linear = linearTable();
        AeroTables tables = tables("lin", linear);
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);

        AeroCell posCell = wing("elev", 0, 0, 0, 2.0, 1.5, "lin", "elevator", 1.0, 2.0, 0, 0, 0);
        AeroSolver posSolver = new AeroSolver(new AeroSurface(List.of(posCell), List.of()), tables, ATM);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        posSolver.solve(state, id -> id.equals("elevator") ? 0.05 : 0.0, force, moment);
        checkVec(force, -12.25, 0, -12.25, 1e-9, "positive deflection sign/gain");
        checkVec(moment, 0, 0, 0, 1e-9, "control no moment at CG");

        posSolver.solve(state, id -> id.equals("elevator") ? -0.05 : 0.0, force, moment);
        checkVec(force, -12.25, 0, 12.25, 1e-9, "negative deflection reverses lift");
        posSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, 0, 1e-9, "NONE is baseline");

        AeroCell negCell = wing("elev", 0, 0, 0, 2.0, 1.5, "lin", "elevator", -1.0, 1.0, 0, 0, 0);
        AeroSolver negSolver = new AeroSolver(new AeroSurface(List.of(negCell), List.of()), tables, ATM);
        negSolver.solve(state, id -> 0.1, force, moment);
        checkVec(force, -12.25, 0, 12.25, 1e-9, "negative controlSign");

        AeroCell unbound = wing("wing", 0, 0, 0, 2.0, 1.5, "lin", null, 1, 1, 0, 0, 0);
        AeroSolver unboundSolver = new AeroSolver(new AeroSurface(List.of(unbound), List.of()), tables, ATM);
        unboundSolver.solve(state, id -> {
            throw new AssertionError("controls called for unbound cell: " + id);
        }, force, moment);
        checkVec(force, -12.25, 0, 0, 1e-9, "unbound cell ignores controls");
    }

    private static void testWindAndDegenerateFlow() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSolver solver = solver(cell, constTable(0.5, 0.1, 0.0));

        AircraftState yaw = new AircraftState();
        yaw.attitude.setFromAxisAngle(new Vec3(0, 0, 1), Math.PI / 2.0);
        yaw.velocityNed.set(0, 10, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        solver.solve(yaw, new Vec3(0, 10, 0), ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, 0, 1e-9, "world wind cancels rotated airspeed force");
        checkVec(moment, 0, 0, 0, 1e-9, "world wind cancels rotated airspeed moment");
        solver.solve(yaw, new Vec3(0, 0, 0), ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "yawed wing without wind");

        AircraftState still = new AircraftState();
        still.velocityNed.set(0, 0, 0);
        solver.solve(still, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, 0, 1e-9, "zero flow force");
        still.velocityNed.set(1e-9, 0, 0);
        solver.solve(still, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, 0, 1e-9, "threshold zero flow force");

        AircraftState spanFlow = new AircraftState();
        spanFlow.velocityNed.set(0, 10, 0);
        solver.solve(spanFlow, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, -12.25, 0, 1e-9, "pure span flow drag only");
        checkVec(moment, 0, 0, 0, 1e-9, "pure span flow no moment");

        AircraftState normalFlow = new AircraftState();
        normalFlow.velocityNed.set(0, 0, 10);
        solver.solve(normalFlow, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, -12.25, 1e-9, "pure normal flow drag only");
        checkVec(moment, 0, 0, 0, 1e-9, "pure normal flow no moment");
    }

    private static void testWake() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSurface surface = new AeroSurface(List.of(cell), List.of());
        AeroTables tables = tables("t", constTable(0.5, 0.1, 0.0));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);

        double[][] seenVelocity = new double[1][];
        double[][] seenLift = new double[1][];
        double[][] seenQ = new double[1][];
        double[][] seenDelta = new double[1][];
        double[][] seenScale = new double[1][];
        WakeModel scaleWake = (st, sf, baseVel, baseLift, baseQ, deltaVel, scale) -> {
            seenVelocity[0] = baseVel.clone();
            seenLift[0] = baseLift.clone();
            seenQ[0] = baseQ.clone();
            seenDelta[0] = deltaVel.clone();
            seenScale[0] = scale.clone();
            scale[0] = 0.25;
            return true;
        };
        AeroSolver scaleSolver = new AeroSolver(surface, tables, ATM, scaleWake);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        scaleSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -3.0625, 0, -15.3125, 1e-9, "wake q scale force");
        checkVec(moment, 0, 0, 0, 1e-9, "wake q scale moment");
        checkVec3(seenVelocity[0], 10, 0, 0, "wake base velocity");
        checkVec3(seenLift[0], 0, 0, -61.25, "wake base lift");
        checkClose(seenQ[0][0], 61.25, 1e-9, "wake base q");
        checkVec3(seenDelta[0], 0, 0, 0, "wake delta initially zero");
        checkClose(seenScale[0][0], 1.0, 0, "wake scale initially one");

        WakeModel deltaWake = (st, sf, baseVel, baseLift, baseQ, deltaVel, scale) -> {
            deltaVel[0] = 10.0;
            return true;
        };
        AeroSolver deltaSolver = new AeroSolver(surface, tables, ATM, deltaWake);
        deltaSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -49, 0, -245, 1e-9, "wake delta velocity force");

        WakeModel falseWake = (st, sf, baseVel, baseLift, baseQ, deltaVel, scale) -> {
            deltaVel[0] = 999;
            deltaVel[1] = 999;
            deltaVel[2] = 999;
            scale[0] = 0;
            return false;
        };
        AeroSolver falseSolver = new AeroSolver(surface, tables, ATM, falseWake);
        falseSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "wake false ignores outputs");
        checkVec(moment, 0, 0, 0, 1e-9, "wake false ignores output moment");

        AeroSolver noneSolver = new AeroSolver(surface, tables, ATM, WakeModel.NONE);
        AeroSolver nullWakeSolver = new AeroSolver(surface, tables, ATM, null);
        noneSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "WakeModel.NONE result");
        nullWakeSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "null wake result");

        int[] resetCalls = {0};
        double[][] resetDelta = new double[1][];
        double[][] resetScale = new double[1][];
        WakeModel resetWake = (st, sf, baseVel, baseLift, baseQ, deltaVel, scale) -> {
            if (resetCalls[0]++ == 0) {
                scale[0] = 0.25;
                deltaVel[0] = 3.0;
                return true;
            }
            resetDelta[0] = deltaVel.clone();
            resetScale[0] = scale.clone();
            return false;
        };
        AeroSolver resetSolver = new AeroSolver(surface, tables, ATM, resetWake);
        resetSolver.solve(state, ControlDeflections.NONE, force, moment);
        resetSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -12.25, 0, -61.25, 1e-9, "wake reuse result");
        checkVec3(resetDelta[0], 0, 0, 0, "wake delta reset on reuse");
        checkClose(resetScale[0][0], 1.0, 0, "wake scale reset on reuse");
        check(resetCalls[0] == 2, "wake called once per solve");
    }

    private static void testBlockers() {
        AeroCell dummy = wing("dummy", 0, 0, 0, 2.0, 1.5, "zero", null, 1, 1, 0, 0, 0);
        AeroTables tables = tables("zero", constTable(0.0, 0.0, 0.0));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();

        AeroBlocker aligned = blocker("box", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 1.0);
        AeroSolver solver = new AeroSolver(new AeroSurface(List.of(dummy), List.of(aligned)), tables, ATM);
        solver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -245, 0, 0, 1e-9, "aligned blocker drag");
        checkVec(moment, 0, 0, 0, 1e-9, "aligned blocker center moment");

        AeroBlocker offset = blocker("box", 0, 1, 0, 1, 1, 1, 1, 0, 0, 0, 1.0);
        AeroSolver offsetSolver = new AeroSolver(new AeroSurface(List.of(dummy), List.of(offset)), tables, ATM);
        offsetSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -245, 0, 0, 1e-9, "offset blocker drag");
        checkVec(moment, 0, 0, 245, 1e-9, "offset blocker center moment");

        double halfAngle = Math.PI / 8.0;
        AeroBlocker rotated = blocker("box", 0, 0, 0, 1, 1, 1,
                Math.cos(halfAngle), 0, 0, Math.sin(halfAngle), 1.0);
        AeroSolver rotatedSolver = new AeroSolver(new AeroSurface(List.of(dummy), List.of(rotated)), tables, ATM);
        rotatedSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -245 * Math.sqrt(2.0), 0, 0, 1e-9, "45deg blocker projected area");
        checkVec(moment, 0, 0, 0, 1e-9, "45deg blocker center moment");

        AeroBlocker noDrag = blocker("box", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0.0);
        AeroSolver noDragSolver = new AeroSolver(new AeroSurface(List.of(dummy), List.of(noDrag)), tables, ATM);
        noDragSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, 0, 1e-9, "cd=0 blocker skipped");

        AircraftState zero = new AircraftState();
        solver.solve(zero, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 0, 0, 1e-9, "blocker zero flow");

        AircraftState spinning = new AircraftState();
        spinning.angularVelocityBody.set(1, 0, 0);
        AeroBlocker arm = blocker("box", 0, 0, 1, 1, 1, 1, 1, 0, 0, 0, 1.0);
        AeroSolver spinSolver = new AeroSolver(new AeroSurface(List.of(dummy), List.of(arm)), tables, ATM);
        spinSolver.solve(spinning, ControlDeflections.NONE, force, moment);
        checkVec(force, 0, 2.45, 0, 1e-9, "blocker rotational flow force");
        checkVec(moment, -2.45, 0, 0, 1e-9, "blocker rotational flow moment");
    }

    private static void testCellBlockerCombined() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroBlocker box = blocker("box", 0, 1, 0, 1, 1, 1, 1, 0, 0, 0, 1.0);
        AeroSurface surface = new AeroSurface(List.of(cell), List.of(box));
        AeroTables tables = tables("t", constTable(0.5, 0.1, 0.0));
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();

        AeroSolver solver = new AeroSolver(surface, tables, ATM);
        solver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -257.25, 0, -61.25, 1e-9, "cell + blocker force");
        checkVec(moment, 0, 0, 245, 1e-9, "cell + blocker moment");

        AeroSolver wakeSolver = new AeroSolver(surface, tables, ATM,
                (st, sf, baseVel, baseLift, baseQ, deltaVel, scale) -> {
                    scale[0] = 0.25;
                    return true;
                });
        wakeSolver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -248.0625, 0, -15.3125, 1e-9, "wake cell + unchanged blocker force");
        checkVec(moment, 0, 0, 245, 1e-9, "wake cell + unchanged blocker moment");
    }

    private static void testSymmetry() {
        AeroCell left = wing("wing_l", 0, -5, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroCell right = wing("wing_r", 0, 5, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0);
        AeroSolver solver = new AeroSolver(new AeroSurface(List.of(left, right), List.of()),
                tables("t", constTable(0.5, 0.1, 0.0)), ATM);
        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        solver.solve(state, ControlDeflections.NONE, force, moment);
        checkVec(force, -24.5, 0, -122.5, 1e-9, "symmetric wing force");
        checkVec(moment, 0, 0, 0, 1e-9, "symmetric wing zero moment");
    }

    private static void testConstructorValidation() {
        AeroCell cell = wing("wing", 0, 0, 0, 2.0, 1.5, "missing", null, 1, 1, 0, 0, 0);
        AeroSurface surface = new AeroSurface(List.of(cell), List.of());
        AeroTables wrongTables = tables("other", constTable(0.5, 0.1, 0.0));
        expectFail(() -> new AeroSolver(surface, wrongTables, ATM));
        AeroSolver ok = new AeroSolver(new AeroSurface(List.of(wing("wing", 0, 0, 0, 2.0, 1.5, "t", null, 1, 1, 0, 0, 0)), List.of()),
                tables("t", constTable(0.5, 0.1, 0.0)), ATM);
        check(ok != null, "valid solver");
    }

    private static AeroSolver solver(AeroCell cell, AeroTable table) {
        return new AeroSolver(new AeroSurface(List.of(cell), List.of()), tables("t", table), ATM);
    }

    private static AeroTables tables(String id, AeroTable table) {
        return new AeroTables(Map.of(id, table));
    }

    private static AeroTable constTable(double cl, double cd, double cm) {
        return new AeroTable(new double[] {-0.5, 0.5},
                new double[] {cl, cl}, new double[] {cd, cd}, new double[] {cm, cm});
    }

    private static AeroTable linearTable() {
        return new AeroTable(new double[] {-0.5, 0.5},
                new double[] {-0.5, 0.5}, new double[] {0.1, 0.1}, new double[] {0.0, 0.0});
    }

    private static AeroCell wing(String id, double rx, double ry, double rz,
                                 double area, double chord, String tableId,
                                 String controlId, double sign, double gain,
                                 double ox, double oy, double oz) {
        return new AeroCell(id, "wing", tableId, "", "",
                rx, ry, rz, area, chord, 1.0,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0.1,
                controlId, sign, gain, ox, oy, oz);
    }

    private static AeroBlocker blocker(String id, double cx, double cy, double cz,
                                       double hx, double hy, double hz,
                                       double qw, double qx, double qy, double qz,
                                       double cd) {
        return new AeroBlocker(id, cx, cy, cz, hx, hy, hz, qw, qx, qy, qz, 0.7, 2.0, cd);
    }

    private static void checkStateUnchanged(AircraftState before, AircraftState after, String what) {
        checkVec(before.positionNed, after.positionNed.x, after.positionNed.y, after.positionNed.z, 0, what + " position");
        checkVec(before.velocityNed, after.velocityNed.x, after.velocityNed.y, after.velocityNed.z, 0, what + " velocity");
        checkVec(before.angularVelocityBody, after.angularVelocityBody.x, after.angularVelocityBody.y,
                after.angularVelocityBody.z, 0, what + " omega");
        checkClose(before.attitude.w, after.attitude.w, 0, what + " qw");
        checkClose(before.attitude.x, after.attitude.x, 0, what + " qx");
        checkClose(before.attitude.y, after.attitude.y, 0, what + " qy");
        checkClose(before.attitude.z, after.attitude.z, 0, what + " qz");
    }

    private static void checkVec(Vec3 v, double x, double y, double z, double tol, String what) {
        checkClose(v.x, x, tol, what + ".x");
        checkClose(v.y, y, tol, what + ".y");
        checkClose(v.z, z, tol, what + ".z");
    }

    private static void checkVec3(double[] actual, double x, double y, double z, String what) {
        checkClose(actual[0], x, 1e-9, what + "[0]");
        checkClose(actual[1], y, 1e-9, what + "[1]");
        checkClose(actual[2], z, 1e-9, what + "[2]");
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

    private static void expectFail(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
