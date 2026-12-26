package coft.flight.unit;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.PilotCommand;
import coft.flight.io.AircraftPackage;
import coft.loop.Command;
import coft.loop.Hub;

import java.nio.file.Path;

public final class AircraftPhysicsWorkerTest {
    private AircraftPhysicsWorkerTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");

    public static void main(String[] args) throws Exception {
        testConstructionAndLifecycle();
        testDrainCommands();
        testPumpAndSnapshotPublication();
        testCatchupLimitAndLag();
        testResetCommandSemantics();
        testMultiTickDrainAndLatchedCommand();

        System.out.println("AircraftPhysicsWorkerTest OK");
    }

    private static void testConstructionAndLifecycle() throws Exception {
        Hub hub = new Hub();
        AircraftPhysicsUnit unit = newUnit(0);
        expectIllegal(() -> new AircraftPhysicsWorker(null, unit));
        expectIllegal(() -> new AircraftPhysicsWorker(hub, null));

        AircraftPhysicsWorker worker = new AircraftPhysicsWorker(hub, unit);
        check(worker.hub() == hub, "worker hub accessor");
        check(worker.unit() == unit, "worker unit accessor");
        check(worker.snapshotSlot() != null, "worker snapshot slot");
        check(worker.snapshotSlot().controlSurfaceCount() == 3, "slot control count");
        check(unit.controlSurfaceCount() == 3, "unit control count accessor");
        check(worker.step() == 0 && worker.executedSteps() == 0, "initial worker steps");
        check(worker.lagSteps() == 0 && worker.pumpRounds() == 0, "initial worker counters");
        check(worker.commandsAccepted() == 0 && worker.commandsIgnored() == 0,
                "initial command counters");
        check(!worker.isRunning(), "worker initially stopped");
        check(worker.crash() == null, "worker initially no crash");
        check(worker.awaitStop(10), "awaitStop on unstarted worker");
        check(!worker.snapshotSlot().hasValue(), "slot empty before first pump");
        check(worker.pumpTo(0) == 0 && worker.pumpRounds() == 0,
                "zero-target pump is a no-op");
        check(worker.pumpTo(-4) == 0 && worker.pumpRounds() == 0,
                "negative-target pump is a no-op");
        check(!worker.snapshotSlot().hasValue(), "no publish on no-op pump");

        worker.start("test-aircraft-worker");
        waitUntil(() -> worker.isRunning(), 1000, "worker thread starts");
        worker.start("test-aircraft-worker");
        worker.stop();
        check(worker.awaitStop(2000), "worker thread stops");
        check(!worker.isRunning(), "worker stopped flag");
        check(worker.crash() == null, "worker lifecycle no crash");
        check(worker.awaitStop(10), "repeat awaitStop");
        worker.start("test-aircraft-worker-2");
        waitUntil(() -> worker.isRunning(), 1000, "worker thread restarts");
        worker.stop();
        check(worker.awaitStop(2000), "restarted worker stops");
        check(worker.step() == 0, "unstarted hub means no physics steps");
        check(!worker.snapshotSlot().hasValue(), "thread without hub ticks publishes nothing");
    }

