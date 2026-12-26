package coft.flight.unit;

import coft.flight.aero.AeroSolver;
import coft.flight.aero.SimpleWakeModel;
import coft.flight.aircraft.AircraftSimulation;
import coft.flight.aircraft.AircraftState;
import coft.flight.aircraft.TrimResult;
import coft.flight.aircraft.TrimSolver;
import coft.flight.atmosphere.IsaAtmosphere;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.PilotCommand;
import coft.flight.io.AircraftPackage;
import coft.flight.math.Vec3;
import coft.loop.Command;

import java.nio.file.Path;

public final class AircraftPhysicsUnitTest {
    private AircraftPhysicsUnitTest() {
    }

    private static final Path C172_DIR = Path.of("..", "aircraft", "c172");

    public static void main(String[] args) throws Exception {
        testConstructionAndInitialSnapshot();
        testAcceptCommandAndClamp();
        testResetAndSetPilotCommand();
        testStepAndSnapshotFields();
        testAerodynamicAnglesAndSnapshotCopy();
        testSnapshotValidationAndClear();
        testTwoUnitsIndependent();
        testTrimFlight600Ticks();

        System.out.println("AircraftPhysicsUnitTest OK");
    }

    private static void testConstructionAndInitialSnapshot() throws Exception {
        AircraftSimulation sim = newSim();
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(sim);
        check(unit.aircraftIndex() == 0, "default aircraft index 0");
        check(AircraftPhysicsUnit.UNIT_NAME.equals(unit.name), "unit name");
        check(unit.budgetNs == AircraftPhysicsUnit.BUDGET_NS, "unit budget");
        check(AircraftPhysicsUnit.BUDGET_NS == 1_000_000L, "budget is 1ms in ns");
        check(unit.command().equals(PilotCommand.NEUTRAL), "initial command neutral");
        check(unit.simulation().controlSurfaceCount() == 3, "C172 has three control surfaces");

        AircraftSnapshot snap = unit.newSnapshot();
        check(snap.controlPositionsRad.length == 3, "new snapshot control count");
        unit.copySnapshot(snap);
        check(snap.aircraftIndex == 0, "initial snapshot index");
        check(snap.hubTick == -1, "initial snapshot hubTick -1");
        check(snap.simulationTick == 0, "initial snapshot simulationTick 0");
        check(snap.posNedX == 0 && snap.posNedY == 0 && snap.posNedZ == 0, "initial pos zero");
        check(snap.velNedX == 0 && snap.velNedY == 0 && snap.velNedZ == 0, "initial vel zero");
        check(snap.quatW == 1 && snap.quatX == 0 && snap.quatY == 0 && snap.quatZ == 0,
                "initial attitude identity");
        check(snap.airspeedMps == 0 && snap.alphaRad == 0 && snap.betaRad == 0,
                "initial aero angles zero");
        check(snap.throttle == 0 && snap.commandThrottle == 0
                && snap.commandPitch == 0 && snap.commandRoll == 0 && snap.commandYaw == 0,
                "initial commands zero");
        check(snap.controlPositionsRad[0] == 0 && snap.controlPositionsRad[1] == 0
                && snap.controlPositionsRad[2] == 0, "initial controls zero");

        AircraftPhysicsUnit indexed = new AircraftPhysicsUnit(3, newSim());
        check(indexed.aircraftIndex() == 3, "explicit aircraft index");
        expectIllegal(() -> new AircraftPhysicsUnit(-1, sim));
        expectRuntime(() -> new AircraftPhysicsUnit(null));
        expectRuntime(() -> new AircraftPhysicsUnit(0, null));
    }

