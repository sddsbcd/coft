package coft.flight.controls;

public final class PilotCommandTest {
    private PilotCommandTest() {
    }

    public static void main(String[] args) {
        PilotCommand neutral = PilotCommand.NEUTRAL;
        check(neutral.pitch() == 0 && neutral.roll() == 0 && neutral.yaw() == 0, "neutral stick");
        check(neutral.throttle() == 0 && neutral.flap() == 0 && neutral.gear() == 0, "neutral throttle/flap/gear");
        for (ControlAxis axis : ControlAxis.values()) {
            check(neutral.axisValue(axis) == 0.0, "neutral axis " + axis);
        }

        PilotCommand command = new PilotCommand(-1.0, 1.0, -0.5, 0.25, 0.5, 1.0);
        check(command.pitch() == -1.0 && command.roll() == 1.0 && command.yaw() == -0.5, "stick accessors");
        check(command.throttle() == 0.25 && command.flap() == 0.5 && command.gear() == 1.0, "other accessors");
        check(command.axisValue(ControlAxis.PITCH) == -1.0, "PITCH axis");
        check(command.axisValue(ControlAxis.ROLL) == 1.0, "ROLL axis");
        check(command.axisValue(ControlAxis.YAW) == -0.5, "YAW axis");
        check(command.axisValue(ControlAxis.FLAP) == 0.5, "FLAP axis");

        PilotCommand bounds = new PilotCommand(1.0, -1.0, 1.0, 0.0, 1.0, 0.0);
        check(bounds.pitch() == 1.0 && bounds.roll() == -1.0 && bounds.yaw() == 1.0, "stick bounds");
        check(bounds.throttle() == 0.0 && bounds.flap() == 1.0 && bounds.gear() == 0.0, "other bounds");
        new PilotCommand(-0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

        expectFail(() -> new PilotCommand(-1.01, 0, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(1.01, 0, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(Double.NaN, 0, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(Double.POSITIVE_INFINITY, 0, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, -1.01, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, 1.01, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, Double.NaN, 0, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, -1.01, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, 1.01, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, Double.NEGATIVE_INFINITY, 0, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, -0.01, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, 1.01, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, Double.NaN, 0, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, -0.01, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, 1.01, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, Double.POSITIVE_INFINITY, 0));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, 0, -0.01));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, 0, 1.01));
        expectFail(() -> new PilotCommand(0, 0, 0, 0, 0, Double.NaN));

        System.out.println("PilotCommandTest OK");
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
