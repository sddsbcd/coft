package coft.flight.unit;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.io.AircraftPackage;
import coft.loop.Command;
import coft.loop.CommandRing;
import coft.loop.Hub;
import coft.loop.ModuleChannel;
import coft.loop.Snapshot;
import coft.loop.SnapshotSlot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

public final class HubModuleIntegrationTest {
    private HubModuleIntegrationTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");

    public static void main(String[] args) throws Exception {
        testAircraftCommandKinds();
        testRegistrationValidationAndOrder();
        testRoutingPriorityAndDefaultFallback();
        testExplicitSubmitToAndChannelSubmit();
        testRegistrationAfterDelivery();
        testWorkerConstructorsAndChannelRegistration();
        testMixedWorldRoutingAndSnapshots();

        System.out.println("HubModuleIntegrationTest OK");
    }

    private static void testAircraftCommandKinds() {
        for (int kind = Command.AIRCRAFT_THROTTLE; kind <= Command.AIRCRAFT_RESET; kind++) {
            check(AircraftPhysicsUnit.isAircraftCommandKind(kind), "aircraft kind " + kind);
        }
        int[] rejected = {
                Command.NONE, Command.THROTTLE, Command.BRAKE, Command.STEER,
                Command.FIRE, Command.RELOAD, Command.PAUSE, Command.AIM, Command.RESET,
                Command.AIRCRAFT_THROTTLE - 1, Command.AIRCRAFT_RESET + 1,
                -1, 999, Integer.MIN_VALUE, Integer.MAX_VALUE
        };
        for (int kind : rejected) {
            check(!AircraftPhysicsUnit.isAircraftCommandKind(kind), "non-aircraft kind " + kind);
        }
    }

    private static void testRegistrationValidationAndOrder() {
        Hub hub = new Hub();
        check(hub.modules().length == 0, "fresh hub has no modules");
        check(hub.module("alpha") == null, "missing module lookup");
        check(hub.module(null) == null, "null module lookup");

        expectIllegal(() -> hub.registerModule(null, k -> true));
        expectIllegal(() -> hub.registerModule("", k -> true));
        expectIllegal(() -> hub.registerModule("   ", k -> true));
        expectIllegal(() -> hub.registerModule("alpha", null));

        ModuleChannel alpha = hub.registerModule("alpha", k -> k == 30);
        ModuleChannel beta = hub.registerModule("beta", k -> k == 31);
        expectIllegal(() -> hub.registerModule("alpha", k -> k == 99));
        expectIllegal(() -> hub.registerModule("beta", k -> false));

        check(alpha.name().equals("alpha"), "alpha name");
        check(beta.name().equals("beta"), "beta name");
        check(hub.module("alpha") == alpha && hub.module("beta") == beta, "module lookup by name");
        check(alpha.commands() != beta.commands(), "module rings distinct");
        check(alpha.commands() != hub.commands() && beta.commands() != hub.commands(),
                "module rings distinct from default");
        check(alpha.accepts(30) && !alpha.accepts(31), "alpha accepts predicate");
        check(beta.accepts(31) && !beta.accepts(30), "beta accepts predicate");

        ModuleChannel[] mods = hub.modules();
        check(mods.length == 2 && mods[0] == alpha && mods[1] == beta, "registration order");
        mods[0] = null;
        ModuleChannel[] copy = hub.modules();
        check(copy != mods && copy[0] == alpha && copy[1] == beta, "modules returns defensive copy");
    }

