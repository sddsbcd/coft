package coft.flight.math;

public final class Vec3Test {
    public static void main(String[] args) {
        Vec3 a = new Vec3(1.0, 2.0, 3.0);
        Vec3 b = new Vec3(4.0, 5.0, 6.0);

        checkVec(a, 1.0, 2.0, 3.0, "构造");
        checkVec(new Vec3(1, 2, 3).add(new Vec3(4, 5, 6)), 5.0, 7.0, 9.0, "加法");
        checkVec(new Vec3(1, 2, 3).sub(new Vec3(4, 5, 6)), -3.0, -3.0, -3.0, "减法");
        check(new Vec3(1, 2, 3).dot(new Vec3(4, 5, 6)), 32.0, "点积");
        checkVec(new Vec3(1, 2, 3).cross(new Vec3(4, 5, 6)), -3.0, 6.0, -3.0, "叉积");
        check(new Vec3(3, 4, 0).length(), 5.0, "长度");
        checkVec(new Vec3(3, 4, 0).normalize(), 0.6, 0.8, 0.0, "归一化");
        checkVec(new Vec3(1, 2, 3).addScaled(new Vec3(2, 0, -1), 2.0), 5.0, 2.0, 1.0, "缩放累加");
        checkVec(new Vec3(0, 0, 0).normalize(), 0.0, 0.0, 0.0, "零向量归一化");

        System.out.println("Vec3Test OK");
    }

    private static void checkVec(Vec3 actual, double x, double y, double z, String what) {
        check(actual.x, x, what + ".x");
        check(actual.y, y, what + ".y");
        check(actual.z, z, what + ".z");
    }

    private static void check(double actual, double expected, String what) {
        if (Math.abs(actual - expected) > 1e-12) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }
}
