package coft.flight.aircraft;

import coft.flight.controls.PilotCommand;

/**
 * 静态配平结果。
 *
 * <p>平飞配平采用机翼水平、无侧滑、航向正北的约定；此时配平迎角同时就是俯仰姿态角
 *（绕机体 +Y 轴抬头）。{@code pitch/roll/yaw} 控制轴未被包定义时保持为初始猜测；
 * 无发动机时油门保持为初始猜测。所有残差都是相对值：力除以重量 W，力矩除以 W×1 m。</p>
 */
public record TrimResult(
        double altitudeM,
        double speedMps,
        double angleOfAttackRad,
        PilotCommand command,
        boolean converged,
        int iterations,
        double forceResidualRel,
        double momentResidualRel
) {
    public TrimResult {
        requireFinite(altitudeM, "altitudeM");
        if (!Double.isFinite(speedMps) || !(speedMps > 0.0)) {
            throw new IllegalArgumentException("speedMps 必须大于 0: " + speedMps);
        }
        requireFinite(angleOfAttackRad, "angleOfAttackRad");
        if (command == null) {
            throw new IllegalArgumentException("command 不能为 null");
        }
        if (iterations < 0) {
            throw new IllegalArgumentException("iterations 不能小于 0");
        }
        requireResidual(forceResidualRel, "forceResidualRel");
        requireResidual(momentResidualRel, "momentResidualRel");
    }

    private static void requireResidual(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(what + " 必须是非负有限值: " + value);
        }
    }

    private static void requireFinite(double value, String what) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(what + " 必须是有限数: " + value);
        }
    }
}
