package coft.flight.aircraft;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.FlightControlSystem;
import coft.flight.controls.PilotCommand;
import coft.flight.io.AircraftPackage;
import coft.flight.math.Quat;
import coft.flight.math.Vec3;

import java.nio.file.Path;

public final class AircraftSimulationTest {
    private AircraftSimulationTest() {
    }

    private static final Path FIXTURE = Path.of("test", "fixtures", "test_pack");

    public static void main(String[] args) throws Exception {
        testConstantsAndInitialState();
        testStepValidationAndRateLimit();
        testSnapAndControlHelpers();
        testResetAndSetState();
        testCheckpointBranchingAndBitExactRestore();
        testCheckpointErrors();
        testDeterminismAndDigest();

        System.out.println("AircraftSimulationTest OK");
    }

    private static void testConstantsAndInitialState() throws Exception {
        checkClose(AircraftSimulation.TICK_SEC, 1.0 / 60.0, 0, "TICK_SEC");
        check(AircraftSimulation.SUBSTEPS == 4, "SUBSTEPS = 4");
        checkClose(AircraftSimulation.SUBSTEP_SEC, 1.0 / 240.0, 1e-15, "SUBSTEP_SEC");

        AircraftSimulation sim = newSim();
        check(sim.tick() == 0, "initial tick 0");
        check(sim.controlSurfaceCount() == 1, "fixture has one control surface");
        checkZeroState(sim.state(), "initial state");
        checkClose(sim.controlDeflectionRad("elevator"), 0, 0, "initial elevator zero");
        check(sim.newCheckpoint().controlPositions.length == 1, "checkpoint matches controls");
        check(sim.newCheckpoint().tick == 0, "checkpoint tick default 0");
    }

    private static void testStepValidationAndRateLimit() throws Exception {
        AircraftSimulation sim = newSim();
        expectIllegal(() -> sim.step(null));
        check(sim.tick() == 0, "failed null step does not advance tick");
        checkZeroState(sim.state(), "failed null step leaves state");

        PilotCommand fullPitch = new PilotCommand(1, 0, 0, 0.5, 0, 0);
        sim.step(fullPitch);
        check(sim.tick() == 1, "one tick advances tick");
        double perSubstep = 1.5 / 240.0;
        checkClose(sim.controlDeflectionRad("elevator"), 4.0 * perSubstep, 1e-15,
                "one tick rate-limited elevator");
        check(finite(sim.state()), "state finite after one tick");

        sim.step(fullPitch);
        check(sim.tick() == 2, "second tick advances tick");
        checkClose(sim.controlDeflectionRad("elevator"), 8.0 * perSubstep, 1e-15,
                "two ticks rate-limited elevator");

        sim.step(new PilotCommand(-1, 0, 0, 0.5, 0, 0));
        checkClose(sim.controlDeflectionRad("elevator"), 4.0 * perSubstep, 1e-15,
                "reversing command moves toward negative target");

        sim.reset();
        PilotCommand fullPitchZeroThrottle = new PilotCommand(1, 0, 0, 0, 0, 0);
        for (int i = 0; i < 20; i++) {
            sim.step(fullPitchZeroThrottle);
        }
        checkClose(sim.controlDeflectionRad("elevator"), 0.4, 1e-15,
                "elevator reaches and clamps at target");
        expectIllegal(() -> sim.controlDeflectionRad("unknown"));
        expectIllegal(() -> sim.controlDeflectionRad(""));
    }

    private static void testSnapAndControlHelpers() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AircraftSimulation sim = newSim();
        PilotCommand full = new PilotCommand(1, 0, 0, 0.4, 0, 0);
        sim.snapControlsToCommand(full);
        checkClose(sim.controlDeflectionRad("elevator"), 0.4, 0, "snap sets target directly");
        check(sim.tick() == 0, "snap does not advance tick");
        expectIllegal(() -> sim.snapControlsToCommand(null));

