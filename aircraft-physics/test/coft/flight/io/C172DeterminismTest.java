package coft.flight.io;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftCheckpoint;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.aircraft.AircraftState;
import coft.flight.aircraft.TrimResult;
import coft.flight.aircraft.TrimSolver;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.PilotCommand;

import java.nio.file.Path;

public final class C172DeterminismTest {
    private C172DeterminismTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");
    private static final int TICKS_60S = (int) Math.round(60.0 / AircraftSimulation.TICK_SEC);
    private static final double ALTITUDE_M = 2000.0;
    private static final double SPEED_MPS = 40.0;

    public static void main(String[] args) throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        TrimResult trim = new TrimSolver(
                new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                        new SimpleWakeModel(pkg.surface)), pkg.spec)
                .solve(ALTITUDE_M, SPEED_MPS);
        check(trim.converged(), "C172 trim converges for determinism test");

        AircraftSimulation a = newSim(pkg);
        AircraftSimulation b = newSim(pkg);
        AircraftState trimState = new AircraftState();
        new TrimSolver(new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                new SimpleWakeModel(pkg.surface)), pkg.spec).applyToState(trim, trimState);
        for (AircraftSimulation sim : new AircraftSimulation[] {a, b}) {
            sim.reset();
            sim.setState(trimState);
            sim.snapControlsToCommand(trim.command());
        }

        PilotCommand[] schedule = schedule(trim.command());
        AircraftCheckpoint cpA = a.newCheckpoint();
        AircraftCheckpoint cpB = b.newCheckpoint();
        long finalDigestA = 0;
        long finalDigestB = 0;
        long prevDigest = 0;
        for (int tick = 1; tick <= TICKS_60S; tick++) {
            PilotCommand command = schedule[(tick - 1) / 300 % schedule.length];
            a.step(command);
            b.step(command);
            check(finite(a.state()), "A state finite at tick " + tick);
            check(finite(b.state()), "B state finite at tick " + tick);
            a.saveCheckpoint(cpA);
            b.saveCheckpoint(cpB);
            long digestA = digest(cpA);
            long digestB = digest(cpB);
            if (digestA != digestB || !checkpointBitwiseEquals(cpA, cpB)) {
                throw new AssertionError("state digest diverged at tick " + tick
                        + " A=" + Long.toHexString(digestA)
                        + " B=" + Long.toHexString(digestB));
            }
            check(cpA.tick == tick && cpB.tick == tick, "checkpoint tick at " + tick);
            if (tick == 1) {
                prevDigest = digestA;
            }
            finalDigestA = digestA;
            finalDigestB = digestB;
        }

        check(a.tick() == TICKS_60S && b.tick() == TICKS_60S, "both simulations ran 3600 ticks");
        check(finalDigestA == finalDigestB, "final state digests equal");
        check(finalDigestA != prevDigest, "state digest changes over 60s commands");
        check(checkpointBitwiseEquals(cpA, cpB), "final checkpoints bitwise equal");
        double altA = -a.state().positionNed.z;
        double speedA = speed(a.state());
        System.out.printf(
                "C172DeterminismTest ticks=%d digest=%016x finalAlt=%.3f finalSpeed=%.3f%n",
                TICKS_60S, finalDigestA, altA, speedA);
        System.out.println("C172DeterminismTest OK");
    }

    private static AircraftSimulation newSim(AircraftPackage pkg) {
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                new SimpleWakeModel(pkg.surface));
        return new AircraftSimulation(aero, pkg.spec);
    }

    private static PilotCommand[] schedule(PilotCommand trim) {
        double p = trim.pitch();
        double t = trim.throttle();
        return new PilotCommand[] {
                trim,
                new PilotCommand(p + 0.03, 0.0, 0.0, t, 0.0, 0.0),
                new PilotCommand(p, 0.03, 0.0, t, 0.0, 0.0),
                new PilotCommand(p - 0.03, 0.0, 0.0, t, 0.0, 0.0),
                new PilotCommand(p, -0.03, 0.02, t, 0.0, 0.0),
                new PilotCommand(p, 0.0, 0.0, t + 0.03, 0.0, 0.0),
                new PilotCommand(p, 0.0, 0.0, t - 0.03, 0.0, 0.0),
                new PilotCommand(p + 0.02, -0.02, 0.0, t, 0.0, 0.0),
                new PilotCommand(p - 0.015, 0.02, -0.02, t + 0.015, 0.0, 0.0)
        };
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

    private static long fnv(long h, long value) {
        for (int i = 0; i < 8; i++) {
            h ^= (value >>> (i * 8)) & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static boolean checkpointBitwiseEquals(AircraftCheckpoint a, AircraftCheckpoint b) {
        if (a.tick != b.tick || a.controlPositions.length != b.controlPositions.length) {
            return false;
        }
        if (!bitsEqual(a.state.positionNed.x, b.state.positionNed.x)
                || !bitsEqual(a.state.positionNed.y, b.state.positionNed.y)
                || !bitsEqual(a.state.positionNed.z, b.state.positionNed.z)
                || !bitsEqual(a.state.velocityNed.x, b.state.velocityNed.x)
                || !bitsEqual(a.state.velocityNed.y, b.state.velocityNed.y)
                || !bitsEqual(a.state.velocityNed.z, b.state.velocityNed.z)
                || !bitsEqual(a.state.attitude.w, b.state.attitude.w)
                || !bitsEqual(a.state.attitude.x, b.state.attitude.x)
                || !bitsEqual(a.state.attitude.y, b.state.attitude.y)
                || !bitsEqual(a.state.attitude.z, b.state.attitude.z)
                || !bitsEqual(a.state.angularVelocityBody.x, b.state.angularVelocityBody.x)
                || !bitsEqual(a.state.angularVelocityBody.y, b.state.angularVelocityBody.y)
                || !bitsEqual(a.state.angularVelocityBody.z, b.state.angularVelocityBody.z)) {
            return false;
        }
        for (int i = 0; i < a.controlPositions.length; i++) {
            if (!bitsEqual(a.controlPositions[i], b.controlPositions[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean bitsEqual(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    private static double speed(AircraftState s) {
        return Math.sqrt(s.velocityNed.x * s.velocityNed.x
                + s.velocityNed.y * s.velocityNed.y
                + s.velocityNed.z * s.velocityNed.z);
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

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }
}