    private static void testAcceptCommandAndClamp() throws Exception {
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(newSim());
        Command cmd = new Command();
        expectIllegal(() -> unit.accept(null));

        check(!unit.accept(cmd.set(1, Command.AIRCRAFT_THROTTLE, 1, 0.5f, 0)), "wrong index rejected");
        check(!unit.accept(cmd.set(2, Command.AIRCRAFT_PITCH, -1, 0.5f, 0)), "negative index rejected");
        check(!unit.accept(cmd.set(25, Command.AIRCRAFT_THROTTLE, 0.9f, 0.5f, 0)),
                "fractional aircraft index 0.9 rejected");
        check(!unit.accept(cmd.set(26, Command.AIRCRAFT_PITCH, 0.0001f, 0.5f, 0)),
                "tiny fractional aircraft index rejected");
        check(!unit.accept(cmd.set(27, Command.AIRCRAFT_ROLL, Float.NaN, 0.5f, 0)),
                "NaN aircraft index rejected");
        check(!unit.accept(cmd.set(28, Command.AIRCRAFT_YAW, Float.POSITIVE_INFINITY, 0.5f, 0)),
                "infinite aircraft index rejected");
        check(!unit.accept(cmd.set(29, Command.AIRCRAFT_RESET, 0.9f, 0.0f, 0.0f)),
                "fractional reset aircraft index rejected");
        check(!unit.accept(cmd.set(3, Command.THROTTLE, 0, 0.5f, 0)), "vehicle throttle rejected");
        check(!unit.accept(cmd.set(4, Command.RESET, 0, 0.0f, 0)), "vehicle reset rejected");
        check(!unit.accept(cmd.set(5, Command.NONE, 0, 0.0f, 0)), "NONE rejected");
        check(!unit.accept(cmd.set(6, 999, 0, 0.0f, 0)), "unknown kind rejected");
        check(unit.command().equals(PilotCommand.NEUTRAL), "rejected commands leave neutral");

        check(unit.accept(cmd.set(7, Command.AIRCRAFT_PITCH, 0, 0.2f, 0)), "pitch accepted");
        check(unit.accept(cmd.set(8, Command.AIRCRAFT_ROLL, 0, -0.3f, 0)), "roll accepted");
        check(unit.accept(cmd.set(9, Command.AIRCRAFT_YAW, 0, 0.4f, 0)), "yaw accepted");
        check(unit.accept(cmd.set(10, Command.AIRCRAFT_THROTTLE, 0, 0.6f, 0)), "throttle accepted");
        checkClose(unit.command().pitch(), 0.2, 1e-6, "pitch stored");
        checkClose(unit.command().roll(), -0.3, 1e-6, "roll stored");
        checkClose(unit.command().yaw(), 0.4, 1e-6, "yaw stored");
        checkClose(unit.command().throttle(), 0.6, 1e-6, "throttle stored");

        check(unit.accept(cmd.set(11, Command.AIRCRAFT_THROTTLE, 0, -5.0f, 0)), "throttle low clamp");
        checkClose(unit.command().throttle(), 0.0, 0, "throttle clamped to 0");
        checkClose(unit.command().pitch(), 0.2, 1e-6, "throttle update preserves pitch");
        checkClose(unit.command().roll(), -0.3, 1e-6, "throttle update preserves roll");
        checkClose(unit.command().yaw(), 0.4, 1e-6, "throttle update preserves yaw");
        check(unit.accept(cmd.set(12, Command.AIRCRAFT_THROTTLE, 0, 9.0f, 0)), "throttle high clamp");
        checkClose(unit.command().throttle(), 1.0, 0, "throttle clamped to 1");
        check(unit.accept(cmd.set(13, Command.AIRCRAFT_THROTTLE, 0, Float.NaN, 0)), "throttle NaN");
        checkClose(unit.command().throttle(), 0.0, 0, "throttle NaN becomes 0");
        check(unit.accept(cmd.set(14, Command.AIRCRAFT_THROTTLE, 0,
                Float.POSITIVE_INFINITY, 0)), "throttle +inf");
        checkClose(unit.command().throttle(), 1.0, 0, "throttle +inf clamps to 1");
        check(unit.accept(cmd.set(15, Command.AIRCRAFT_THROTTLE, 0,
                Float.NEGATIVE_INFINITY, 0)), "throttle -inf");
        checkClose(unit.command().throttle(), 0.0, 0, "throttle -inf clamps to 0");

        check(unit.accept(cmd.set(16, Command.AIRCRAFT_PITCH, 0, 5.0f, 0)), "pitch high clamp");
        checkClose(unit.command().pitch(), 1.0, 0, "pitch clamped to 1");
        check(unit.accept(cmd.set(17, Command.AIRCRAFT_PITCH, 0, -5.0f, 0)), "pitch low clamp");
        checkClose(unit.command().pitch(), -1.0, 0, "pitch clamped to -1");
        check(unit.accept(cmd.set(18, Command.AIRCRAFT_PITCH, 0, Float.NaN, 0)), "pitch NaN");
        checkClose(unit.command().pitch(), 0.0, 0, "pitch NaN becomes 0");
        check(unit.accept(cmd.set(19, Command.AIRCRAFT_ROLL, 0, 2.0f, 0)), "roll high clamp");
        checkClose(unit.command().roll(), 1.0, 0, "roll clamped to 1");
        check(unit.accept(cmd.set(20, Command.AIRCRAFT_ROLL, 0, Float.NaN, 0)), "roll NaN");
        checkClose(unit.command().roll(), 0.0, 0, "roll NaN becomes 0");
        check(unit.accept(cmd.set(21, Command.AIRCRAFT_YAW, 0, -2.0f, 0)), "yaw low clamp");
        checkClose(unit.command().yaw(), -1.0, 0, "yaw clamped to -1");
        check(unit.accept(cmd.set(22, Command.AIRCRAFT_YAW, 0, Float.NaN, 0)), "yaw NaN");
        checkClose(unit.command().yaw(), 0.0, 0, "yaw NaN becomes 0");

        check(!unit.accept(cmd.set(23, Command.AIRCRAFT_PITCH, 5, 0.5f, 0)),
                "wrong aircraft does not mutate");
        check(unit.accept(cmd.set(24, Command.AIRCRAFT_PITCH, 0.0f, 0.25f, 0)),
                "float a zero matches index 0");
        checkClose(unit.command().pitch(), 0.25, 1e-6, "matching float a updates command");
    }

