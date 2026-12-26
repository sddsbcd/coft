package coft.flight.aircraft;

import coft.flight.math.Vec3;

/**
 * 飞机质量与重心处完整惯量张量，体轴 FRD，单位 kg / kg·m²。
 * <p>惯量矩阵按以下顺序给出：
 * {@code I = [[ixx, ixy, ixz], [ixy, iyy, iyz], [ixz, iyz, izz]]}。
 * 三个 off-diagonal 是矩阵元素本身；若数据给的是产品惯量
 * （如 {@code Ixy* = ∫xy dm}），装载时必须取负号后再传入。</p>
 * <p>位置 r 均相对重心 CG；CG  datum 到 CG 的换算由 AircraftSpec/内容包装载层负责。</p>
 */
public final class MassProperties {
    private final double massKg;
    private final double ixx;
    private final double ixy;
    private final double ixz;
    private final double iyy;
    private final double iyz;
    private final double izz;
    private final double invIxx;
    private final double invIxy;
    private final double invIxz;
    private final double invIyy;
    private final double invIyz;
    private final double invIzz;

    public MassProperties(double massKg, double ixx, double iyy, double izz) {
        this(massKg, ixx, iyy, izz, 0.0, 0.0, 0.0);
    }

    public MassProperties(double massKg, double ixx, double iyy, double izz,
                          double ixy, double ixz, double iyz) {
        if (!Double.isFinite(massKg) || massKg <= 0.0) {
            throw new IllegalArgumentException("质量必须为正有限值: " + massKg);
        }
        if (!Double.isFinite(ixx) || !Double.isFinite(iyy) || !Double.isFinite(izz)
            || !Double.isFinite(ixy) || !Double.isFinite(ixz) || !Double.isFinite(iyz)) {
            throw new IllegalArgumentException("惯量张量元素必须为有限值");
        }
        double minor2 = ixx * iyy - ixy * ixy;
        double det = ixx * (iyy * izz - iyz * iyz)
            - ixy * (ixy * izz - iyz * ixz)
            + ixz * (ixy * iyz - iyy * ixz);
        if (!Double.isFinite(minor2) || !Double.isFinite(det)
            || ixx <= 0.0 || minor2 <= 0.0 || det <= 0.0) {
            throw new IllegalArgumentException("惯量张量必须对称正定");
        }
        this.massKg = massKg;
        this.ixx = ixx;
        this.ixy = ixy;
        this.ixz = ixz;
        this.iyy = iyy;
        this.iyz = iyz;
        this.izz = izz;

        double cof00 = iyy * izz - iyz * iyz;
        double cof01 = ixz * iyz - ixy * izz;
        double cof02 = ixy * iyz - ixz * iyy;
        double cof11 = ixx * izz - ixz * ixz;
        double cof12 = ixy * ixz - ixx * iyz;
        double cof22 = ixx * iyy - ixy * ixy;
        this.invIxx = cof00 / det;
        this.invIxy = cof01 / det;
        this.invIxz = cof02 / det;
        this.invIyy = cof11 / det;
        this.invIyz = cof12 / det;
        this.invIzz = cof22 / det;
    }

    public static MassProperties ofDiagonal(double massKg, double ixx, double iyy, double izz) {
        return new MassProperties(massKg, ixx, iyy, izz);
    }

    public double massKg() {
        return massKg;
    }

    public double ixx() {
        return ixx;
    }

    public double ixy() {
        return ixy;
    }

    public double ixz() {
        return ixz;
    }

    public double iyy() {
        return iyy;
    }

    public double iyz() {
        return iyz;
    }

    public double izz() {
        return izz;
    }

    /** out = I * omega；不分配对象，允许 out 与入参是同一对象。 */
    public Vec3 inertiaMul(Vec3 omega, Vec3 out) {
        double x = ixx * omega.x + ixy * omega.y + ixz * omega.z;
        double y = ixy * omega.x + iyy * omega.y + iyz * omega.z;
        double z = ixz * omega.x + iyz * omega.y + izz * omega.z;
        return out.set(x, y, z);
    }

    /** out = I^-1 * v；不分配对象，允许 out 与入参是同一对象。 */
    public Vec3 inverseInertiaMul(Vec3 v, Vec3 out) {
        double x = invIxx * v.x + invIxy * v.y + invIxz * v.z;
        double y = invIxy * v.x + invIyy * v.y + invIyz * v.z;
        double z = invIxz * v.x + invIyz * v.y + invIzz * v.z;
        return out.set(x, y, z);
    }

    /**
     * 欧拉方程：out = I^-1 * (momentBody - omegaBody × (I * omegaBody))。
     * 三项均为体轴、相对 CG；不分配对象。
     */
    public Vec3 angularAcceleration(Vec3 momentBody, Vec3 omegaBody, Vec3 out) {
        double wx = omegaBody.x;
        double wy = omegaBody.y;
        double wz = omegaBody.z;
        double hx = ixx * wx + ixy * wy + ixz * wz;
        double hy = ixy * wx + iyy * wy + iyz * wz;
        double hz = ixz * wx + iyz * wy + izz * wz;
        double gx = wy * hz - wz * hy;
        double gy = wz * hx - wx * hz;
        double gz = wx * hy - wy * hx;
        double mx = momentBody.x - gx;
        double my = momentBody.y - gy;
        double mz = momentBody.z - gz;
        double ax = invIxx * mx + invIxy * my + invIxz * mz;
        double ay = invIxy * mx + invIyy * my + invIyz * mz;
        double az = invIxz * mx + invIyz * my + invIzz * mz;
        return out.set(ax, ay, az);
    }
}