    private static void testRoutingPriorityAndDefaultFallback() {
        Hub hub = new Hub();
        ModuleChannel first = hub.registerModule("first", k -> k == 30 || k == 31);
        ModuleChannel second = hub.registerModule("second", k -> k == 31 || k == 32);

        check(hub.submit(31, 3f, 0.31f, 4f), "overlapping kind routes to first");
        check(hub.submit(32, 5f, 0.32f, 6f), "second-only kind routes to second");
        check(hub.submit(30, 7f, 0.30f, 8f), "first-only kind routes to first");
        check(hub.submit(Command.THROTTLE, 9f, 0.25f, 10f), "unclaimed vehicle kind default");
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 11f, 0.8f, 12f),
                "unclaimed aircraft kind default when no module claims it");

        check(first.commands().size() == 2, "first ring gets two commands");
        check(second.commands().size() == 1, "second ring gets one command");
        check(hub.commands().size() == 2, "default ring gets unclaimed commands");

        Command out = new Command();
        check(first.commands().poll(out) && out.tick == 0 && out.kind == 31
                && out.a == 3f && out.b == 0.31f && out.c == 4f, "first ring first command");
        check(first.commands().poll(out) && out.kind == 30 && out.a == 7f && out.b == 0.30f,
                "first ring second command");
        check(!first.commands().poll(out), "first ring empty");
        check(second.commands().poll(out) && out.kind == 32 && out.a == 5f && out.b == 0.32f,
                "second ring command");
        check(!second.commands().poll(out), "second ring empty");
        check(hub.commands().poll(out) && out.kind == Command.THROTTLE && out.a == 9f
                && out.b == 0.25f, "default ring vehicle command");
        check(hub.commands().poll(out) && out.kind == Command.AIRCRAFT_THROTTLE && out.a == 11f
                && out.b == 0.8f, "default ring fallback command");
        check(!hub.commands().poll(out), "default ring empty");

        while (!first.commands().isFull()) {
            check(first.submit(30, 0f, 0f, 0f), "fill first module ring");
        }
        check(first.commands().size() == CommandRing.CAP, "first module ring at capacity");
        check(!hub.submit(31, 0f, 0f, 0f), "full first module rejects without fallback");
        check(second.commands().isEmpty(), "full first does not spill into second");
        check(hub.commands().isEmpty(), "full first does not spill into default");
    }

    private static void testExplicitSubmitToAndChannelSubmit() {
        Hub hub = new Hub();
        ModuleChannel alpha = hub.registerModule("alpha", k -> k == 40);
        ModuleChannel beta = hub.registerModule("beta", k -> k == 41);

        check(!hub.submitTo("missing", 40, 1f, 0.4f, 0f), "submitTo missing module");
        check(!hub.submitTo(null, 40, 1f, 0.4f, 0f), "submitTo null module");
        check(!hub.submitTo("alpha", 41, 1f, 0.4f, 0f), "submitTo rejected kind");
        check(alpha.commands().isEmpty() && beta.commands().isEmpty()
                && hub.commands().isEmpty(), "rejected submitTo leaves all rings empty");

        check(hub.submitTo("alpha", 40, 1f, 0.4f, 2f), "submitTo alpha accepted");
        check(hub.submitTo("beta", 41, 3f, 0.41f, 4f), "submitTo beta accepted");
        check(alpha.commands().size() == 1 && beta.commands().size() == 1
                && hub.commands().isEmpty(), "submitTo targets only named module");

        check(!alpha.submit(41, 1f, 0.9f, 0f), "channel submit rejects unclaimed kind");
        check(alpha.commands().size() == 1, "rejected channel submit does not enqueue");
        check(alpha.submit(40, 5f, 0.5f, 6f), "channel submit accepts claimed kind");
        check(alpha.commands().size() == 2, "channel submit enqueues");

        Command out = new Command();
        check(alpha.commands().poll(out) && out.kind == 40 && out.a == 1f && out.b == 0.4f
                && out.c == 2f, "alpha first command");
        check(alpha.commands().poll(out) && out.kind == 40 && out.a == 5f && out.b == 0.5f
                && out.c == 6f, "alpha direct submit command");
        check(beta.commands().poll(out) && out.kind == 41 && out.a == 3f && out.b == 0.41f,
                "beta command");
        check(!beta.commands().poll(out), "beta ring empty");
    }

    private static void testRegistrationAfterDelivery() {
        Hub hub = new Hub();
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.4f, 0f),
                "aircraft command before registration enters default");
        ModuleChannel ch = hub.registerModule("aircraft", AircraftPhysicsUnit::isAircraftCommandKind);
        check(hub.commands().size() == 1 && ch.commands().isEmpty(),
                "registration does not move queued commands");

        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.6f, 0f),
                "aircraft command after registration enters module");
        check(hub.commands().size() == 1 && ch.commands().size() == 1,
                "old and new commands stay in their original rings");

        Command out = new Command();
        check(hub.commands().poll(out) && out.kind == Command.AIRCRAFT_THROTTLE
                && out.b == 0.4f, "default ring retains pre-registration command");
        check(ch.commands().poll(out) && out.kind == Command.AIRCRAFT_THROTTLE
                && out.b == 0.6f, "module ring has post-registration command");
    }

    private static void testWorkerConstructorsAndChannelRegistration() throws Exception {
        Hub hub = new Hub();
        AircraftPhysicsUnit unit = newUnit(0);

        expectIllegal(() -> AircraftPhysicsWorker.registerChannel(null));
        ModuleChannel ch = AircraftPhysicsWorker.registerChannel(hub);
        check(AircraftPhysicsWorker.MODULE_NAME.equals("aircraft"), "worker module name constant");
        check(ch.name().equals("aircraft") && hub.module("aircraft") == ch,
                "registerChannel registers named module");
        check(ch.accepts(Command.AIRCRAFT_THROTTLE) && ch.accepts(Command.AIRCRAFT_PITCH)
                && ch.accepts(Command.AIRCRAFT_ROLL) && ch.accepts(Command.AIRCRAFT_YAW)
                && ch.accepts(Command.AIRCRAFT_RESET), "aircraft channel accepts aircraft kinds");
        check(!ch.accepts(Command.THROTTLE) && !ch.accepts(Command.RESET),
                "aircraft channel rejects vehicle kinds");
        expectIllegal(() -> AircraftPhysicsWorker.registerChannel(hub));

        expectIllegal(() -> new AircraftPhysicsWorker(null, unit));
        expectIllegal(() -> new AircraftPhysicsWorker(hub, null));
        expectIllegal(() -> new AircraftPhysicsWorker(hub, unit, (ModuleChannel) null));
        expectIllegal(() -> new AircraftPhysicsWorker(hub, unit, (CommandRing) null));

        AircraftPhysicsWorker viaChannel = new AircraftPhysicsWorker(hub, unit, ch);
        check(viaChannel.hub() == hub && viaChannel.unit() == unit, "channel worker accessors");
        check(viaChannel.snapshotSlot().controlSurfaceCount() == 3, "channel worker slot count");
        check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.35f, 0f), "queue aircraft throttle");
        check(hub.submit(Command.THROTTLE, 0f, 0.9f, 0f), "queue vehicle throttle");
        check(viaChannel.drainCommands() == 1, "channel worker drains only module ring");
        check(viaChannel.commandsAccepted() == 1 && viaChannel.commandsIgnored() == 0,
                "channel worker counters");
        checkClose(viaChannel.unit().command().throttle(), 0.35, 1e-6,
                "channel worker latched throttle");
        check(ch.commands().isEmpty() && hub.commands().size() == 1,
                "vehicle command remains in default ring");
        Command out = new Command();
        check(hub.commands().poll(out) && out.kind == Command.THROTTLE && out.b == 0.9f,
                "default ring vehicle command untouched");

        CommandRing custom = new CommandRing();
        AircraftPhysicsWorker viaRing = new AircraftPhysicsWorker(hub, newUnit(0), custom);
        check(custom.push(0, Command.AIRCRAFT_YAW, 0f, 0.5f, 0f), "queue custom ring yaw");
        check(viaRing.drainCommands() == 1, "explicit ring worker drains custom ring");
        checkClose(viaRing.unit().command().yaw(), 0.5, 1e-6, "explicit ring command applied");
        check(hub.commands().isEmpty() && ch.commands().isEmpty(),
                "explicit ring worker does not touch hub rings");
    }

    private static void testMixedWorldRoutingAndSnapshots() throws Exception {
        Hub hub = new Hub();
        ModuleChannel ch = AircraftPhysicsWorker.registerChannel(hub);
        AircraftPhysicsUnit unit = newUnit(0);
        AircraftPhysicsWorker aircraft = new AircraftPhysicsWorker(hub, unit, ch);
        FakeTankConsumer tank = new FakeTankConsumer(hub);
        hub.start("test-mixed-hub");
        aircraft.start("test-mixed-aircraft");
        tank.start("test-mixed-tank");
        try {
            waitUntil(() -> hub.step() >= 2, 5000, "hub advances");
            long startStep = hub.step();
            check(hub.submit(Command.THROTTLE, 0f, 0.25f, 0f), "route vehicle throttle");
            check(hub.submit(Command.STEER, 0f, -0.5f, 0f), "route vehicle steer");
            check(hub.submit(Command.THROTTLE, 0f, 0.75f, 0f), "route second vehicle throttle");
            check(hub.submit(Command.AIRCRAFT_THROTTLE, 0f, 0.8f, 0f), "route aircraft throttle");
            check(hub.submit(Command.AIRCRAFT_PITCH, 0f, -0.2f, 0f), "route aircraft pitch");
            check(hub.submit(Command.AIRCRAFT_ROLL, 0f, 0.15f, 0f), "route aircraft roll");
            check(hub.submitTo(AircraftPhysicsWorker.MODULE_NAME,
                    Command.AIRCRAFT_YAW, 0f, 0.1f, 0f), "explicit aircraft yaw");

            waitUntil(() -> aircraft.commandsAccepted() == 4 && tank.acceptedCount() == 3,
                    5000, "workers consume only their own commands");
            waitUntil(() -> hub.step() >= startStep + 2, 5000, "hub advances after commands");
            hub.setPaused(true);
            waitUntil(() -> {
                long s1 = hub.step();
                LockSupport.parkNanos(20_000_000L);
                return s1 == hub.step() && s1 >= startStep + 2;
            }, 5000, "hub paused");
            long frozenStep = hub.step();
            waitUntil(() -> aircraft.step() == frozenStep && tank.step() == frozenStep,
                    5000, "both workers catch up to frozen hub tick");

            check(aircraft.crash() == null, "aircraft worker no crash: " + aircraft.crash());
            check(tank.crash() == null, "tank consumer no crash: " + tank.crash());
            check(hub.crash() == null, "hub no crash: " + hub.crash());
            check(aircraft.step() == frozenStep && tank.step() == frozenStep,
                    "both modules share the frozen hub tick");

            AircraftSnapshot snap = aircraft.snapshotSlot().newSnapshot();
            check(aircraft.snapshotSlot().readInto(snap), "read aircraft snapshot");
            check(snap.aircraftIndex == 0, "aircraft snapshot index");
            check(snap.hubTick == frozenStep && snap.simulationTick == frozenStep,
                    "aircraft snapshot follows hub tick");
            checkClose(snap.commandThrottle, 0.8, 1e-6, "aircraft latched throttle");
            checkClose(snap.commandPitch, -0.2, 1e-6, "aircraft latched pitch");
            checkClose(snap.commandRoll, 0.15, 1e-6, "aircraft latched roll");
            checkClose(snap.commandYaw, 0.1, 1e-6, "aircraft latched yaw");
            check(snap.controlPositionsRad[0] < 0, "aircraft elevator responds to pitch command");
            check(finite(snap), "aircraft snapshot finite");

            SnapshotSlot tankSlot = hub.snapshot();
            check((Object) aircraft.snapshotSlot() != (Object) tankSlot,
                    "aircraft and tank snapshot slots distinct");
            Snapshot tankSnap = new Snapshot();
            check(tankSlot.readInto(tankSnap), "read tank snapshot");
            check(tankSnap.step == frozenStep, "tank snapshot follows hub tick");
            check(tankSnap.cars == 1 && tankSnap.carId[0] == 0, "tank snapshot payload");
            check(tankSnap.x[0] == frozenStep && tankSnap.z[0] == -frozenStep,
                    "tank snapshot independent payload");
            check(tankSnap.selfConsistent(), "tank snapshot self-consistent");
            check(aircraft.snapshotSlot().publishes() > 0, "aircraft slot published");
            check(tankSlot.publishes() == frozenStep, "tank slot published once per hub tick");

            check(aircraft.commandsAccepted() == 4 && aircraft.commandsIgnored() == 0,
                    "aircraft consumed exactly its four commands");
            check(tank.acceptedCount() == 3, "tank consumed exactly its three commands");
            check(tank.kinds().equals(List.of(Command.THROTTLE, Command.STEER, Command.THROTTLE)),
                    "tank command kinds in FIFO");
            check(tank.values().equals(List.of(0.25f, -0.5f, 0.75f)),
                    "tank command values in FIFO");
            check(ch.commands().isEmpty() && hub.commands().isEmpty(),
                    "both command rings drained after catch-up");
        } finally {
            aircraft.stop();
            check(aircraft.awaitStop(2000), "aircraft worker stops");
            tank.stop();
            tank.awaitStop(2000);
            hub.stop();
            check(hub.awaitStop(2000), "mixed hub stops");
        }
        check(!aircraft.isRunning(), "aircraft stopped");
        check(!tank.isRunning(), "tank consumer stopped");
        check(!hub.isRunning(), "hub stopped");
    }

    private static final class FakeTankConsumer {
        private final Hub hub;
        private final CommandRing inbox;
        private final Command cmd = new Command();
        private final Snapshot staging = new Snapshot();
        private final List<Integer> kinds = new ArrayList<>();
        private final List<Float> values = new ArrayList<>();
        private volatile long step;
        private volatile int accepted;
        private volatile Throwable crash;
        private volatile boolean running;
        private Thread thread;

        FakeTankConsumer(Hub hub) {
            this.hub = hub;
            this.inbox = hub.commands();
        }

        void start(String name) {
            running = true;
            thread = new Thread(this::loop, name);
            thread.setDaemon(true);
            thread.start();
        }

        long step() {
            return step;
        }

        int acceptedCount() {
            return accepted;
        }

        Throwable crash() {
            return crash;
        }

        List<Integer> kinds() {
            return List.copyOf(kinds);
        }

        List<Float> values() {
            return List.copyOf(values);
        }

        boolean isRunning() {
            return running && thread != null && thread.isAlive();
        }

        private void loop() {
            try {
                while (running) {
                    long target = hub.step();
                    if (target <= step) {
                        LockSupport.parkNanos(200_000L);
                        continue;
                    }
                    while (step < target) {
                        step = step + 1;
                        long local = step;
                        while (inbox.poll(cmd)) {
                            kinds.add(cmd.kind);
                            values.add(cmd.b);
                            accepted = accepted + 1;
                        }
                        staging.clear();
                        staging.step = local;
                        staging.cars = 1;
                        staging.carId[0] = 0;
                        staging.x[0] = local;
                        staging.z[0] = -local;
                        hub.snapshot().publish(staging);
                    }
                }
            } catch (Throwable t) {
                crash = t;
                running = false;
            }
        }

        void stop() {
            running = false;
            Thread t = thread;
            if (t != null) {
                LockSupport.unpark(t);
            }
        }

        void awaitStop(long ms) {
            Thread t = thread;
            if (t == null) {
                return;
            }
            try {
                t.join(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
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
