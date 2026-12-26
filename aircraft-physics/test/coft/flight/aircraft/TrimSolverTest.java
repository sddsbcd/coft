package coft.flight.aircraft;

import coft.flight.aero.AeroCell;
import coft.flight.aero.AeroSolver;
import coft.flight.aero.AeroSurface;
import coft.flight.aero.AeroTable;
import coft.flight.aero.AeroTables;
import coft.flight.aero.ControlDeflections;
import coft.flight.atmosphere.ConstantAtmosphere;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.PilotCommand;
import coft.flight.io.AircraftPackage;
import coft.flight.math.Quat;
import coft.flight.math.Vec3;
import coft.flight.propulsion.Propulsion;
import coft.flight.propulsion.ThrustSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class TrimSolverTest {
    private TrimSolverTest() {
    }

    private static final Path FIXTURE = Path.of("test", "fixtures", "test_pack");

    public static void main(String[] args) throws Exception {
        testKnownConvergenceAndResiduals();
        testApplyToStateAndEquilibrium();
        testThrustLimitedBoundary();
        testGuessPreservationAndSingleSeed();
        testNoEngineSynthetic();
        testMissingAxesWithEngineSynthetic();
        testValidation();

        System.out.println("TrimSolverTest OK");
    }

    private static void testKnownConvergenceAndResiduals() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        TrimSolver trim = new TrimSolver(aero, pkg.spec);

        TrimResult hi = trim.solve(2000, 40);
        check(hi.converged(), "2000m/40m/s converges");
        check(hi.forceResidualRel() <= 1e-6, "2000m force residual <= 1e-6");
        check(hi.momentResidualRel() <= 1e-6, "2000m moment residual <= 1e-6");
        check(hi.iterations() > 0, "2000m iterations positive");
        checkClose(hi.altitudeM(), 2000, 0, "2000m altitude field");
        checkClose(hi.speedMps(), 40, 0, "2000m speed field");
        checkClose(hi.angleOfAttackRad(), 0.07066003, 2e-4, "2000m alpha");
        checkClose(hi.command().pitch(), -0.02586136, 2e-4, "2000m pitch command");
        checkClose(hi.command().throttle(), 0.89020937, 2e-4, "2000m throttle");
        checkClose(hi.command().roll(), 0, 0, "2000m roll");
        checkClose(hi.command().yaw(), 0, 0, "2000m yaw");
        checkClose(hi.command().flap(), 0, 0, "2000m flap");
        checkClose(hi.command().gear(), 0, 0, "2000m gear");

        TrimResult sea = trim.solve(0, 30);
        check(sea.converged(), "0m/30m/s converges");
        check(sea.forceResidualRel() <= 1e-6, "0m force residual <= 1e-6");
        check(sea.momentResidualRel() <= 1e-6, "0m moment residual <= 1e-6");
        checkClose(sea.angleOfAttackRad(), 0.15264380, 2e-4, "0m/30m/s alpha");
        checkClose(sea.command().pitch(), -0.24922475, 2e-4, "0m/30m/s pitch");
        checkClose(sea.command().throttle(), 0.79280364, 2e-4, "0m/30m/s throttle");

        TrimResult repeat = trim.solve(2000, 40);
        checkClose(repeat.angleOfAttackRad(), hi.angleOfAttackRad(), 1e-12, "repeat alpha deterministic");
        checkClose(repeat.command().throttle(), hi.command().throttle(), 1e-12, "repeat throttle deterministic");
    }

    private static void testApplyToStateAndEquilibrium() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        TrimSolver trim = new TrimSolver(aero, pkg.spec);
        TrimResult result = trim.solve(2000, 40);
        check(result.converged(), "applyToState source converged");

        AircraftState state = new AircraftState();
        state.positionNed.set(99, -98, 97);
        state.velocityNed.set(-1, -2, -3);
        state.attitude.set(0.1, 0.2, 0.3, 0.4);
        state.angularVelocityBody.set(5, 6, 7);
        trim.applyToState(result, state);

        checkClose(state.positionNed.x, 0, 0, "apply position x");
        checkClose(state.positionNed.y, 0, 0, "apply position y");
        checkClose(state.positionNed.z, -2000, 0, "apply position z");
        checkClose(state.velocityNed.x, 40, 0, "apply velocity x");
        checkClose(state.velocityNed.y, 0, 0, "apply velocity y");
        checkClose(state.velocityNed.z, 0, 0, "apply velocity z");
        checkClose(state.angularVelocityBody.x, 0, 0, "apply omega x");
        checkClose(state.angularVelocityBody.y, 0, 0, "apply omega y");
        checkClose(state.angularVelocityBody.z, 0, 0, "apply omega z");
        Quat expectedAttitude = new Quat().setFromAxisAngle(new Vec3(0, 1, 0), result.angleOfAttackRad());
        checkClose(state.attitude.w, expectedAttitude.w, 1e-12, "apply attitude w");
        checkClose(state.attitude.x, expectedAttitude.x, 1e-12, "apply attitude x");
        checkClose(state.attitude.y, expectedAttitude.y, 1e-12, "apply attitude y");
        checkClose(state.attitude.z, expectedAttitude.z, 1e-12, "apply attitude z");

        ControlDeflections deflections = id -> {
            for (ControlSurfaceSpec spec : pkg.spec.controls()) {
                if (spec.id().equals(id)) {
                    return spec.targetRad(result.command().axisValue(spec.axis()));
                }
            }
            throw new IllegalArgumentException("unknown control " + id);
        };
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        aero.solve(state, null, deflections, force, moment);
        Propulsion propulsion = pkg.spec.newPropulsion();
        propulsion.addForce(state, result.command().throttle(), force, moment);
        double weight = pkg.spec.massKg() * RigidBody6Dof.STANDARD_GRAVITY_MPS2;
        Vec3 gravity = new Vec3(0, 0, weight);
        state.attitude.rotateInverse(gravity);
        force.add(gravity);

        double forceRel = force.length() / weight;
        double momentRel = moment.length() / weight;
        checkClose(forceRel, result.forceResidualRel(), 1e-9, "manual force residual matches");
        checkClose(momentRel, result.momentResidualRel(), 1e-9, "manual moment residual matches");
        check(forceRel <= 1e-6, "manual equilibrium force residual <= 1e-6");
        check(momentRel <= 1e-6, "manual equilibrium moment residual <= 1e-6");
    }

    private static void testThrustLimitedBoundary() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        TrimSolver trim = new TrimSolver(aero, pkg.spec);

        TrimResult limited = trim.solve(1000, 60);
        check(!limited.converged(), "1000m/60m/s cannot trim with fixture thrust");
        checkClose(limited.command().throttle(), 1.0, 1e-12, "throttle saturates at 1");
        check(limited.forceResidualRel() > 1e-3, "thrust-limited force residual is visible");
        check(Double.isFinite(limited.momentResidualRel()) && limited.momentResidualRel() >= 0,
                "thrust-limited moment residual finite");
        check(limited.angleOfAttackRad() >= -1.5 && limited.angleOfAttackRad() <= 1.5,
                "thrust-limited alpha in bounds");
        check(limited.command().pitch() >= -1 && limited.command().pitch() <= 1,
                "thrust-limited pitch in [-1,1]");
        check(limited.iterations() > 0, "thrust-limited reports iterations");
    }

    private static void testGuessPreservationAndSingleSeed() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        TrimSolver trim = new TrimSolver(aero, pkg.spec);
        PilotCommand guess = new PilotCommand(0.6, 0.3, -0.4, 0.2, 0.7, 0.8);

        TrimResult multi = trim.solve(2000, 40, guess);
        check(multi.converged(), "guess-based multi-seed converges");
        check(multi.forceResidualRel() <= 1e-6 && multi.momentResidualRel() <= 1e-6,
                "guess-based residuals <= 1e-6");
        checkClose(multi.command().pitch(), -0.02586136, 2e-4, "PITCH axis solved");
        checkClose(multi.command().throttle(), 0.89020937, 2e-4, "throttle solved");
        checkClose(multi.command().roll(), 0.3, 0, "unmodeled roll preserved");
        checkClose(multi.command().yaw(), -0.4, 0, "unmodeled yaw preserved");
        checkClose(multi.command().flap(), 0.7, 0, "flap preserved");
        checkClose(multi.command().gear(), 0.8, 0, "gear preserved");

        TrimResult single = trim.solve(2000, 40, 0.05, guess);
        check(single.converged(), "single-seed converges from 0.05");
        check(single.forceResidualRel() <= 1e-6 && single.momentResidualRel() <= 1e-6,
                "single-seed residuals <= 1e-6");
        checkClose(single.angleOfAttackRad(), 0.07066003, 2e-4, "single-seed alpha");
        checkClose(single.command().roll(), 0.3, 0, "single-seed roll preserved");
        checkClose(single.command().yaw(), -0.4, 0, "single-seed yaw preserved");
        checkClose(single.command().flap(), 0.7, 0, "single-seed flap preserved");
        checkClose(single.command().gear(), 0.8, 0, "single-seed gear preserved");
    }

    private static void testNoEngineSynthetic() {
        ConstantAtmosphere atm = ConstantAtmosphere.SEA_LEVEL;
        double cl = 0.5;
        double area = 32.0;
        AircraftSpec spec = new AircraftSpec(new MassProperties(1100, 1500, 2000, 3000, 0, 0, 0),
                List.of(), List.of());
        AeroSurface surface = symmetricWingSurface(cl, 0.0);
        AeroSolver aero = new AeroSolver(surface, symmetricTables(cl, 0.0), atm);
        TrimSolver trim = new TrimSolver(aero, spec);

        double weight = spec.massKg() * RigidBody6Dof.STANDARD_GRAVITY_MPS2;
        double speed = Math.sqrt(2.0 * weight / (atm.density(0.0) * area * cl));
        PilotCommand guess = new PilotCommand(0.2, 0.3, -0.1, 0.35, 0.6, 0.7);
        TrimResult result = trim.solve(0.0, speed, guess);
        check(result.converged(), "no-engine glide equilibrium converges");
        check(result.forceResidualRel() <= 1e-6, "no-engine force residual <= 1e-6");
        check(result.momentResidualRel() <= 1e-6, "no-engine moment residual <= 1e-6");
        checkClose(result.command().throttle(), 0.35, 0, "no-engine preserves throttle guess");
        checkClose(result.command().pitch(), 0.2, 0, "no-engine preserves PITCH guess");
        checkClose(result.command().roll(), 0.3, 0, "no-engine preserves roll guess");
        checkClose(result.command().yaw(), -0.1, 0, "no-engine preserves yaw guess");
        checkClose(result.command().flap(), 0.6, 0, "no-engine preserves flap guess");
        checkClose(result.command().gear(), 0.7, 0, "no-engine preserves gear guess");
    }

    private static void testMissingAxesWithEngineSynthetic() {
        ConstantAtmosphere atm = ConstantAtmosphere.SEA_LEVEL;
        double cl = 0.5;
        double cd = 0.05;
        double area = 32.0;
        double maxThrust = 3000.0;
        AircraftSpec spec = new AircraftSpec(new MassProperties(1100, 1500, 2000, 3000, 0, 0, 0),
                List.of(new ThrustSource("prop", 0, 0, 0, 1, 0, 0, maxThrust)), List.of());
        AeroSurface surface = symmetricWingSurface(cl, cd);
        AeroSolver aero = new AeroSolver(surface, symmetricTables(cl, cd), atm);
        TrimSolver trim = new TrimSolver(aero, spec);

        double weight = spec.massKg() * RigidBody6Dof.STANDARD_GRAVITY_MPS2;
        double speed = Math.sqrt(2.0 * weight / (atm.density(0.0) * area * cl));
        double q = 0.5 * atm.density(0.0) * speed * speed;
        double expectedThrottle = (q * area * cd) / maxThrust;
        PilotCommand guess = new PilotCommand(0.4, -0.3, 0.2, 0.1, 0.5, 0.6);
        TrimResult result = trim.solve(0.0, speed, guess);
        check(result.converged(), "missing control axes still converge with throttle");
        check(result.forceResidualRel() <= 1e-6, "missing-axis force residual <= 1e-6");
        check(result.momentResidualRel() <= 1e-6, "missing-axis moment residual <= 1e-6");
        checkClose(result.command().throttle(), expectedThrottle, 2e-4, "throttle balances drag");
        checkClose(result.command().pitch(), 0.4, 0, "missing PITCH preserves guess");
        checkClose(result.command().roll(), -0.3, 0, "missing ROLL preserves guess");
        checkClose(result.command().yaw(), 0.2, 0, "missing YAW preserves guess");
        checkClose(result.command().flap(), 0.5, 0, "missing FLAP preserves guess");
        checkClose(result.command().gear(), 0.6, 0, "missing GEAR preserves guess");
    }

    private static void testValidation() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        TrimSolver trim = new TrimSolver(aero, pkg.spec);
        expectIllegal(() -> trim.solve(Double.NaN, 40));
        expectIllegal(() -> trim.solve(Double.POSITIVE_INFINITY, 40));
        expectIllegal(() -> trim.solve(0, 0));
        expectIllegal(() -> trim.solve(0, -1));
        expectIllegal(() -> trim.solve(0, Double.NaN));
        expectIllegal(() -> trim.solve(0, 40, (PilotCommand) null));
        expectIllegal(() -> trim.solve(0, 40, Double.NaN, PilotCommand.NEUTRAL));
        expectIllegal(() -> trim.solve(0, 40, Double.POSITIVE_INFINITY, PilotCommand.NEUTRAL));
    }

    private static AeroSurface symmetricWingSurface(double cl, double cd) {
        AeroCell left = new AeroCell("wing_l", "wing", "t", "wing", "wing",
                0, -1, 0, 16, 2, 4,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0.1,
                null, 1, 1, 0, 0, 0);
        AeroCell right = new AeroCell("wing_r", "wing", "t", "wing", "wing",
                0, 1, 0, 16, 2, 4,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0.1,
                null, 1, 1, 0, 0, 0);
        return new AeroSurface(List.of(left, right), List.of());
    }

    private static AeroTables symmetricTables(double cl, double cd) {
        AeroTable table = new AeroTable(new double[] {-0.5, 0.5},
                new double[] {cl, cl}, new double[] {cd, cd}, new double[] {0, 0});
        return new AeroTables(Map.of("t", table));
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

    private static void expectIllegal(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
