package coft.flight.controls;

import java.util.ArrayList;
import java.util.List;

public final class FlightControlSystemTest {
    private FlightControlSystemTest() {
    }

    public static void main(String[] args) {
        ControlSurfaceSpec elevator = new ControlSurfaceSpec("elevator", ControlAxis.PITCH, -0.4, 0.4, 1.0);
        ControlSurfaceSpec aileron = new ControlSurfaceSpec("aileron", ControlAxis.ROLL, -0.3, 0.3, 2.0);
        ControlSurfaceSpec rudder = new ControlSurfaceSpec("rudder", ControlAxis.YAW, -0.25, 0.25, 1.5);
        ControlSurfaceSpec flap = new ControlSurfaceSpec("flap", ControlAxis.FLAP, 0.0, 0.5, 0.5);

        List<ControlSurfaceSpec> mutable = new ArrayList<>();
        mutable.add(elevator);
        mutable.add(aileron);
        mutable.add(rudder);
        mutable.add(flap);
        FlightControlSystem fcs = new FlightControlSystem(mutable);
        mutable.clear();

        check(fcs.surfaceCount() == 4, "surface count");
        check(fcs.surfaces().size() == 4 && fcs.surfaces().get(0) == elevator, "defensive list copy");
        expectUnsupported(() -> fcs.surfaces().add(elevator));
        checkClose(fcs.deflectionRad("elevator"), 0.0, "initial elevator");
        checkClose(fcs.deflectionRad("aileron"), 0.0, "initial aileron");
        checkClose(fcs.deflectionRad("rudder"), 0.0, "initial rudder");
        checkClose(fcs.deflectionRad("flap"), 0.0, "initial flap");

        PilotCommand command = new PilotCommand(1.0, -1.0, 0.5, 0.0, 1.0, 0.0);
        fcs.update(command, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.1, "elevator step 1");
        checkClose(fcs.deflectionRad("aileron"), -0.2, "aileron step 1");
        checkClose(fcs.deflectionRad("rudder"), 0.125, "rudder step 1");
        checkClose(fcs.deflectionRad("flap"), 0.05, "flap step 1");

        fcs.update(command, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.2, "elevator step 2");
        checkClose(fcs.deflectionRad("aileron"), -0.3, "aileron reaches target");
        checkClose(fcs.deflectionRad("rudder"), 0.125, "rudder stays at target");
        checkClose(fcs.deflectionRad("flap"), 0.1, "flap step 2");

        fcs.update(command, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.3, "elevator step 3");
        checkClose(fcs.deflectionRad("flap"), 0.15, "flap step 3");
        fcs.update(command, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.4, "elevator reaches target");
        checkClose(fcs.deflectionRad("flap"), 0.2, "flap step 4");

        PilotCommand reverse = new PilotCommand(-1.0, 1.0, -1.0, 0.0, 0.0, 0.0);
        fcs.update(reverse, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.3, "elevator reverse step");
        checkClose(fcs.deflectionRad("aileron"), -0.1, "aileron reverse step");
        checkClose(fcs.deflectionRad("rudder"), -0.025, "rudder reverse step");
        checkClose(fcs.deflectionRad("flap"), 0.15, "flap reverse step");
        fcs.update(reverse, 1.0);
        checkClose(fcs.deflectionRad("elevator"), -0.4, "elevator reverse target");
        checkClose(fcs.deflectionRad("aileron"), 0.3, "aileron reverse target");
        checkClose(fcs.deflectionRad("rudder"), -0.25, "rudder reverse target");
        checkClose(fcs.deflectionRad("flap"), 0.0, "flap reverse target");

        fcs.reset();
        checkClose(fcs.deflectionRad("elevator"), 0.0, "reset elevator");
        checkClose(fcs.deflectionRad("aileron"), 0.0, "reset aileron");
        checkClose(fcs.deflectionRad("rudder"), 0.0, "reset rudder");
        checkClose(fcs.deflectionRad("flap"), 0.0, "reset flap");

        PilotCommand full = new PilotCommand(1.0, 1.0, 1.0, 1.0, 1.0, 1.0);
        fcs.update(full, 0.0);
        checkClose(fcs.deflectionRad("elevator"), 0.0, "dt zero leaves elevator");
        checkClose(fcs.deflectionRad("aileron"), 0.0, "dt zero leaves aileron");
        checkClose(fcs.deflectionRad("rudder"), 0.0, "dt zero leaves rudder");
        checkClose(fcs.deflectionRad("flap"), 0.0, "dt zero leaves flap");
        fcs.update(full, 0.1);
        checkClose(fcs.deflectionRad("elevator"), 0.1, "dt zero then normal elevator");
        checkClose(fcs.deflectionRad("aileron"), 0.2, "dt zero then normal aileron");
        checkClose(fcs.deflectionRad("rudder"), 0.15, "dt zero then normal rudder");
        checkClose(fcs.deflectionRad("flap"), 0.05, "dt zero then normal flap");

        fcs.update(full, 0.1);
        double e = fcs.deflectionRad("elevator");
        double a = fcs.deflectionRad("aileron");
        double r = fcs.deflectionRad("rudder");
        double f = fcs.deflectionRad("flap");
        expectFail(() -> fcs.update(PilotCommand.NEUTRAL, -0.1));
        expectFail(() -> fcs.update(PilotCommand.NEUTRAL, Double.NaN));
        expectFail(() -> fcs.update(PilotCommand.NEUTRAL, Double.POSITIVE_INFINITY));
        expectFail(() -> fcs.update(PilotCommand.NEUTRAL, Double.NEGATIVE_INFINITY));
        checkClose(fcs.deflectionRad("elevator"), e, "bad dt leaves elevator");
        checkClose(fcs.deflectionRad("aileron"), a, "bad dt leaves aileron");
        checkClose(fcs.deflectionRad("rudder"), r, "bad dt leaves rudder");
        checkClose(fcs.deflectionRad("flap"), f, "bad dt leaves flap");

        expectNpe(() -> fcs.update(null, 0.1));
        checkClose(fcs.deflectionRad("elevator"), e, "null command leaves elevator");

        expectFail(() -> fcs.deflectionRad("unknown"));
        expectFail(() -> fcs.deflectionRad(""));
        expectFail(() -> fcs.deflectionRad(" "));
        expectFail(() -> fcs.deflectionRad(null));

        ControlSurfaceSpec asym = new ControlSurfaceSpec("asym", ControlAxis.PITCH, 0.1, 0.5, 1.0);
        FlightControlSystem asymSys = new FlightControlSystem(List.of(asym));
        checkClose(asymSys.deflectionRad("asym"), 0.3, "asym initial zero position");
        PilotCommand negPitch = new PilotCommand(-1.0, 0, 0, 0, 0, 0);
        asymSys.update(negPitch, 0.1);
        checkClose(asymSys.deflectionRad("asym"), 0.2, "asym rate limit");
        asymSys.reset();
        checkClose(asymSys.deflectionRad("asym"), 0.3, "asym reset zero position");

        FlightControlSystem empty = new FlightControlSystem(List.of());
        check(empty.surfaceCount() == 0 && empty.surfaces().isEmpty(), "empty control system");
        empty.update(PilotCommand.NEUTRAL, 0.1);
        empty.reset();
        expectFail(() -> empty.deflectionRad("elevator"));

        expectFail(() -> new FlightControlSystem(null));
        List<ControlSurfaceSpec> withNull = new ArrayList<>();
        withNull.add(elevator);
        withNull.add(null);
        expectFail(() -> new FlightControlSystem(withNull));
        expectFail(() -> new FlightControlSystem(List.of(elevator, elevator)));

        System.out.println("FlightControlSystemTest OK");
    }

    private static void checkClose(double actual, double expected, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-12) {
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

    private static void expectNpe(Runnable action) {
        try {
            action.run();
        } catch (NullPointerException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected NullPointerException");
    }

    private static void expectUnsupported(Runnable action) {
        try {
            action.run();
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected UnsupportedOperationException");
    }
}
