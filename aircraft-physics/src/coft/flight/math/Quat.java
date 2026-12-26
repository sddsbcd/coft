package coft.flight.math;

/**
 * 单位四元数 (w, x, y, z)，约定表示“机体到世界”的旋转（NED/FRD 右手系）。
 * 方法原地修改，热路径不分配对象。
 */
public final class Quat {
    public double w;
    public double x;
    public double y;
    public double z;

    public Quat() {
        this.w = 1.0;
    }

    public Quat(double w, double x, double y, double z) {
        this.w = w;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public Quat set(double w, double x, double y, double z) {
        this.w = w;
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    public Quat set(Quat o) {
        return set(o.w, o.x, o.y, o.z);
    }

    public Quat setIdentity() {
        return set(1.0, 0.0, 0.0, 0.0);
    }

    /** 归一化；接近零的四元数按单位四元数处理；含 NaN/Inf 时原样返回，让数值错误传播。 */
    public Quat normalize() {
        double len = Math.sqrt(w * w + x * x + y * y + z * z);
        if (!Double.isFinite(len)) {
            return this;
        }
        if (!(len > 1e-12)) {
            return setIdentity();
        }
        double inv = 1.0 / len;
        w *= inv;
        x *= inv;
        y *= inv;
        z *= inv;
        return this;
    }

    /** 共轭；单位四元数下即逆旋转。 */
    public Quat conjugate() {
        x = -x;
        y = -y;
        z = -z;
        return this;
    }

    /** this = this * o。 */
    public Quat mul(Quat o) {
        double nw = w * o.w - x * o.x - y * o.y - z * o.z;
        double nx = w * o.x + x * o.w + y * o.z - z * o.y;
        double ny = w * o.y - x * o.z + y * o.w + z * o.x;
        double nz = w * o.z + x * o.y - y * o.x + z * o.w;
        return set(nw, nx, ny, nz);
    }

    /** 绕指定轴（非零，内部归一化）旋转 angleRad。 */
    public Quat setFromAxisAngle(Vec3 axis, double angleRad) {
        double len = Math.sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z);
        if (!(len > 1e-12)) {
            throw new IllegalArgumentException("axis 不能为零向量");
        }
        double half = angleRad * 0.5;
        double s = Math.sin(half) / len;
        return set(Math.cos(half), axis.x * s, axis.y * s, axis.z * s);
    }

    /** v = q * v * q^-1，原地旋转。 */
    public Vec3 rotate(Vec3 v) {
        double vx = v.x;
        double vy = v.y;
        double vz = v.z;
        double tx = 2.0 * (y * vz - z * vy);
        double ty = 2.0 * (z * vx - x * vz);
        double tz = 2.0 * (x * vy - y * vx);
        v.x = vx + w * tx + (y * tz - z * ty);
        v.y = vy + w * ty + (z * tx - x * tz);
        v.z = vz + w * tz + (x * ty - y * tx);
        return v;
    }

    /** v = q^-1 * v * q，世界到机体旋转，原地。 */
    public Vec3 rotateInverse(Vec3 v) {
        double vx = v.x;
        double vy = v.y;
        double vz = v.z;
        double tx = 2.0 * (-y * vz + z * vy);
        double ty = 2.0 * (-z * vx + x * vz);
        double tz = 2.0 * (-x * vy + y * vx);
        v.x = vx + w * tx + (-y * tz + z * ty);
        v.y = vy + w * ty + (-z * tx + x * tz);
        v.z = vz + w * tz + (-x * ty + y * tx);
        return v;
    }

    /** out = q_dot = 0.5 * q * (0, wx, wy, wz)，用于姿态微分。 */
    public Quat derivative(Vec3 omegaBody, Quat out) {
        double p = omegaBody.x;
        double q = omegaBody.y;
        double r = omegaBody.z;
        double dw = 0.5 * (-x * p - y * q - z * r);
        double dx = 0.5 * (w * p + y * r - z * q);
        double dy = 0.5 * (w * q - x * r + z * p);
        double dz = 0.5 * (w * r + x * q - y * p);
        return out.set(dw, dx, dy, dz);
    }

    /** 供 RK4 组合状态：this += o * s。 */
    public Quat addScaled(Quat o, double s) {
        w += o.w * s;
        x += o.x * s;
        y += o.y * s;
        z += o.z * s;
        return this;
    }
}
