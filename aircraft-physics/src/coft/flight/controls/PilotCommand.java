package coft.flight.controls;

/**
 * 归一化驾驶输入。pitch/roll/yaw 为 [-1,1]，throttle/flap/gear 为 [0,1]。
 * 数值必须有限且落在范围内；越界直接抛错，不做静默钳制。
 */
public record PilotCommand(
        double pitch,
        double roll,
        double yaw,
        double throttle,
        double flap,
        double gear
) {
    public PilotCommand {
        requireRange(pitch, -1.0, 1.0, "pilot.pitch");
        requireRange(roll, -1.0, 1.0, "pilot.roll");
        requireRange(yaw, -1.0, 1.0, "pilot.yaw");
        requireRange(throttle, 0.0, 1.0, "pilot.throttle");
        requireRange(flap, 0.0, 1.0, "pilot.flap");
        requireRange(gear, 0.0, 1.0, "pilot.gear");
    }

    public static final PilotCommand NEUTRAL = new PilotCommand(0, 0, 0, 0, 0, 0);

    public double axisValue(ControlAxis axis) {
        return switch (axis) {
            case PITCH -> pitch;
            case ROLL -> roll;
            case YAW -> yaw;
            case FLAP -> flap;
        };
    }

    private static void requireRange(double value, double min, double max, String what) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(what + " 必须在 [" + min + ", " + max + "] 内: " + value);
        }
    }
}
