package coft.flight.aero;

public final class AeroTableTest {
    private AeroTableTest() {
    }

    public static void main(String[] args) {
        double[] alpha = {-0.5, -0.1, 0.2, 0.5};
        double[] cl = {-0.4, 0.05, 0.6, 1.2};
        double[] cd = {0.08, 0.02, 0.05, 0.12};
        double[] cm = {0.01, 0.0, -0.03, -0.06};
        AeroTable table = new AeroTable(alpha, cl, cd, cm);

        check(table.sampleCount() == 4, "sample count");
        check(table.alphaMinRad() == -0.5 && table.alphaMaxRad() == 0.5, "alpha bounds");

        double[] out = new double[3];
        table.sample(-0.5, out);
        checkArray(out, -0.4, 0.08, 0.01, "sample first endpoint");
        table.sample(0.5, out);
        checkArray(out, 1.2, 0.12, -0.06, "sample last endpoint");
        table.sample(0.2, out);
        checkArray(out, 0.6, 0.05, -0.03, "sample exact interior node");
        table.sample(0.35, out);
        checkArray(out, 0.9, 0.085, -0.045, "linear interpolation 0.2..0.5");
        table.sample(-0.3, out);
        checkArray(out, -0.175, 0.05, 0.005, "linear interpolation -0.5..-0.1");
        table.sample(-1.0, out);
        checkArray(out, -0.4, 0.08, 0.01, "clamp below");
        table.sample(1.0, out);
        checkArray(out, 1.2, 0.12, -0.06, "clamp above");

        checkClose(table.cl(0.35), 0.9, "cl convenience");
        checkClose(table.cd(0.35), 0.085, "cd convenience");
        checkClose(table.cm(0.35), -0.045, "cm convenience");

        double[] out4 = {9, 9, 9, 77};
        table.sample(0.05, out4);
        checkClose(out4[0], 0.325, "out4 cl");
        checkClose(out4[1], 0.035, "out4 cd");
        checkClose(out4[2], -0.015, "out4 cm");

        AeroTable noCm = new AeroTable(new double[] {-0.2, 0.2}, new double[] {-0.1, 0.1}, new double[] {0.02, 0.04});
        check(noCm.cm(-0.2) == 0.0 && noCm.cm(0.0) == 0.0 && noCm.cm(0.2) == 0.0, "default cm zero");
        noCm.sample(0.0, out);
        checkArray(out, 0.0, 0.03, 0.0, "no cm interpolation");
        AeroTable nullCm = new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0, 1}, null);
        check(nullCm.cm(0.5) == 0.0, "explicit null cm defaults zero");

        double[] alphaCopy = {-0.5, -0.1, 0.2, 0.5};
        double[] clCopy = {-0.4, 0.05, 0.6, 1.2};
        double[] cdCopy = {0.08, 0.02, 0.05, 0.12};
        double[] cmCopy = {0.01, 0.0, -0.03, -0.06};
        AeroTable isolated = new AeroTable(alphaCopy, clCopy, cdCopy, cmCopy);
        alphaCopy[0] = 999;
        clCopy[0] = 999;
        cdCopy[0] = 999;
        cmCopy[0] = 999;
        isolated.sample(-0.5, out);
        checkArray(out, -0.4, 0.08, 0.01, "constructor defensive copy");

        expectFail(() -> new AeroTable(null, new double[] {0, 1}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, null, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, 1}, null));
        expectFail(() -> new AeroTable(new double[] {0}, new double[] {0}, new double[] {0}));
        expectFail(() -> new AeroTable(new double[] {0, 1, 2}, new double[] {0, 1}, new double[] {0, 1, 2}));
        expectFail(() -> new AeroTable(new double[] {0, 1, 2}, new double[] {0, 1, 2}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1, 2}, new double[] {0, 1, 2}, new double[] {0, 1, 2}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, Double.NaN}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0, Double.POSITIVE_INFINITY}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0, 1}, new double[] {0, Double.NEGATIVE_INFINITY}));
        expectFail(() -> new AeroTable(new double[] {0, 0}, new double[] {0, 1}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, -1}, new double[] {0, 1}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {Double.NaN, 1}, new double[] {0, 1}, new double[] {0, 1}));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0, 1}).sample(Double.NaN, out));
        expectFail(() -> new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0, 1}).sample(Double.POSITIVE_INFINITY, out));
        expectFail(() -> table.sample(0.0, null));
        expectFail(() -> table.sample(0.0, new double[2]));

        System.out.println("AeroTableTest OK");
    }

    private static void checkArray(double[] actual, double a, double b, double c, String what) {
        checkClose(actual[0], a, what + "[0]");
        checkClose(actual[1], b, what + "[1]");
        checkClose(actual[2], c, what + "[2]");
    }

    private static void checkClose(double actual, double expected, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-12) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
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