    private static void testResetAndSetPilotCommand() throws Exception {
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(newSim());
        Command cmd = new Command();
        unit.step(100);
        check(unit.accept(cmd.set(101, Command.AIRCRAFT_THROTTLE, 0, 0.8f, 0)), "set throttle");
        check(unit.accept(cmd.set(102, Command.AIRCRAFT_PITCH, 0, 0.5f, 0)), "set pitch");
        unit.step(102);
        AircraftSnapshot before = unit.newSnapshot();
        unit.copySnapshot(before);
        check(before.simulationTick == 2 && before.hubTick == 102, "pre-reset snapshot");

        check(unit.accept(cmd.set(103, Command.AIRCRAFT_RESET, 0, 123.0f, 456.0f)),
                "aircraft reset accepted");
        check(unit.command().equals(PilotCommand.NEUTRAL), "reset clears command");
        check(unit.simulation().tick() == 0, "reset clears simulation tick");
        AircraftSnapshot after = unit.newSnapshot();
        unit.copySnapshot(after);
        check(after.simulationTick == 0, "reset snapshot simulation tick 0");
        check(after.hubTick == -1, "reset snapshot hubTick -1");
        check(after.posNedX == 0 && after.posNedY == 0 && after.posNedZ == 0, "reset pos zero");
        check(after.quatW == 1 && after.quatX == 0 && after.quatY == 0 && after.quatZ == 0,
                "reset attitude identity");
        check(after.controlPositionsRad[0] == 0 && after.controlPositionsRad[1] == 0
                && after.controlPositionsRad[2] == 0, "reset controls zero");
        check(unit.accept(cmd.set(104, Command.AIRCRAFT_RESET, 1, 0, 0)) == false,
                "wrong-index reset rejected");

        unit.reset();
        check(unit.command().equals(PilotCommand.NEUTRAL), "manual reset clears command");
        expectIllegal(() -> unit.setPilotCommand(null));
        PilotCommand initial = new PilotCommand(0.1, 0.2, 0.3, 0.4, 0.5, 0.6);
        unit.setPilotCommand(initial);
        checkClose(unit.command().pitch(), 0.1, 0, "setPilotCommand pitch");
        checkClose(unit.command().throttle(), 0.4, 0, "setPilotCommand throttle");
        check(unit.accept(cmd.set(105, Command.AIRCRAFT_YAW, 0, -0.7f, 0)), "yaw after preset");
        checkClose(unit.command().pitch(), 0.1, 0, "yaw preserves pitch");
        checkClose(unit.command().roll(), 0.2, 0, "yaw preserves roll");
        checkClose(unit.command().throttle(), 0.4, 0, "yaw preserves throttle");
        checkClose(unit.command().flap(), 0.5, 0, "yaw preserves flap");
        checkClose(unit.command().gear(), 0.6, 0, "yaw preserves gear");
        checkClose(unit.command().yaw(), -0.7, 1e-6, "yaw updated");
    }

