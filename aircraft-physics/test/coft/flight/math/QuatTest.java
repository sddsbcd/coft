package coft.flight.math;

public final class QuatTest {
    private QuatTest() {
    }

    public static void main(String[] args) {
        Quat id = new Quat();
        checkQuat(id, 1, 0, 0, 0, "default identity");

        Quat qz = new Quat();
        qz.setFromAxisAngle(new Vec3(0, 0, 1), Math.PI / 2.0);
        checkQuat(qz, Math.sqrt(0.5), 0, 0, Math.sqrt(0.5), "90deg z axis");
        Vec3 v = new Vec3(1, 0, 0);
        qz.rotate(v);
        checkVec(v, 0, 1, 0, "rotate +x to +y");
        qz.rotateInverse(v);
        checkVec(v, 1, 0, 0, "rotateInverse +y to +x");

        Quat qx = new Quat();
        qx.setFromAxisAngle(new Vec3(1, 0, 0), Math.PI / 2.0);
        Quat qxy = new Quat().set(qx).mul(qz);
        Quat qyx = new Quat().set(qz).mul(qx);
        checkQuat(qxy, 0.5, 0.5, -0.5, 0.5, "qx*qz");
        checkQuat(qyx, 0.5, 0.5, 0.5, 0.5, "qz*qx");
        checkVec(new Quat().set(qxy).rotate(new Vec3(0.2, -0.4, 0.7)),
                new Quat().set(qx).rotate(new Quat().set(qz).rotate(new Vec3(0.2, -0.4, 0.7))),
                "mul order composition");

        Vec3 ax1 = new Vec3(1, 2, 3);
        Vec3 ax2 = new Vec3(1, 2, 3);
        ax1.normalize();
        ax2.normalize();
        Quat q1 = new Quat().setFromAxisAngle(ax1, Math.PI / 3.0);
        Quat q2 = new Quat().setFromAxisAngle(ax2, Math.PI / 3.0);
        checkVec(q1.rotate(new Vec3(0.2, -0.4, 0.7)), q2.rotate(new Vec3(0.2, -0.4, 0.7)),
                "axis normalized");
        expectFail(() -> new Quat().setFromAxisAngle(new Vec3(0, 0, 0), 1.0));

        Quat n1 = new Quat(2, 0, 0, 0).normalize();
        checkQuat(n1, 1, 0, 0, 0, "normalize");
        checkQuat(new Quat(0, 0, 0, 0).normalize(), 1, 0, 0, 0, "normalize zero to identity");
        checkQuat(new Quat(1e-13, 0, 0, 0).normalize(), 1, 0, 0, 0, "normalize near zero to identity");
        Quat nan = new Quat(Double.NaN, 0, 0, 0).normalize();
        checkTrue(Double.isNaN(nan.w) && nan.x == 0 && nan.y == 0 && nan.z == 0, "normalize NaN propagates");
        Quat inf = new Quat(Double.POSITIVE_INFINITY, 0, 0, 0).normalize();
        checkTrue(Double.isInfinite(inf.w) && inf.x == 0 && inf.y == 0 && inf.z == 0, "normalize Inf propagates");

        Quat base = new Quat().setFromAxisAngle(new Vec3(0.2, 1.0, -0.4), 0.7);
        Vec3 original = new Vec3(0.3, -0.7, 1.1);
        Vec3 roundTrip = new Vec3(original.x, original.y, original.z);
        base.rotate(roundTrip);
        base.rotateInverse(roundTrip);
        checkVec(roundTrip, original.x, original.y, original.z, "rotate then inverse");

        Quat conj = new Quat().set(base).conjugate();
        checkQuat(new Quat().set(base).mul(conj), 1, 0, 0, 0, "q * conjugate = identity");
        checkVec(new Quat().set(0.5, 0.5, -0.5, 0.25).normalize().conjugate()
                        .rotate(new Vec3(0.3, -0.7, 1.1)),
                new Quat().set(0.5, 0.5, -0.5, 0.25).normalize()
                        .rotateInverse(new Vec3(0.3, -0.7, 1.1)),
                "conjugate rotation equals inverse rotation");

        Vec3 omega = new Vec3(0.3, -0.5, 0.8);
        Quat out = new Quat();
        base.derivative(omega, out);
        Quat expectedDot = new Quat().set(base).mul(new Quat(0, omega.x, omega.y, omega.z));
        expectedDot.w *= 0.5;
        expectedDot.x *= 0.5;
        expectedDot.y *= 0.5;
        expectedDot.z *= 0.5;
        checkQuat(out, expectedDot.w, expectedDot.x, expectedDot.y, expectedDot.z, "derivative = q*omega/2");
        id.derivative(omega, out);
        checkQuat(out, 0, 0.15, -0.25, 0.4, "derivative identity");
        checkVec(new Quat().set(base).rotate(new Vec3(original.x, original.y, original.z)),
                new Quat().set(base).mul(new Quat()).rotate(new Vec3(original.x, original.y, original.z)),
                "identity mul rotate");

        Quat accum = new Quat(1, 0, 0, 0);
        accum.addScaled(new Quat(0, 0.5, 0, 0), 2.0);
        checkQuat(accum, 1, 1, 0, 0, "addScaled");
        Quat copy = new Quat();
        copy.set(base);
        checkQuat(copy, base.w, base.x, base.y, base.z, "set copy");
        checkQuat(copy.setIdentity(), 1, 0, 0, 0, "setIdentity");

        System.out.println("QuatTest OK");
    }

    private static void checkQuat(Quat q, double w, double x, double y, double z, String what) {
        check(q.w, w, what + ".w");
        check(q.x, x, what + ".x");
        check(q.y, y, what + ".y");
        check(q.z, z, what + ".z");
    }

    private static void checkVec(Vec3 v, double x, double y, double z, String what) {
        check(v.x, x, what + ".x");
        check(v.y, y, what + ".y");
        check(v.z, z, what + ".z");
    }

    private static void checkVec(Vec3 actual, Vec3 expected, String what) {
        checkVec(actual, expected.x, expected.y, expected.z, what);
    }

    private static void check(double actual, double expected, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-9) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    private static void checkTrue(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    private static void expectFail(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
