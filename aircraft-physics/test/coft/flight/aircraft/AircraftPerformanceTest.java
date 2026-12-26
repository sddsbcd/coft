package coft.flight.aircraft;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.AeroSurface;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.PilotCommand;
import coft.flight.io.AircraftPackage;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class AircraftPerformanceTest {
    private AircraftPerformanceTest() {
    }

    private static final int DEFAULT_WARMUP_TICKS = 10000;
    private static final int DEFAULT_SETTLE_TICKS = 1000;
    private static final int DEFAULT_MEASURE_TICKS = 10000;
    private static final int DEFAULT_MEASURE_ROUNDS = 3;
    private static final int DEFAULT_ATTEMPTS = 3;
    private static final double MAX_MEAN_MS = 0.2;
    private static final double MAX_P99_MS = 0.5;
    private static final double MAX_ALLOC_BYTES_PER_TICK = 1.0;
    private static final double TRIM_ALTITUDE_M = 2000.0;
    private static final double TRIM_SPEED_MPS = 40.0;

    public static void main(String[] args) throws Exception {
        Path packDir = args.length > 0 ? Path.of(args[0]) : defaultPack();
        int warmupTicks = Integer.getInteger("coft.bench.warmup", DEFAULT_WARMUP_TICKS);
        int settleTicks = Integer.getInteger("coft.bench.settle", DEFAULT_SETTLE_TICKS);
        int measureTicks = Integer.getInteger("coft.bench.ticks", DEFAULT_MEASURE_TICKS);
        int rounds = Integer.getInteger("coft.bench.rounds", DEFAULT_MEASURE_ROUNDS);
        int attempts = Integer.getInteger("coft.bench.attempts", DEFAULT_ATTEMPTS);
        if (warmupTicks < 0 || settleTicks < 0 || measureTicks <= 0 || rounds <= 0
                || attempts <= 0) {
            throw new IllegalArgumentException("invalid bench tick counts");
        }

        AircraftPackage pkg = AircraftPackage.load(packDir);
        AeroSurface surface = pkg.surface;
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        AeroSolver aero = new AeroSolver(surface, pkg.tables, IsaAtmosphere.STANDARD, wake);
        TrimSolver trimSolver = new TrimSolver(aero, pkg.spec);
        TrimResult trim = trimSolver.solve(TRIM_ALTITUDE_M, TRIM_SPEED_MPS);
        if (!trim.converged()) {
            throw new AssertionError("performance pack cannot trim at "
                    + TRIM_ALTITUDE_M + "m/" + TRIM_SPEED_MPS + "m/s");
        }

        AircraftSimulation sim = new AircraftSimulation(aero, pkg.spec);
        AircraftState trimState = new AircraftState();
        trimSolver.applyToState(trim, trimState);
        sim.reset();
        sim.setState(trimState);
        sim.snapControlsToCommand(trim.command());
        PilotCommand command = trim.command();

        for (int i = 0; i < warmupTicks; i++) {
            sim.step(command);
            if (!finite(sim.state())) {
                throw new AssertionError("state became non-finite during warmup at tick "
                        + (i + 1));
            }
        }

        com.sun.management.ThreadMXBean threadBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        long[][] roundCpuNanos = new long[rounds][measureTicks];
        long[][] roundWallNanos = new long[rounds][measureTicks];
        int totalTicks = rounds * measureTicks;
        long[] allCpuNanos = new long[totalTicks];
        long[] allWallNanos = new long[totalTicks];
        long settleAllocBefore = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < settleTicks; i++) {
            sim.step(command);
            if (!finite(sim.state())) {
                throw new AssertionError("state became non-finite during settle at tick "
                        + (i + 1));
            }
        }
        long settleAllocatedBytes = threadBean.getThreadAllocatedBytes(threadId) - settleAllocBefore;

        int usedAttempt = 0;
        double meanMs = 0;
        double p50Ms = 0;
        double p95Ms = 0;
        double p99Ms = 0;
        double maxMs = 0;
        double wallMeanMs = 0;
        double wallP99Ms = 0;
        long allocatedBytes = 0;
        double allocPerTick = 0;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (attempt > 1) {
                sim.reset();
                sim.setState(trimState);
                sim.snapControlsToCommand(command);
            }
            long allocBefore = threadBean.getThreadAllocatedBytes(threadId);
            for (int round = 0; round < rounds; round++) {
                long[] cpuNanos = roundCpuNanos[round];
                long[] wallNanos = roundWallNanos[round];
                for (int i = 0; i < measureTicks; i++) {
                    long cpuStart = threadBean.getCurrentThreadCpuTime();
                    long wallStart = System.nanoTime();
                    sim.step(command);
                    wallNanos[i] = System.nanoTime() - wallStart;
                    cpuNanos[i] = threadBean.getCurrentThreadCpuTime() - cpuStart;
                    if (!finite(sim.state())) {
                        throw new AssertionError("state became non-finite during measurement at "
                                + "attempt " + attempt + " round " + round + " tick " + (i + 1));
                    }
                }
                Arrays.sort(cpuNanos);
                Arrays.sort(wallNanos);
            }
            allocatedBytes = threadBean.getThreadAllocatedBytes(threadId) - allocBefore;
            for (int round = 0; round < rounds; round++) {
                System.arraycopy(roundCpuNanos[round], 0, allCpuNanos,
                        round * measureTicks, measureTicks);
                System.arraycopy(roundWallNanos[round], 0, allWallNanos,
                        round * measureTicks, measureTicks);
            }
            Arrays.sort(allCpuNanos);
            Arrays.sort(allWallNanos);
            meanMs = meanMs(allCpuNanos);
            p50Ms = allCpuNanos[percentileIndex(allCpuNanos.length, 0.50)] / 1_000_000.0;
            p95Ms = allCpuNanos[percentileIndex(allCpuNanos.length, 0.95)] / 1_000_000.0;
            p99Ms = allCpuNanos[percentileIndex(allCpuNanos.length, 0.99)] / 1_000_000.0;
            maxMs = allCpuNanos[allCpuNanos.length - 1] / 1_000_000.0;
            wallMeanMs = meanMs(allWallNanos);
            wallP99Ms = allWallNanos[percentileIndex(allWallNanos.length, 0.99)] / 1_000_000.0;
            allocPerTick = (double) allocatedBytes / totalTicks;
            usedAttempt = attempt;
            boolean passes = meanMs <= MAX_MEAN_MS && p99Ms <= MAX_P99_MS
                    && allocPerTick < MAX_ALLOC_BYTES_PER_TICK;
            if (passes) {
                break;
            }
            boolean hardFailure = meanMs > MAX_MEAN_MS || p99Ms <= MAX_P99_MS
                    || allocPerTick >= MAX_ALLOC_BYTES_PER_TICK;
            if (attempt >= attempts || hardFailure) {
                break;
            }
            System.out.printf(
                    "AircraftPerformanceTest retry attempt=%d/%d cpuMean=%.4f ms cpuP99=%.4f ms"
                            + " (p99 host jitter, retrying)%n",
                    attempt, attempts, meanMs, p99Ms);
        }

        System.out.printf(
                "AircraftPerformanceTest pack=%s cells=%d blockers=%d wakePairs=%d shadowPairs=%d"
                        + " ticks=%d rounds=%d attempt=%d/%d alpha=%.6f throttle=%.6f"
                        + " cpuMean=%.4f ms cpuP50=%.4f ms cpuP95=%.4f ms cpuP99=%.4f ms"
                        + " cpuMax=%.4f ms wallMean=%.4f ms wallP99=%.4f ms"
                        + " alloc=%d bytes (%.4f B/tick) settleAlloc=%d bytes%n",
                pkg.id, surface.cellCount(), surface.blockerCount(),
                wake.wakePairCount(), wake.shadowPairCount(),
                totalTicks, rounds, usedAttempt, attempts, trim.angleOfAttackRad(),
                command.throttle(), meanMs, p50Ms, p95Ms, p99Ms, maxMs,
                wallMeanMs, wallP99Ms, allocatedBytes, allocPerTick, settleAllocatedBytes);

        check(meanMs <= MAX_MEAN_MS, "mean CPU tick time <= 0.2 ms: " + meanMs);
        check(p99Ms <= MAX_P99_MS, "p99 CPU tick time <= 0.5 ms: " + p99Ms);
        check(allocPerTick < MAX_ALLOC_BYTES_PER_TICK,
                "steady-state allocation < 1 B/tick: " + allocatedBytes + " bytes over "
                        + totalTicks + " ticks");

        System.out.println("AircraftPerformanceTest OK");
    }

    private static Path defaultPack() {
        Path c172 = Path.of("..", "aircraft", "c172");
        if (Files.isDirectory(c172)) {
            return c172;
        }
        return Path.of("test", "fixtures", "test_pack");
    }

    private static double meanMs(long[] nanos) {
        long total = 0;
        for (long value : nanos) {
            total += value;
        }
        return (double) total / nanos.length / 1_000_000.0;
    }

    private static int percentileIndex(int length, double percentile) {
        int index = (int) Math.ceil(length * percentile) - 1;
        return Math.max(0, Math.min(length - 1, index));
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
