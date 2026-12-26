package coft.flight.aero;

/**
 * 一个离散气动表面元（cell），数据全部来自飞机包。
 *
 * 坐标：机体轴 FRD，r 与 forceOffset 都相对重心 CG，单位 SI。
 * 局部轴：forward/normal/spanAxis 必须是右手单位正交系：
 * spanAxis = forward × normal。
 */
public record AeroCell(
        String id,
        String group,
        String tableId,
        String emitterGroup,
        String receiverGroup,
        double rx, double ry, double rz,
        double area, double chord, double span,
        double forwardX, double forwardY, double forwardZ,
        double normalX, double normalY, double normalZ,
        double spanAxisX, double spanAxisY, double spanAxisZ,
        double thickness,
        String controlId,
        double controlSign,
        double controlGain,
        double forceOffsetX, double forceOffsetY, double forceOffsetZ
) {
    private static final double AXIS_TOL = 1e-6;

    public AeroCell {
        requireText(id, "cell.id");
        group = group == null ? "" : group;
        requireText(tableId, "cell.tableId");
        emitterGroup = emitterGroup == null ? "" : emitterGroup;
        receiverGroup = receiverGroup == null ? "" : receiverGroup;

        requireFinite(rx, "cell.rx");
        requireFinite(ry, "cell.ry");
        requireFinite(rz, "cell.rz");
        requirePositive(area, "cell.area");
        requirePositive(chord, "cell.chord");
        requirePositive(span, "cell.span");
        requireNonNegative(thickness, "cell.thickness");

        requireFinite(forwardX, "cell.forwardX");
        requireFinite(forwardY, "cell.forwardY");
        requireFinite(forwardZ, "cell.forwardZ");
        requireFinite(normalX, "cell.normalX");
        requireFinite(normalY, "cell.normalY");
        requireFinite(normalZ, "cell.normalZ");
        requireFinite(spanAxisX, "cell.spanAxisX");
        requireFinite(spanAxisY, "cell.spanAxisY");
        requireFinite(spanAxisZ, "cell.spanAxisZ");

        requireUnit(forwardX, forwardY, forwardZ, "cell.forward");
        requireUnit(normalX, normalY, normalZ, "cell.normal");
        requireUnit(spanAxisX, spanAxisY, spanAxisZ, "cell.spanAxis");

        double forwardDotNormal = forwardX * normalX + forwardY * normalY + forwardZ * normalZ;
        if (Math.abs(forwardDotNormal) > AXIS_TOL) {
            throw new IllegalArgumentException("cell.forward 与 cell.normal 必须正交, id=" + id);
        }

        double crossX = forwardY * normalZ - forwardZ * normalY;
        double crossY = forwardZ * normalX - forwardX * normalZ;
        double crossZ = forwardX * normalY - forwardY * normalX;
        if (Math.abs(crossX - spanAxisX) > AXIS_TOL
                || Math.abs(crossY - spanAxisY) > AXIS_TOL
                || Math.abs(crossZ - spanAxisZ) > AXIS_TOL) {
            throw new IllegalArgumentException(
                    "cell.spanAxis 必须等于 forward × normal（右手系）, id=" + id);
        }

        if (controlId == null || controlId.isBlank()) {
            controlId = null;
            controlSign = 1.0;
            controlGain = 1.0;
        } else {
            requireFinite(controlSign, "cell.controlSign");
            requireFinite(controlGain, "cell.controlGain");
        }

        requireFinite(forceOffsetX, "cell.forceOffsetX");
        requireFinite(forceOffsetY, "cell.forceOffsetY");
        requireFinite(forceOffsetZ, "cell.forceOffsetZ");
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

    private static void requireUnit(double x, double y, double z, String what) {
        double len2 = x * x + y * y + z * z;
        if (!Double.isFinite(len2) || Math.abs(len2 - 1.0) > AXIS_TOL) {
            throw new IllegalArgumentException(what + " 必须是单位向量");
        }
    }
}