    private static void testStepAndSnapshotFields() throws Exception {
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(2, newSim());
        Command cmd = new Command();
        check(unit.accept(cmd.set(10, Command.AIRCRAFT_PITCH, 2, 0.1f, 0)), "index 2 pitch");
        check(unit.accept(cmd.set(11, Command.AIRCRAFT_THROTTLE, 2, 0.7f, 0)), "index 2 throttle");
        unit.step(42);
        AircraftSnapshot snap = unit.newSnapshot();
        unit.copySnapshot(snap);
        check(snap.aircraftIndex == 2, "snapshot index");
        check(snap.hubTick == 42, "snapshot hubTick");
        check(snap.simulationTick == 1, "snapshot simulationTick");
        check(snap.throttle == 0.7f, "snapshot throttle latched");
        checkClose(snap.commandPitch, 0.1, 1e-6, "snapshot command pitch");
        checkClose(snap.commandThrottle, 0.7, 1e-6, "snapshot command throttle");
        check(finite(snap), "snapshot finite");
        unit.step(43);
        AircraftSnapshot next = unit.newSnapshot();
        unit.copySnapshot(next);
        check(next.hubTick == 43 && next.simulationTick == 2, "second step snapshot");
        check(snap.hubTick == 42 && snap.simulationTick == 1, "old snapshot unchanged");
    }

    private static void testAerodynamicAnglesAndSnapshotCopy() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        AircraftSimulation sim = newSim();
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(1, sim);
        PilotCommand command = new PilotCommand(0.2, -0.15, 0.1, 0.4, 0.25, 0.35);
        unit.setPilotCommand(command);
        sim.reset();
        sim.snapControlsToCommand(command);
        AircraftState state = new AircraftState();
        state.positionNed.set(12, -34, -567);
        state.velocityNed.set(35, 3, -2);
        state.attitude.setFromAxisAngle(new Vec3(0, 1, 0), 0.12);
        state.angularVelocityBody.set(0.03, -0.04, 0.05);
        sim.setState(state);
        unit.step(77);
        AircraftState cur = new AircraftState();
        cur.copyFrom(sim.state());

        AircraftSnapshot snap = unit.newSnapshot();
        unit.copySnapshot(snap);
        check(snap.aircraftIndex == 1, "snap index");
        check(snap.hubTick == 77 && snap.simulationTick == 1, "snap ticks");
        check(bits(snap.posNedX, cur.positionNed.x)
                && bits(snap.posNedY, cur.positionNed.y)
                && bits(snap.posNedZ, cur.positionNed.z), "snap position copied");
        check(bits(snap.velNedX, cur.velocityNed.x)
                && bits(snap.velNedY, cur.velocityNed.y)
                && bits(snap.velNedZ, cur.velocityNed.z), "snap velocity copied");
        check(bits(snap.quatW, cur.attitude.w) && bits(snap.quatX, cur.attitude.x)
                && bits(snap.quatY, cur.attitude.y) && bits(snap.quatZ, cur.attitude.z),
                "snap quaternion copied");
        check(bits(snap.omegaBodyX, cur.angularVelocityBody.x)
                && bits(snap.omegaBodyY, cur.angularVelocityBody.y)
                && bits(snap.omegaBodyZ, cur.angularVelocityBody.z),
                "snap omega copied");

