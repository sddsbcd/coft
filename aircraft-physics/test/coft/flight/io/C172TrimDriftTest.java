package coft.flight.io;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.aircraft.AircraftState;
import coft.flight.aircraft.TrimResult;
import coft.flight.aircraft.TrimSolver;
import coft.flight.atmosphere.IsaAtmosphere;

import java.nio.file.Path;

public final class C172TrimDriftTest {
    private C172TrimDriftTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");
    private static final double ALTITUDE_M = 2000.0;
    private static final double SPEED_MPS = 40.0;
    private static final int TICKS_60S = (int) Math.round(60.0 / AircraftSimulation.TICK_SEC);
    private static final int TICKS_300S = (int) Math.round(300.0 / AircraftSimulation.TICK_SEC);

    public static void main(String[] args) throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        SimpleWakeModel wake = new SimpleWakeModel(pkg.surface);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD, wake);
        TrimSolver trimSolver = new TrimSolver(aero, pkg.spec);
        TrimResult trim = trimSolver.solve(ALTITUDE_M, SPEED_MPS);
        check(trim.converged(), "C172 trim converges before drift test");

        AircraftState trimState = new AircraftState();
        trimSolver.applyToState(trim, trimState);
        AircraftSimulation sim = new AircraftSimulation(aero, pkg.spec);
        sim.reset();
        sim.setState(trimState);
        sim.snapControlsToCommand(trim.command());

        for (int i = 0; i < TICKS_60S; i++) {
            sim.step(trim.command());
        }
        check(finite(sim.state()), "state finite at 60s");
        double alt60 = -sim.state().positionNed.z;
        double speed60 = speed(sim.state());
        double altDrift60 = alt60 - ALTITUDE_M;
        double speedDrift60 = speed60 - SPEED_MPS;
        System.out.printf("C172TrimDriftTest 60s altDrift=%.4f m speedDrift=%.4f m/s%n",
                altDrift60, speedDrift60);
        check(Math.abs(altDrift60) < 1.0, "60s altitude drift < 1m: " + altDrift60);
        check(Math.abs(speedDrift60) < 0.5, "60s speed drift < 0.5m/s: " + speedDrift60);

        for (int i = TICKS_60S; i < TICKS_300S; i++) {
            sim.step(trim.command());
            if (!finite(sim.state())) {
                throw new AssertionError("state became non-finite during 5min drift at tick "
                        + (i + 1));
            }
        }
        double alt300 = -sim.state().positionNed.z;
        double speed300 = speed(sim.state());
        double altDrift300 = alt300 - ALTITUDE_M;
        double speedDrift300 = speed300 - SPEED_MPS;
        AircraftState end = sim.state();
        System.out.printf("C172TrimDriftTest 5min altDrift=%.4f m speedDrift=%.4f m/s "
                        + "qx=%.3e qy=%.3e qz=%.3e wx=%.3e wy=%.3e wz=%.3e%n",
                altDrift300, speedDrift300, end.attitude.x, end.attitude.y, end.attitude.z,
                end.angularVelocityBody.x, end.angularVelocityBody.y, end.angularVelocityBody.z);
        check(Math.abs(altDrift300) < 5.0, "5min altitude drift < 5m: " + altDrift300);
        check(Math.abs(speedDrift300) < 1.5, "5min speed drift < 1.5m/s: " + speedDrift300);

        System.out.println("C172TrimDriftTest OK");
    }

    private static double speed(AircraftState s) {
        double vx = s.velocityNed.x;
        double vy = s.velocityNed.y;
        double vz = s.velocityNed.z;
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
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
