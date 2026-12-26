package coft.flight.controls;

/**
 * 一个控制面的行程和速率限制。
 *
 * <p>归一化轴命令按轴的命令范围线性映射到 [minRad, maxRad]；例如升降舵用
 * min=-0.4/max=0.4，襟翼用 min=0/max=0.5。cell 的 controlSign/controlGain 负责
 * 同一控制面在不同 cell 上的方向/增益；本类不重复做符号翻转。</p>
 */
public record ControlSurfaceSpec(
        String id,
        ControlAxis axis,
        double minRad,
        double maxRad,
        double rateRadPerSec
) {
    public ControlSurfaceSpec {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("controlSurface.id 不能为空");
        }
        if (axis == null) {
            throw new IllegalArgumentException("controlSurface.axis 不能为 null");
        }
        requireFinite(minRad, "controlSurface.minRad");
        requireFinite(maxRad, "controlSurface.maxRad");
        if (!(minRad < maxRad)) {
            throw new IllegalArgumentException("controlSurface 需要 minRad < maxRad: " + id);
        }
        requireFinite(rateRadPerSec, "controlSurface.rateRadPerSec");
        if (!(rateRadPerSec > 0.0)) {
            throw new IllegalArgumentException("controlSurface.rateRadPerSec 必须大于 0: " + id);
        }
    }

    /** 把该轴的归一化命令映射成目标偏角（rad），命令必须在轴范围内。 */
    public double targetRad(double axisCommand) {
        if (!Double.isFinite(axisCommand)) {
            throw new IllegalArgumentException("axisCommand 必须是有限数");
        }
        if (axisCommand < axis.minCommand() || axisCommand > axis.maxCommand()) {
            throw new IllegalArgumentException("axisCommand 超出轴范围: " + axisCommand);
        }
        double t = (axisCommand - axis.minCommand())
                / (axis.maxCommand() - axis.minCommand());
        return minRad + t * (maxRad - minRad);
    }

    /** 轴命令为 0 时的偏角；也是控制系统的初始位置。 */
    public double zeroCommandRad() {
        return targetRad(0.0);
    }

    private static void requireFinite(double value, String what) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(what + " 必须是有限数");
        }
    }
}
