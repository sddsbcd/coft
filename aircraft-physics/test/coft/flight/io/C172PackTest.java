package coft.flight.io;

import coft.flight.aero.AeroBlocker;
import coft.flight.aero.AeroCell;
import coft.flight.aero.AeroSolver;
import coft.flight.aero.AeroSurface;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.aircraft.AircraftSpec;
import coft.flight.aircraft.AircraftState;
import coft.flight.aircraft.TrimResult;
import coft.flight.aircraft.TrimSolver;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.ControlAxis;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.FlightControlSystem;
import coft.flight.controls.PilotCommand;
import coft.flight.math.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

public final class C172PackTest {
    private C172PackTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");

    public static void main(String[] args) throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        testMetadata(pkg);
        testSpecification(pkg.spec);
        testSurfaceAndSparsity(pkg.surface);
        testControlSigns(pkg);
        testTrimAndClosedLoop(pkg);

        System.out.println("C172PackTest OK");
    }

    private static void testMetadata(AircraftPackage pkg) {
        check("c172".equals(pkg.id), "package id is c172");
        check("aircraft".equalsIgnoreCase(pkg.manifest.get("kind")), "manifest kind aircraft");
        check(pkg.name != null && !pkg.name.isBlank(), "manifest name present");
        Path readme = pkg.dir.resolve("README.md");
        check(Files.isRegularFile(readme), "README.md exists");
        try {
            String text = Files.readString(readme);
            check(text.length() > 500, "README describes sources and limits");
            check(text.toLowerCase().contains("p0"), "README marks P0 estimates");
            check(text.toLowerCase().contains("jsbsim")
                    || text.toLowerCase().contains("source"), "README names references");
        } catch (Exception e) {
            throw new AssertionError("cannot read C172 README: " + e.getMessage());
        }
    }

    private static void testSpecification(AircraftSpec spec) {
        check(spec.massKg() >= 600 && spec.massKg() <= 1500, "C172 mass in plausible range");
        check(Math.abs(spec.massKg() - 1043) <= 100, "C172 mass near typical loaded weight");
        check(spec.engines().size() == 1, "one engine");
        check(spec.engines().get(0).maxThrustN() > 0, "engine max thrust positive");
        Set<ControlAxis> axes = EnumSet.noneOf(ControlAxis.class);
        for (ControlSurfaceSpec control : spec.controls()) {
            axes.add(control.axis());
        }
        check(axes.contains(ControlAxis.PITCH), "PITCH control axis present");
        check(axes.contains(ControlAxis.ROLL), "ROLL control axis present");
        check(axes.contains(ControlAxis.YAW), "YAW control axis present");
    }

    private static void testSurfaceAndSparsity(AeroSurface surface) {
        int cells = surface.cellCount();
        int blockers = surface.blockerCount();
        check(cells >= 8 && cells <= 64, "C172 cell count within P0 budget: " + cells);
        check(blockers >= 1 && blockers <= 16,
                "C172 blocker count within P0 budget: " + blockers);

        Set<String> ids = new HashSet<>();
        double wingArea = 0;
        double leftArea = 0;
        double rightArea = 0;
        int leftCount = 0;
        int rightCount = 0;
        Set<String> usedControls = new HashSet<>();
        for (AeroCell cell : surface.cells()) {
            check(ids.add(cell.id()), "unique cell id: " + cell.id());
            wingArea += "wing".equals(cell.group()) ? cell.area() : 0;
            if (cell.ry() < 0) {
                leftArea += cell.area();
                leftCount++;
            } else if (cell.ry() > 0) {
                rightArea += cell.area();
                rightCount++;
            }
            if (cell.controlId() != null) {
                usedControls.add(cell.controlId());
            }
            check(Double.isFinite(cell.rx()) && Double.isFinite(cell.ry()) && Double.isFinite(cell.rz()),
                    "finite cell center: " + cell.id());
            check(cell.area() > 0 && cell.chord() > 0 && cell.span() > 0,
                    "positive geometry: " + cell.id());
        }
        for (AeroBlocker blocker : surface.blockers()) {
            check(ids.add(blocker.id()), "unique blocker id: " + blocker.id());
        }
        check(usedControls.contains("elevator"), "elevator binds cells");
        check(usedControls.contains("aileron"), "aileron binds cells");
        check(usedControls.contains("rudder"), "rudder binds cells");

        check(Math.abs(wingArea - 16.2) <= 0.5, "wing area near 16.2 m2: " + wingArea);
        check(leftCount == rightCount, "left/right cell counts mirror");
        check(Math.abs(leftArea - rightArea) <= 1e-6 * Math.max(1, leftArea),
                "left/right areas mirror: " + leftArea + " vs " + rightArea);

        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.wakePairCount() > 0, "C172 has wake pairs");
        check(wake.wakePairCount() <= 300, "wake pairs within P0 sparsity budget: "
                + wake.wakePairCount());
        check(wake.shadowPairCount() <= 128, "shadow pairs within P0 sparsity budget: "
                + wake.shadowPairCount());
        check(wake.wakePairCount() < cells * (cells - 1), "wake pair list is sparse");
    }

    private static void testControlSigns(AircraftPackage pkg) {
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD);
        AircraftState state = new AircraftState();
        state.positionNed.set(0, 0, -2000);
        state.velocityNed.set(40, 0, 0);
        FlightControlSystem fcs = pkg.spec.newControlSystem();
        Vec3 baseForce = new Vec3();
        Vec3 baseMoment = new Vec3();
        fcs.snapToCommand(PilotCommand.NEUTRAL);
        aero.solve(state, null, fcs, baseForce, baseMoment);

        fcs.snapToCommand(new PilotCommand(1, 0, 0, 0, 0, 0));
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        aero.solve(state, null, fcs, force, moment);
        check(moment.y > baseMoment.y + 1e-6, "positive elevator gives nose-up pitch moment");

        fcs.snapToCommand(new PilotCommand(0, 1, 0, 0, 0, 0));
        aero.solve(state, null, fcs, force, moment);
        check(moment.x > baseMoment.x + 1e-6, "positive aileron rolls right (+Mx)");

        fcs.snapToCommand(new PilotCommand(0, 0, 1, 0, 0, 0));
        aero.solve(state, null, fcs, force, moment);
        check(moment.z > baseMoment.z + 1e-6, "positive rudder yaws right (+Mz)");
    }

    private static void testTrimAndClosedLoop(AircraftPackage pkg) {
        SimpleWakeModel wake = new SimpleWakeModel(pkg.surface);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD, wake);
        TrimSolver trimSolver = new TrimSolver(aero, pkg.spec);
        TrimResult trim = trimSolver.solve(2000, 40);
        check(trim.converged(), "C172 trims at 2000m/40m/s");
        check(trim.forceResidualRel() <= 1e-6, "C172 trim force residual <= 1e-6");
        check(trim.momentResidualRel() <= 1e-6, "C172 trim moment residual <= 1e-6");
        check(trim.angleOfAttackRad() > -0.2 && trim.angleOfAttackRad() < 0.3,
                "C172 trim alpha plausible");
        PilotCommand command = trim.command();
        check(command.throttle() > 0.05 && command.throttle() < 1.0,
                "C172 trim throttle interior");
        check(Math.abs(command.roll()) < 1e-3, "C172 symmetric trim roll near zero");
        check(Math.abs(command.yaw()) < 1e-3, "C172 symmetric trim yaw near zero");
        for (ControlSurfaceSpec control : pkg.spec.controls()) {
            double deflection = control.targetRad(command.axisValue(control.axis()));
            check(deflection >= control.minRad() && deflection <= control.maxRad(),
                    "trim deflection within limits: " + control.id());
        }

        AircraftState trimState = new AircraftState();
        trimSolver.applyToState(trim, trimState);
        AircraftSimulation sim = new AircraftSimulation(aero, pkg.spec);
        sim.reset();
        sim.setState(trimState);
        sim.snapControlsToCommand(command);
        for (ControlSurfaceSpec control : pkg.spec.controls()) {
            double expected = control.targetRad(command.axisValue(control.axis()));
            checkClose(sim.controlDeflectionRad(control.id()), expected, 1e-15,
                    "snap sets control target: " + control.id());
        }
        sim.step(command);
        check(sim.tick() == 1, "C172 closed-loop tick advances");
        check(finite(sim.state()), "C172 closed-loop state finite");
    }

    private static boolean finite(AircraftState s) {
        return Double.isFinite(s.positionNed.x) && Double.isFinite(s.positionNed.y)
                && Double.isFinite(s.positionNed.z) && Double.isFinite(s.velocityNed.x)
                && Double.isFinite(s.velocityNed.y) && Double.isFinite(s.velocityNed.z)
                && Double.isFinite(s.attitude.w) && Double.isFinite(s.attitude.x)
                && Double.isFinite(s.attitude.y) && Double.isFinite(s.attitude.z)
                && Double.isFinite(s.angularVelocityBody.x)
                && Double.isFinite(s.angularVelocityBody.y)
                && Double.isFinite(s.angularVelocityBody.z);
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
}