    private static void testDrainCommands() throws Exception {
        AircraftPhysicsWorker worker = newWorker(1);
        Hub hub = worker.hub();
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 1f, 0.7f, 0), "queue throttle");
        check(hub.submit(Command.AIRCRAFT_PITCH, 1f, 0.2f, 0), "queue pitch");
        check(hub.submit(Command.THROTTLE, 1f, 0.5f, 0), "queue vehicle command same a");
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.9f, 0), "queue wrong aircraft");
        check(hub.submit(Command.AIRCRAFT_ROLL, 1f, 0.3f, 0), "queue roll");
        check(hub.submit(Command.AIRCRAFT_RESET, 0f, 0f, 0), "queue wrong-aircraft reset");
        check(hub.submit(Command.NONE, 1f, 0f, 0), "queue NONE");
        check(hub.submit(Command.AIRCRAFT_YAW, 1f, -0.4f, 0), "queue yaw");
        check(hub.commands().size() == 8, "eight queued commands");

        int accepted = worker.drainCommands();
        check(accepted == 4, "drain accepts four aircraft commands");
        check(worker.commandsAccepted() == 4, "cumulative accepted");
        check(worker.commandsIgnored() == 4, "cumulative ignored");
        check(hub.commands().isEmpty(), "ring emptied by drain");
        PilotCommand command = worker.unit().command();
        checkClose(command.throttle(), 0.7, 1e-6, "drained throttle");
        checkClose(command.pitch(), 0.2, 1e-6, "drained pitch");
        checkClose(command.roll(), 0.3, 1e-6, "drained roll");
        checkClose(command.yaw(), -0.4, 1e-6, "drained yaw");
        check(worker.unit().simulation().tick() == 0, "drain does not step simulation");
        check(worker.step() == 0, "drain does not change worker step");

        check(worker.drainCommands() == 0, "second drain empty");
        check(worker.commandsAccepted() == 4 && worker.commandsIgnored() == 4,
                "empty drain does not change counters");

        check(hub.submit(Command.AIRCRAFT_THROTTLE, 1f, 0.1f, 0), "queue first FIFO throttle");
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 1f, 0.9f, 0), "queue second FIFO throttle");
        check(worker.drainCommands() == 2, "FIFO drain accepts both");
        checkClose(worker.unit().command().throttle(), 0.9, 1e-6, "later FIFO command wins");
        check(worker.commandsAccepted() == 6, "accepted after FIFO");
    }

    private static void testPumpAndSnapshotPublication() throws Exception {
        AircraftPhysicsWorker worker = newWorker(2);
        Hub hub = worker.hub();
        AircraftSnapshotSlot slot = worker.snapshotSlot();
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 2f, 0.6f, 0), "queue throttle a2");
        check(hub.submit(Command.AIRCRAFT_PITCH, 2f, 0.5f, 0), "queue pitch a2");
        check(hub.submit(Command.AIRCRAFT_ROLL, 2f, -0.2f, 0), "queue roll a2");
        check(hub.submit(Command.AIRCRAFT_YAW, 2f, 0.1f, 0), "queue yaw a2");

        long executed = worker.pumpTo(1);
        check(executed == 1, "pumpTo(1) executes one step");
        check(worker.step() == 1 && worker.executedSteps() == 1, "worker step counters");
        check(worker.lagSteps() == 0 && worker.pumpRounds() == 1, "first pump counters");
        check(worker.commandsAccepted() == 4 && worker.commandsIgnored() == 0,
                "first pump consumed commands");
        check(slot.hasValue() && slot.publishes() == 1 && slot.seq() == 2,
                "first pump published once");
        check(worker.unit().simulation().tick() == 1, "simulation advanced one tick");

        AircraftSnapshot snap = slot.newSnapshot();
        check(slot.readInto(snap), "read snapshot after first pump");
        check(snap.aircraftIndex == 2, "snapshot aircraft index");
        check(snap.hubTick == 1 && snap.simulationTick == 1, "snapshot ticks");
        checkClose(snap.commandThrottle, 0.6, 1e-6, "snapshot latched throttle");
        checkClose(snap.throttle, 0.6, 1e-6, "snapshot current throttle");
        checkClose(snap.commandPitch, 0.5, 1e-6, "snapshot latched pitch");
        checkClose(snap.commandRoll, -0.2, 1e-6, "snapshot latched roll");
        checkClose(snap.commandYaw, 0.1, 1e-6, "snapshot latched yaw");
        checkClose(snap.controlPositionsRad[0], 0.02, 1e-6, "elevator one-tick rate limit");
        checkClose(snap.controlPositionsRad[1], -0.025, 1e-6, "aileron one-tick rate limit");
        checkClose(snap.controlPositionsRad[2], 0.02, 1e-6, "rudder one-tick rate limit");
        check(finite(snap), "first snapshot finite");
        check(snap.airspeedMps > 0, "gravity gives non-zero airspeed from zero state");

        check(worker.pumpTo(1) == 0, "same target is no-op");
        check(worker.pumpRounds() == 1 && slot.publishes() == 1,
                "same-target pump does not publish");

        long executed2 = worker.pumpTo(4);
        check(executed2 == 3, "pumpTo(4) executes three more steps");
        check(worker.step() == 4 && worker.executedSteps() == 4 && worker.pumpRounds() == 2,
                "multi-step pump counters");
        check(worker.lagSteps() == 0, "no lag for three-step catchup");
        check(slot.publishes() == 2 && slot.seq() == 4, "second publish seq");
        AircraftSnapshot snap2 = slot.newSnapshot();
        check(slot.readInto(snap2), "read snapshot after second pump");
        check(snap2.hubTick == 4 && snap2.simulationTick == 4, "second snapshot ticks");
        checkClose(snap2.controlPositionsRad[0], 0.08, 1e-6, "elevator four-tick position");
        checkClose(snap2.controlPositionsRad[1], -0.05, 1e-6, "aileron reaches target");
        checkClose(snap2.controlPositionsRad[2], 0.035, 1e-6, "rudder reaches target");
        check(worker.commandsAccepted() == 4 && worker.commandsIgnored() == 0,
                "no additional commands consumed");
        check(slot.okReads() == 2 && slot.staleReads() == 0, "slot read counters");
    }

    private static void testCatchupLimitAndLag() throws Exception {
        AircraftPhysicsWorker worker = newWorker(0);
        AircraftSnapshotSlot slot = worker.snapshotSlot();
        check(worker.pumpTo(Hub.MAX_CATCHUP) == Hub.MAX_CATCHUP, "exact catchup allowed");
        check(worker.step() == Hub.MAX_CATCHUP && worker.lagSteps() == 0,
                "exact catchup no lag");
        check(worker.pumpRounds() == 1 && slot.publishes() == 1, "exact catchup one publish");

        long target = Hub.MAX_CATCHUP + 20;
        long first = worker.pumpTo(target);
        check(first == Hub.MAX_CATCHUP, "large target executes only MAX_CATCHUP");
        check(worker.step() == 2L * Hub.MAX_CATCHUP, "step advances only by catchup limit");
        check(worker.executedSteps() == 2L * Hub.MAX_CATCHUP, "executed steps counted");
        check(worker.lagSteps() == target - 2L * Hub.MAX_CATCHUP, "lag recorded");
        AircraftSnapshot snap = slot.newSnapshot();
        check(slot.readInto(snap), "read after lagged pump");
        check(snap.hubTick == 2L * Hub.MAX_CATCHUP
                && snap.simulationTick == 2L * Hub.MAX_CATCHUP,
                "snapshot reflects only executed ticks, not target");
        check(worker.pumpRounds() == 2 && slot.publishes() == 2, "lagged pump publishes");

        int rounds = 2;
        while (worker.step() < target) {
            long before = worker.step();
            long beforeLag = worker.lagSteps();
            long executed = worker.pumpTo(target);
            long after = worker.step();
            rounds++;
            check(executed == after - before, "returned executed matches step delta");
            check(executed <= Hub.MAX_CATCHUP, "never exceeds catchup limit");
            check(after - before > 0, "progress until target");
            check(worker.lagSteps() >= beforeLag, "lag never decreases");
        }
        check(worker.step() == target, "finally caught up to target");
        check(worker.executedSteps() == target, "executed after catchup");
        check(worker.lagSteps() == 30, "cumulative lag after exact catchup to 5 then target 25");
        check(worker.pumpRounds() == rounds, "pump rounds counted");
        check(worker.pumpTo(target) == 0, "caught-up pump does nothing");
        check(slot.publishes() == rounds, "one publish per non-empty pump");
    }

    private static void testResetCommandSemantics() throws Exception {
        AircraftPhysicsWorker worker = newWorker(1);
        Hub hub = worker.hub();
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 1f, 0.8f, 0), "queue pre-reset throttle");
        check(hub.submit(Command.AIRCRAFT_PITCH, 1f, 0.4f, 0), "queue pre-reset pitch");
        check(worker.pumpTo(3) == 3, "three pre-reset ticks");
        AircraftSnapshot before = worker.snapshotSlot().newSnapshot();
        check(worker.snapshotSlot().readInto(before), "read pre-reset snapshot");
        check(before.simulationTick == 3 && before.hubTick == 3, "pre-reset ticks");
        checkClose(before.commandThrottle, 0.8, 1e-6, "pre-reset throttle");
        check(before.controlPositionsRad[0] > 0, "pre-reset elevator moved");

        check(hub.submit(Command.AIRCRAFT_RESET, 1f, 0f, 0f), "queue reset");
        check(worker.pumpTo(4) == 1, "reset tick still advances once");
        AircraftSnapshot reset = worker.snapshotSlot().newSnapshot();
        check(worker.snapshotSlot().readInto(reset), "read post-reset snapshot");
        check(reset.hubTick == 4, "reset tick hubTick");
        check(reset.simulationTick == 1, "reset then one tick simulationTick 1");
        checkClose(reset.commandThrottle, 0, 0, "reset command throttle neutral");
        checkClose(reset.commandPitch, 0, 0, "reset command pitch neutral");
        checkClose(reset.commandRoll, 0, 0, "reset command roll neutral");
        checkClose(reset.commandYaw, 0, 0, "reset command yaw neutral");
        check(reset.controlPositionsRad[0] == 0 && reset.controlPositionsRad[1] == 0
                && reset.controlPositionsRad[2] == 0, "reset controls zero");
        check(Math.abs(reset.velNedX) < 1e-4 && Math.abs(reset.velNedY) < 1e-4,
                "reset horizontal velocity near zero");
        check(reset.velNedZ > 0 && reset.velNedZ < 0.5, "one-tick gravity velocity");
        check(finite(reset), "post-reset snapshot finite");

        check(worker.pumpTo(5) == 1, "next neutral tick");
        AircraftSnapshot neutralNext = worker.snapshotSlot().newSnapshot();
        check(worker.snapshotSlot().readInto(neutralNext), "read neutral-next snapshot");
        check(neutralNext.simulationTick == 2 && neutralNext.hubTick == 5,
                "neutral next ticks");
        checkClose(neutralNext.commandThrottle, 0, 0, "neutral next command");
        check(neutralNext.controlPositionsRad[0] == 0, "neutral next controls stay zero");
        check(neutralNext.velNedZ > reset.velNedZ, "neutral next keeps falling");
    }

    private static void testMultiTickDrainAndLatchedCommand() throws Exception {
        AircraftPhysicsWorker worker = newWorker(0);
        Hub hub = worker.hub();
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.1f, 0), "queue throttle 0.1");
        check(hub.submit(Command.AIRCRAFT_PITCH, 0f, 0.2f, 0), "queue pitch 0.2");
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.3f, 0), "queue throttle 0.3");
        check(worker.pumpTo(5) == 5, "five ticks drained before first tick");
        check(worker.commandsAccepted() == 3 && worker.commandsIgnored() == 0,
                "all queued commands consumed once");
        AircraftSnapshot snap = worker.snapshotSlot().newSnapshot();
        check(worker.snapshotSlot().readInto(snap), "read after multi-tick pump");
        check(snap.simulationTick == 5 && snap.hubTick == 5, "multi-tick snapshot");
        checkClose(snap.commandThrottle, 0.3, 1e-6, "last queued throttle latched");
        checkClose(snap.commandPitch, 0.2, 1e-6, "queued pitch latched");
        checkClose(snap.controlPositionsRad[0], 0.07, 1e-6, "elevator clamps to pitch target");

        check(hub.submit(Command.AIRCRAFT_PITCH, 0f, -0.4f, 0), "queue new pitch for later ticks");
        check(worker.pumpTo(7) == 2, "pump two more ticks");
        check(worker.commandsAccepted() == 4, "new pitch consumed");
        AircraftSnapshot snap2 = worker.snapshotSlot().newSnapshot();
        check(worker.snapshotSlot().readInto(snap2), "read after later pump");
        checkClose(snap2.commandPitch, -0.4, 1e-6, "new pitch latched");
        checkClose(snap2.commandThrottle, 0.3, 1e-6, "throttle stays latched");
        check(snap2.simulationTick == 7 && snap2.hubTick == 7, "later pump ticks");
        check(worker.commandsIgnored() == 0, "no ignored commands in this test");
    }

    private static AircraftPhysicsWorker newWorker(int aircraftIndex) throws Exception {
        return new AircraftPhysicsWorker(new Hub(), newUnit(aircraftIndex));
    }

    private static AircraftPhysicsUnit newUnit(int aircraftIndex) throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                new SimpleWakeModel(pkg.surface));
        AircraftSimulation sim = new AircraftSimulation(aero, pkg.spec);
        return new AircraftPhysicsUnit(aircraftIndex, sim);
    }

    private static void waitUntil(BooleanSupplier condition, long timeoutMs, String what)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError("FAIL: timeout waiting for " + what);
        }
    }

    private interface BooleanSupplier {
        boolean getAsBoolean();
    }

    private static boolean finite(AircraftSnapshot s) {
        return Double.isFinite(s.posNedX) && Double.isFinite(s.posNedY)
                && Double.isFinite(s.posNedZ) && Double.isFinite(s.velNedX)
                && Double.isFinite(s.velNedY) && Double.isFinite(s.velNedZ)
                && Double.isFinite(s.quatW) && Double.isFinite(s.quatX)
                && Double.isFinite(s.quatY) && Double.isFinite(s.quatZ)
                && Double.isFinite(s.omegaBodyX) && Double.isFinite(s.omegaBodyY)
                && Double.isFinite(s.omegaBodyZ) && Double.isFinite(s.airspeedMps)
                && Double.isFinite(s.alphaRad) && Double.isFinite(s.betaRad)
                && Double.isFinite(s.throttle) && Double.isFinite(s.commandPitch)
                && Double.isFinite(s.commandRoll) && Double.isFinite(s.commandYaw)
                && Double.isFinite(s.commandThrottle) && Double.isFinite(s.commandFlap)
                && Double.isFinite(s.commandGear);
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