        FlightControlSystem fcs = pkg.spec.newControlSystem();
        fcs.snapToCommand(new PilotCommand(-1, 0, 0, 0, 0, 0));
        checkClose(fcs.deflectionRad("elevator"), -0.4, 0, "FCS snap negative target");
        double[] positions = new double[1];
        fcs.copyPositionsTo(positions);
        checkClose(positions[0], -0.4, 0, "FCS copy positions");
        positions[0] = 0.123;
        checkClose(fcs.deflectionRad("elevator"), -0.4, 0, "copied positions are independent");
        fcs.restorePositions(new double[] {0.2});
        checkClose(fcs.deflectionRad("elevator"), 0.2, 0, "FCS restore positions");
        expectIllegal(() -> fcs.snapToCommand(null));
        expectIllegal(() -> fcs.copyPositionsTo(null));
        expectIllegal(() -> fcs.copyPositionsTo(new double[0]));
        expectIllegal(() -> fcs.restorePositions(null));
        expectIllegal(() -> fcs.restorePositions(new double[0]));
        expectIllegal(() -> fcs.restorePositions(new double[] {Double.NaN}));
        expectIllegal(() -> fcs.restorePositions(new double[] {Double.POSITIVE_INFINITY}));
        checkClose(fcs.deflectionRad("elevator"), 0.2, 0, "failed restore leaves positions unchanged");
    }

    private static void testResetAndSetState() throws Exception {
        AircraftSimulation sim = newSim();
        AircraftState source = new AircraftState();
        source.positionNed.set(1, -2, -1000);
        source.velocityNed.set(40, 1, -2);
        source.attitude.setFromAxisAngle(new Vec3(0, 1, 0), 0.1);
        source.angularVelocityBody.set(0.01, -0.02, 0.03);
        sim.setState(source);
        check(digestState(source) == digestState(sim.state()), "setState copies state");
        check(sim.tick() == 0, "setState does not change tick");
        checkClose(sim.controlDeflectionRad("elevator"), 0, 0, "setState does not change controls");
        source.positionNed.set(9, 9, 9);
        checkClose(sim.state().positionNed.x, 1, 0, "setState defensively copies");

        sim.step(new PilotCommand(0.5, 0.2, -0.3, 0.6, 0.4, 0.1));
        sim.snapControlsToCommand(new PilotCommand(-0.5, 0, 0, 0, 0, 0));
        sim.reset();
        check(sim.tick() == 0, "reset tick");
        checkZeroState(sim.state(), "reset state");
        checkClose(sim.controlDeflectionRad("elevator"), 0, 0, "reset controls");
        expectIllegal(() -> sim.setState(null));
    }

    private static void testCheckpointBranchingAndBitExactRestore() throws Exception {
        AircraftSimulation sim = newSim();
        prepareFlightState(sim);
        PilotCommand[] sequence = commandSequence();
        for (int i = 0; i < 90; i++) {
            sim.step(sequence[i % sequence.length]);
        }
        AircraftCheckpoint saved = sim.newCheckpoint();
        sim.saveCheckpoint(saved);
        long savedDigest = digest(saved);

        for (int i = 0; i < 60; i++) {
            sim.step(sequence[(90 + i) % sequence.length]);
        }
        check(digest(saved) == savedDigest, "saveCheckpoint deep-copies state and controls");

        for (int i = 0; i < 120; i++) {
            sim.step(sequence[(150 + i) % sequence.length]);
        }
        AircraftCheckpoint expected = sim.newCheckpoint();
        sim.saveCheckpoint(expected);

        sim.restoreCheckpoint(saved);
        check(sim.tick() == saved.tick, "restore tick");

        AircraftCheckpoint restoredCopy = sim.newCheckpoint();
        sim.saveCheckpoint(restoredCopy);
        check(digest(restoredCopy) == savedDigest, "restore recreates exact checkpoint bits");
        for (int i = 0; i < 180; i++) {
            sim.step(sequence[(90 + i) % sequence.length]);
        }
        AircraftCheckpoint afterResume = sim.newCheckpoint();
        sim.saveCheckpoint(afterResume);
        check(checkpointBitwiseEquals(expected, afterResume),
                "restored branch resumes bit-exactly");

        AircraftSimulation fresh = newSim();
        fresh.restoreCheckpoint(saved);
        for (int i = 0; i < 180; i++) {
            fresh.step(sequence[(90 + i) % sequence.length]);
        }
        AircraftCheckpoint freshResume = fresh.newCheckpoint();
        fresh.saveCheckpoint(freshResume);
        check(checkpointBitwiseEquals(expected, freshResume),
                "fresh simulation restores and resumes bit-exactly");

        long beforeDigest = digest(freshResume);
        check(digest(freshResume) == beforeDigest, "digest deterministic");
        check(beforeDigest != savedDigest, "continued branch digest differs from checkpoint");
    }

    private static void testCheckpointErrors() throws Exception {
        AircraftSimulation sim = newSim();
        expectIllegal(() -> new AircraftCheckpoint(-1));
        AircraftCheckpoint wrong = new AircraftCheckpoint(0);
        expectIllegal(() -> sim.saveCheckpoint(null));
        expectIllegal(() -> sim.restoreCheckpoint(null));
        expectIllegal(() -> sim.saveCheckpoint(wrong));
        expectIllegal(() -> sim.restoreCheckpoint(wrong));

        AircraftCheckpoint good = sim.newCheckpoint();
        sim.saveCheckpoint(good);
        good.controlPositions[0] = Double.NaN;
        expectIllegal(() -> sim.restoreCheckpoint(good));
        checkClose(sim.controlDeflectionRad("elevator"), 0, 0,
                "invalid checkpoint restore leaves controls unchanged");
        check(sim.tick() == 0, "invalid checkpoint restore leaves tick unchanged");
    }

    private static void testDeterminismAndDigest() throws Exception {
        AircraftSimulation a = newSim();
        AircraftSimulation b = newSim();
        prepareFlightState(a);
        prepareFlightState(b);
        PilotCommand[] sequence = commandSequence();
        for (int i = 0; i < 240; i++) {
            PilotCommand command = sequence[i % sequence.length];
            a.step(command);
            b.step(command);
        }
        AircraftCheckpoint ca = a.newCheckpoint();
        AircraftCheckpoint cb = b.newCheckpoint();
        a.saveCheckpoint(ca);
        b.saveCheckpoint(cb);
        check(checkpointBitwiseEquals(ca, cb), "same input produces bit-identical state");
        long digest = digest(ca);
        check(digest(ca) == digest, "digest stable");

        a.reset();
        b.reset();
        prepareFlightState(a);
        prepareFlightState(b);
        for (int i = 0; i < 240; i++) {
            PilotCommand command = sequence[i % sequence.length];
            a.step(command);
            b.step(command);
        }
        a.saveCheckpoint(ca);
        b.saveCheckpoint(cb);
        check(checkpointBitwiseEquals(ca, cb), "reset and rerun is bit-identical");
    }

    private static AircraftSimulation newSim() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(FIXTURE);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                new SimpleWakeModel(pkg.surface));
        return new AircraftSimulation(aero, pkg.spec);
    }

    private static void prepareFlightState(AircraftSimulation sim) {
        AircraftState state = new AircraftState();
        state.positionNed.set(0, 0, -2000);
        state.velocityNed.set(40, 0, 0);
        state.attitude.setFromAxisAngle(new Vec3(0, 1, 0), 0.07);
        state.angularVelocityBody.set(0.01, 0.02, -0.03);
        sim.setState(state);
    }

    private static PilotCommand[] commandSequence() {
        return new PilotCommand[] {
                new PilotCommand(0.4, 0.0, 0.0, 0.85, 0.0, 0.0),
                new PilotCommand(0.1, 0.0, 0.0, 0.7, 0.0, 0.0),
                new PilotCommand(-0.3, 0.0, 0.0, 0.9, 0.0, 0.0),
                new PilotCommand(0.6, 0.0, 0.0, 0.6, 0.0, 0.0),
                new PilotCommand(0.0, 0.0, 0.0, 1.0, 0.0, 0.0),
                new PilotCommand(-0.5, 0.0, 0.0, 0.5, 0.0, 0.0)
        };
    }

    private static void checkZeroState(AircraftState s, String what) {
        check(s.positionNed.x == 0 && s.positionNed.y == 0 && s.positionNed.z == 0, what + " position");
        check(s.velocityNed.x == 0 && s.velocityNed.y == 0 && s.velocityNed.z == 0, what + " velocity");
        check(s.angularVelocityBody.x == 0 && s.angularVelocityBody.y == 0
                && s.angularVelocityBody.z == 0, what + " omega");
        Quat q = s.attitude;
        check(q.w == 1 && q.x == 0 && q.y == 0 && q.z == 0, what + " attitude identity");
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

    private static boolean checkpointBitwiseEquals(AircraftCheckpoint a, AircraftCheckpoint b) {
        if (a.tick != b.tick) {
            return false;
        }
        if (!stateBitwiseEquals(a.state, b.state)) {
            return false;
        }
        if (a.controlPositions.length != b.controlPositions.length) {
            return false;
        }
        for (int i = 0; i < a.controlPositions.length; i++) {
            if (Double.doubleToLongBits(a.controlPositions[i])
                    != Double.doubleToLongBits(b.controlPositions[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean stateBitwiseEquals(AircraftState a, AircraftState b) {
        return bitsEqual(a.positionNed.x, b.positionNed.x)
                && bitsEqual(a.positionNed.y, b.positionNed.y)
                && bitsEqual(a.positionNed.z, b.positionNed.z)
                && bitsEqual(a.velocityNed.x, b.velocityNed.x)
                && bitsEqual(a.velocityNed.y, b.velocityNed.y)
                && bitsEqual(a.velocityNed.z, b.velocityNed.z)
                && bitsEqual(a.attitude.w, b.attitude.w)
                && bitsEqual(a.attitude.x, b.attitude.x)
                && bitsEqual(a.attitude.y, b.attitude.y)
                && bitsEqual(a.attitude.z, b.attitude.z)
                && bitsEqual(a.angularVelocityBody.x, b.angularVelocityBody.x)
                && bitsEqual(a.angularVelocityBody.y, b.angularVelocityBody.y)
                && bitsEqual(a.angularVelocityBody.z, b.angularVelocityBody.z);
    }

    private static boolean bitsEqual(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    private static long digest(AircraftCheckpoint cp) {
        long h = 0xcbf29ce484222325L;
        h = fnv(h, cp.tick);
        h = fnv(h, Double.doubleToLongBits(cp.state.positionNed.x));
        h = fnv(h, Double.doubleToLongBits(cp.state.positionNed.y));
        h = fnv(h, Double.doubleToLongBits(cp.state.positionNed.z));
        h = fnv(h, Double.doubleToLongBits(cp.state.velocityNed.x));
        h = fnv(h, Double.doubleToLongBits(cp.state.velocityNed.y));
        h = fnv(h, Double.doubleToLongBits(cp.state.velocityNed.z));
        h = fnv(h, Double.doubleToLongBits(cp.state.attitude.w));
        h = fnv(h, Double.doubleToLongBits(cp.state.attitude.x));
        h = fnv(h, Double.doubleToLongBits(cp.state.attitude.y));
        h = fnv(h, Double.doubleToLongBits(cp.state.attitude.z));
        h = fnv(h, Double.doubleToLongBits(cp.state.angularVelocityBody.x));
        h = fnv(h, Double.doubleToLongBits(cp.state.angularVelocityBody.y));
        h = fnv(h, Double.doubleToLongBits(cp.state.angularVelocityBody.z));
        for (double value : cp.controlPositions) {
            h = fnv(h, Double.doubleToLongBits(value));
        }
        return h;
    }

    private static long digestState(AircraftState state) {
        AircraftCheckpoint cp = new AircraftCheckpoint(0);
        cp.state.copyFrom(state);
        return digest(cp);
    }

    private static long fnv(long h, long value) {
        for (int i = 0; i < 8; i++) {
            h ^= (value >>> (i * 8)) & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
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