        Vec3 body = new Vec3().set(cur.velocityNed);
        cur.attitude.rotateInverse(body);
        double speed = Math.sqrt(cur.velocityNed.x * cur.velocityNed.x
                + cur.velocityNed.y * cur.velocityNed.y
                + cur.velocityNed.z * cur.velocityNed.z);
        checkClose(snap.airspeedMps, speed, 1e-12, "snap airspeed");
        checkClose(snap.alphaRad, Math.atan2(body.z, body.x), 1e-12, "snap alpha");
        checkClose(snap.betaRad, Math.atan2(body.y, Math.hypot(body.x, body.z)), 1e-12,
                "snap beta");

        checkClose(snap.commandPitch, command.pitch(), 0, "snap commandPitch");
        checkClose(snap.commandRoll, command.roll(), 0, "snap commandRoll");
        checkClose(snap.commandYaw, command.yaw(), 0, "snap commandYaw");
        checkClose(snap.commandThrottle, command.throttle(), 0, "snap commandThrottle");
        checkClose(snap.commandFlap, command.flap(), 0, "snap commandFlap");
        checkClose(snap.commandGear, command.gear(), 0, "snap commandGear");
        checkClose(snap.throttle, command.throttle(), 0, "snap throttle");
        check(snap.controlPositionsRad.length == pkg.spec.controls().size(),
                "snap control count matches spec");
        for (int i = 0; i < pkg.spec.controls().size(); i++) {
            ControlSurfaceSpec spec = pkg.spec.controls().get(i);
            double expected = spec.targetRad(command.axisValue(spec.axis()));
            check(bits(snap.controlPositionsRad[i], expected),
                    "snap control position exact: " + spec.id());
        }

        AircraftSnapshot copy = unit.newSnapshot();
        copy.copyFrom(snap);
        check(snapshotBitwiseEquals(copy, snap), "snapshot copyFrom bitwise");
        copy.posNedX = 9999;
        copy.controlPositionsRad[0] = 9999;
        check(snap.posNedX != 9999 && snap.controlPositionsRad[0] != 9999,
                "copyFrom deep-copies arrays and fields");

