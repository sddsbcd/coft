package coft.flight.controls;

public final class ControlSurfaceSpecTest {
    private ControlSurfaceSpecTest() {
    }

    public static void main(String[] args) {
        ControlSurfaceSpec elevator = new ControlSurfaceSpec("elevator", ControlAxis.PITCH, -0.4, 0.4, 1.0);
        check("elevator".equals(elevator.id()), "id");
        check(elevator.axis() == ControlAxis.PITCH, "axis");
        check(elevator.minRad() == -0.4 && elevator.maxRad() == 0.4, "range");
        check(elevator.rateRadPerSec() == 1.0, "rate");
        checkClose(elevator.targetRad(-1.0), -0.4, "elevator min command");
        checkClose(elevator.targetRad(-0.5), -0.2, "elevator -0.5");
        checkClose(elevator.targetRad(0.0), 0.0, "elevator zero command");
        checkClose(elevator.targetRad(0.5), 0.2, "elevator 0.5");
        checkClose(elevator.targetRad(1.0), 0.4, "elevator max command");
        checkClose(elevator.zeroCommandRad(), 0.0, "elevator zero position");

        ControlSurfaceSpec asymmetric = new ControlSurfaceSpec("asym", ControlAxis.PITCH, 0.1, 0.5, 2.0);
        checkClose(asymmetric.targetRad(-1.0), 0.1, "asym min");
        checkClose(asymmetric.targetRad(0.0), 0.3, "asym zero");
        checkClose(asymmetric.targetRad(1.0), 0.5, "asym max");
        checkClose(asymmetric.zeroCommandRad(), 0.3, "asym zero position");

        ControlSurfaceSpec flap = new ControlSurfaceSpec("flap", ControlAxis.FLAP, 0.0, 0.5, 0.2);
        checkClose(flap.targetRad(0.0), 0.0, "flap zero");
        checkClose(flap.targetRad(0.25), 0.125, "flap 0.25");
        checkClose(flap.targetRad(0.5), 0.25, "flap 0.5");
        checkClose(flap.targetRad(1.0), 0.5, "flap max");
        checkClose(flap.zeroCommandRad(), 0.0, "flap zero position");

        ControlSurfaceSpec aileron = new ControlSurfaceSpec("aileron", ControlAxis.ROLL, -0.3, 0.3, 2.0);
        checkClose(aileron.targetRad(-1.0), -0.3, "aileron min");
        checkClose(aileron.targetRad(1.0), 0.3, "aileron max");

        expectFail(() -> elevator.targetRad(Double.NaN));
        expectFail(() -> elevator.targetRad(Double.POSITIVE_INFINITY));
        expectFail(() -> elevator.targetRad(-1.01));
        expectFail(() -> elevator.targetRad(1.01));
        expectFail(() -> flap.targetRad(-0.01));
        expectFail(() -> flap.targetRad(1.01));

        expectFail(() -> new ControlSurfaceSpec(null, ControlAxis.PITCH, -1, 1, 1));
        expectFail(() -> new ControlSurfaceSpec(" ", ControlAxis.PITCH, -1, 1, 1));
        expectFail(() -> new ControlSurfaceSpec("x", null, -1, 1, 1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, Double.NaN, 1, 1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, -1, Double.POSITIVE_INFINITY, 1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, 1, 1, 1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, 1, -1, 1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, -1, 1, 0));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, -1, 1, -1));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, -1, 1, Double.NaN));
        expectFail(() -> new ControlSurfaceSpec("x", ControlAxis.PITCH, -1, 1, Double.POSITIVE_INFINITY));

        System.out.println("ControlSurfaceSpecTest OK");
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
}
