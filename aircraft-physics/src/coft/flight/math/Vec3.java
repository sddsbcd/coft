package coft.flight.math;

/** 3D double 向量，方法均为原地修改，便于物理热路径零分配。 */
public final class Vec3 {
    public double x;
    public double y;
    public double z;

    public Vec3() {
    }

    public Vec3(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public Vec3 set(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    public Vec3 set(Vec3 o) {
        return set(o.x, o.y, o.z);
    }

    public Vec3 setZero() {
        return set(0.0, 0.0, 0.0);
    }

    public Vec3 add(Vec3 o) {
        x += o.x;
        y += o.y;
        z += o.z;
        return this;
    }

    public Vec3 sub(Vec3 o) {
        x -= o.x;
        y -= o.y;
        z -= o.z;
        return this;
    }

    public Vec3 scale(double s) {
        x *= s;
        y *= s;
        z *= s;
        return this;
    }

    public Vec3 addScaled(Vec3 o, double s) {
        x += o.x * s;
        y += o.y * s;
        z += o.z * s;
        return this;
    }

    public double dot(Vec3 o) {
        return x * o.x + y * o.y + z * o.z;
    }

    /** this = this × o。 */
    public Vec3 cross(Vec3 o) {
        double nx = y * o.z - z * o.y;
        double ny = z * o.x - x * o.z;
        double nz = x * o.y - y * o.x;
        x = nx;
        y = ny;
        z = nz;
        return this;
    }

    public double lengthSquared() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.sqrt(lengthSquared());
    }

    /** 零向量保持不变。 */
    public Vec3 normalize() {
        double len = length();
        if (len > 0.0) {
            scale(1.0 / len);
        }
        return this;
    }
}