        AircraftSnapshot otherCount = new AircraftSnapshot(2);
        expectIllegal(() -> otherCount.copyFrom(snap));
        expectRuntime(() -> snap.copyFrom(null));
        expectIllegal(() -> new AircraftSnapshot(-1));
    }

    private static void testSnapshotValidationAndClear() throws Exception {
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(newSim());
        expectIllegal(() -> unit.copySnapshot(null));
        expectIllegal(() -> unit.copySnapshot(new AircraftSnapshot(2)));
        AircraftSnapshot snap = unit.newSnapshot();
        unit.copySnapshot(snap);
        check(snap.aircraftIndex == 0 && snap.quatW == 1 && snap.controlPositionsRad.length == 3,
                "snapshot populated before clear");
        snap.clear();
        check(snap.aircraftIndex == 0 && snap.hubTick == -1 && snap.simulationTick == 0,
                "clear ticks");
        check(snap.posNedX == 0 && snap.velNedX == 0 && snap.quatW == 1
                && snap.quatX == 0 && snap.quatY == 0 && snap.quatZ == 0,
                "clear kinematics");
        check(snap.airspeedMps == 0 && snap.alphaRad == 0 && snap.betaRad == 0
                && snap.throttle == 0, "clear aero");
        check(snap.commandPitch == 0 && snap.commandRoll == 0 && snap.commandYaw == 0
                && snap.commandThrottle == 0 && snap.commandFlap == 0 && snap.commandGear == 0,
                "clear commands");
        check(snap.controlPositionsRad[0] == 0 && snap.controlPositionsRad[1] == 0
                && snap.controlPositionsRad[2] == 0, "clear control arrays");
        check(snap.controlPositionsRad.length == 3, "clear keeps array capacity");
    }

    private static void testTwoUnitsIndependent() throws Exception {
        AircraftPhysicsUnit a = new AircraftPhysicsUnit(0, newSim());
        AircraftPhysicsUnit b = new AircraftPhysicsUnit(1, newSim());
        Command cmd = new Command();
        check(a.accept(cmd.set(1, Command.AIRCRAFT_THROTTLE, 0, 0.8f, 0)), "a owns index 0");
        check(!b.accept(cmd.set(1, Command.AIRCRAFT_THROTTLE, 0, 0.8f, 0)), "b ignores index 0");
        check(b.accept(cmd.set(2, Command.AIRCRAFT_THROTTLE, 1, 0.2f, 0)), "b owns index 1");
        check(!a.accept(cmd.set(2, Command.AIRCRAFT_THROTTLE, 1, 0.2f, 0)), "a ignores index 1");
        check(a.accept(cmd.set(3, Command.AIRCRAFT_PITCH, 0, 0.3f, 0)), "a pitch");
        check(b.accept(cmd.set(4, Command.AIRCRAFT_ROLL, 1, -0.5f, 0)), "b roll");

        a.step(10);
        b.step(100);
        a.step(11);
        b.step(101);
        AircraftSnapshot sa = a.newSnapshot();
        AircraftSnapshot sb = b.newSnapshot();
        a.copySnapshot(sa);
        b.copySnapshot(sb);
        check(sa.aircraftIndex == 0 && sb.aircraftIndex == 1, "independent snapshot index");
        check(sa.hubTick == 11 && sb.hubTick == 101, "independent hub tick");
        check(sa.simulationTick == 2 && sb.simulationTick == 2, "independent sim tick");
        checkClose(sa.commandThrottle, 0.8, 1e-6, "a throttle");
        checkClose(sa.commandPitch, 0.3, 1e-6, "a pitch");
        checkClose(sb.commandThrottle, 0.2, 1e-6, "b throttle");
        checkClose(sb.commandRoll, -0.5, 1e-6, "b roll");
        checkClose(a.command().throttle(), 0.8, 1e-6, "a stored command");
        checkClose(b.command().throttle(), 0.2, 1e-6, "b stored command");
        check(finite(sa) && finite(sb), "both unit snapshots finite");
        check(!snapshotBitwiseEquals(sa, sb), "different command histories differ");

        a.step(12);
        AircraftSnapshot sa2 = a.newSnapshot();
        a.copySnapshot(sa2);
        check(sa2.simulationTick == 3 && sb.simulationTick == 2, "stepping a does not step b");
        check(b.accept(cmd.set(5, Command.AIRCRAFT_RESET, 1, 0, 0)), "b reset");
        AircraftSnapshot sb2 = b.newSnapshot();
        b.copySnapshot(sb2);
        check(sb2.simulationTick == 0 && sb2.hubTick == -1, "b reset state");
        checkClose(a.command().throttle(), 0.8, 1e-6, "reset b does not reset a command");
        AircraftSnapshot sa3 = a.newSnapshot();
        a.copySnapshot(sa3);
        check(sa3.simulationTick == 3 && sa3.hubTick == 12, "reset b does not reset a sim");
    }

    private static void testTrimFlight600Ticks() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        SimpleWakeModel wake = new SimpleWakeModel(pkg.surface);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD, wake);
        TrimSolver trimSolver = new TrimSolver(aero, pkg.spec);
        TrimResult trim = trimSolver.solve(2000, 40);
        check(trim.converged(), "C172 trim converges");
        AircraftState trimState = new AircraftState();
        trimSolver.applyToState(trim, trimState);
        AircraftSimulation sim = newSim();
        sim.reset();
        sim.setState(trimState);
        sim.snapControlsToCommand(trim.command());
        AircraftPhysicsUnit unit = new AircraftPhysicsUnit(4, sim);
        unit.setPilotCommand(trim.command());
        for (int i = 0; i < 600; i++) {
            unit.step(1000 + i);
        }
        AircraftSnapshot snap = unit.newSnapshot();
        unit.copySnapshot(snap);
        check(snap.aircraftIndex == 4, "trim unit index");
        check(snap.hubTick == 1599, "trim unit hubTick");
        check(snap.simulationTick == 600, "trim unit simulationTick");
        checkClose(-snap.posNedZ, 2000.0, 0.5, "600-tick altitude stays near trim");
        checkClose(snap.airspeedMps, 40.0, 0.2, "600-tick speed stays near trim");
        checkClose(snap.alphaRad, trim.angleOfAttackRad(), 1e-3, "snapshot alpha matches trim");
        check(Math.abs(snap.betaRad) < 1e-3, "snapshot beta near zero");
        checkClose(snap.throttle, trim.command().throttle(), 0, "snapshot latched throttle");
        checkClose(snap.commandPitch, trim.command().pitch(), 0, "snapshot latched pitch");
        check(finite(snap), "trim snapshot finite");
        for (int i = 0; i < pkg.spec.controls().size(); i++) {
            ControlSurfaceSpec spec = pkg.spec.controls().get(i);
            double expected = spec.targetRad(trim.command().axisValue(spec.axis()));
            checkClose(snap.controlPositionsRad[i], expected, 1e-12,
                    "trim control position stays snapped: " + spec.id());
        }
    }

    private static AircraftSimulation newSim() throws Exception {
        AircraftPackage pkg = AircraftPackage.load(C172_DIR);
        AeroSolver aero = new AeroSolver(pkg.surface, pkg.tables, IsaAtmosphere.STANDARD,
                new SimpleWakeModel(pkg.surface));
        return new AircraftSimulation(aero, pkg.spec);
    }

    private static boolean snapshotBitwiseEquals(AircraftSnapshot a, AircraftSnapshot b) {
        if (a.aircraftIndex != b.aircraftIndex || a.hubTick != b.hubTick
                || a.simulationTick != b.simulationTick) {
            return false;
        }
        if (!bits(a.posNedX, b.posNedX) || !bits(a.posNedY, b.posNedY)
                || !bits(a.posNedZ, b.posNedZ) || !bits(a.velNedX, b.velNedX)
                || !bits(a.velNedY, b.velNedY) || !bits(a.velNedZ, b.velNedZ)
                || !bits(a.quatW, b.quatW) || !bits(a.quatX, b.quatX)
                || !bits(a.quatY, b.quatY) || !bits(a.quatZ, b.quatZ)
                || !bits(a.omegaBodyX, b.omegaBodyX) || !bits(a.omegaBodyY, b.omegaBodyY)
                || !bits(a.omegaBodyZ, b.omegaBodyZ) || !bits(a.airspeedMps, b.airspeedMps)
                || !bits(a.alphaRad, b.alphaRad) || !bits(a.betaRad, b.betaRad)
                || !bits(a.throttle, b.throttle) || !bits(a.commandPitch, b.commandPitch)
                || !bits(a.commandRoll, b.commandRoll) || !bits(a.commandYaw, b.commandYaw)
                || !bits(a.commandThrottle, b.commandThrottle)
                || !bits(a.commandFlap, b.commandFlap) || !bits(a.commandGear, b.commandGear)) {
            return false;
        }
        if (a.controlPositionsRad.length != b.controlPositionsRad.length) {
            return false;
        }
        for (int i = 0; i < a.controlPositionsRad.length; i++) {
            if (!bits(a.controlPositionsRad[i], b.controlPositionsRad[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean bits(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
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

    private static void expectRuntime(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            return;
        }
        throw new AssertionError("FAIL: expected RuntimeException");
    }
}
