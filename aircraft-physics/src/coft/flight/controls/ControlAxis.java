package coft.flight.controls;

/**
 * 驾驶轴及其归一化命令范围。
 * PITCH/ROLL/YAW 为 [-1,1]；FLAP 为 [0,1]。GEAR 暂不作为气动控制面轴。
 */
public enum ControlAxis {
    PITCH(-1.0, 1.0),
    ROLL(-1.0, 1.0),
    YAW(-1.0, 1.0),
    FLAP(0.0, 1.0);

    private final double minCommand;
    private final double maxCommand;

    ControlAxis(double minCommand, double maxCommand) {
        this.minCommand = minCommand;
        this.maxCommand = maxCommand;
    }

    public double minCommand() {
        return minCommand;
    }

    public double maxCommand() {
        return maxCommand;
    }
}
