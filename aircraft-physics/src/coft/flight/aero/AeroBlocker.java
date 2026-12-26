package coft.flight.aero;

/**
 * 一个厚方块挡风体（blocker）。
 *
 * center 相对重心 CG，机体轴 FRD；hx/hy/hz 是半尺寸。
 * 姿态四元数 (w, x, y, z) 约定为把盒局部轴旋转到机体轴（与 Quat 相同）。
 */
public record AeroBlocker(
        String id,
        double cx, double cy, double cz,
        double hx, double hy, double hz,
        double qw, double qx, double qy, double qz,
        double k, double attenuationLength, double cd
) {
    public AeroBlocker {
        requireText(id, "blocker.id");
        requireFinite(cx, "blocker.cx");
        requireFinite(cy, "blocker.cy");
        requireFinite(cz, "blocker.cz");
        requirePositive(hx, "blocker.hx");
        requirePositive(hy, "blocker.hy");
        requirePositive(hz, "blocker.hz");

        requireFinite(qw, "blocker.qw");
        requireFinite(qx, "blocker.qx");
        requireFinite(qy, "blocker.qy");
        requireFinite(qz, "blocker.qz");
        double qLen2 = qw * qw + qx * qx + qy * qy + qz * qz;
        if (Math.abs(qLen2 - 1.0) > 1e-6) {
            throw new IllegalArgumentException("blocker.orientation 必须是单位四元数, id=" + id);
        }

        requireFinite(k, "blocker.k");
        if (k < 0.0) {
            throw new IllegalArgumentException("blocker.k 不能为负, id=" + id);
        }
        requirePositive(attenuationLength, "blocker.L");
        requireNonNegative(cd, "blocker.cd");
    }

    private static void requireText(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(what + " 不能为空");
        }
    }

    private static void requireFinite(double value, String what) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(what + " 必须是有限数");
        }
    }

    private static void requirePositive(double value, String what) {
        requireFinite(value, what);
        if (!(value > 0.0)) {
            throw new IllegalArgumentException(what + " 必须大于 0");
        }
    }

    private static void requireNonNegative(double value, String what) {
        requireFinite(value, what);
        if (value < 0.0) {
            throw new IllegalArgumentException(what + " 不能为负");
        }
    }
}
