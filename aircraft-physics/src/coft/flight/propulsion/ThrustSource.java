package coft.flight.propulsion;

/**
 * 一个简单推力源：位置、体轴推力方向、最大推力。
 *
 * <p>位置 r 相对重心 CG，体轴 FRD（m）；方向是体轴单位向量；
 * 当前推力 = throttle * maxThrustN * direction，作用于 r。</p>
 */
public record ThrustSource(
        String id,
        double rx, double ry, double rz,
        double dirX, double dirY, double dirZ,
        double maxThrustN
) {
    private static final double UNIT_TOL = 1e-6;

    public ThrustSource {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("thrustSource.id 不能为空");
        }
        requireFinite(rx, "thrustSource.rx");
        requireFinite(ry, "thrustSource.ry");
        requireFinite(rz, "thrustSource.rz");
        requireFinite(dirX, "thrustSource.dirX");
        requireFinite(dirY, "thrustSource.dirY");
        requireFinite(dirZ, "thrustSource.dirZ");
        double len2 = dirX * dirX + dirY * dirY + dirZ * dirZ;
        if (!Double.isFinite(len2) || Math.abs(len2 - 1.0) > UNIT_TOL) {
            throw new IllegalArgumentException("thrustSource.direction 必须是单位向量, id=" + id);
        }
        requireFinite(maxThrustN, "thrustSource.maxThrustN");
        if (!(maxThrustN > 0.0)) {
            throw new IllegalArgumentException("thrustSource.maxThrustN 必须大于 0, id=" + id);
        }
    }

    private static void requireFinite(double value, String what) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(what + " 必须是有限数");
        }
    }
}
