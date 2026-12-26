package coft.flight.controls;

public final class ControlAxisTest {
    private ControlAxisTest() {
    }

    public static void main(String[] args) {
        check(ControlAxis.values().length == 4, "axis count");
        check(ControlAxis.valueOf("PITCH") == ControlAxis.PITCH, "PITCH enum");
        check(ControlAxis.valueOf("ROLL") == ControlAxis.ROLL, "ROLL enum");
        check(ControlAxis.valueOf("YAW") == ControlAxis.YAW, "YAW enum");
        check(ControlAxis.valueOf("FLAP") == ControlAxis.FLAP, "FLAP enum");

        checkRange(ControlAxis.PITCH, -1.0, 1.0);
        checkRange(ControlAxis.ROLL, -1.0, 1.0);
        checkRange(ControlAxis.YAW, -1.0, 1.0);
        checkRange(ControlAxis.FLAP, 0.0, 1.0);

        for (ControlAxis axis : ControlAxis.values()) {
            check(axis.minCommand() <= 0.0 && axis.maxCommand() >= 0.0, "axis contains zero: " + axis);
        }

        System.out.println("ControlAxisTest OK");
    }

    private static void checkRange(ControlAxis axis, double min, double max) {
        check(axis.minCommand() == min, axis + " min");
        check(axis.maxCommand() == max, axis + " max");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }
}
