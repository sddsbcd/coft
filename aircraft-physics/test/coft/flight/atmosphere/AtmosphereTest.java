package coft.flight.atmosphere;

public final class AtmosphereTest {
    private AtmosphereTest() {
    }

    private static final double R_AIR = 287.05287;
    private static final double R_EARTH = 6356766.0;
    private static final double T0 = 288.15;
    private static final double P0 = 101325.0;

    public static void main(String[] args) {
        IsaAtmosphere isa = IsaAtmosphere.STANDARD;

        checkClose(isa.temperature(0), T0, 1e-9, "ISA sea-level T");
        checkClose(isa.pressure(0), P0, 1e-9, "ISA sea-level p");
        checkRel(isa.density(0), P0 / (R_AIR * T0), 1e-9, "ISA sea-level rho");
        checkRel(isa.soundSpeed(0), Math.sqrt(1.4 * R_AIR * T0), 1e-9, "ISA sea-level a");
        checkRel(isa.viscosity(0), 1.78938e-5, 1e-3, "ISA sea-level mu");

        double[] layerH = {11000, 20000, 32000, 47000, 51000, 71000, 84852};
        double[] layerT = {216.65, 216.65, 228.65, 270.65, 270.65, 214.65, 186.946};
        double[] layerP = {22632.06, 5474.889, 868.0187, 110.9063, 66.93887, Double.NaN, Double.NaN};
        for (int i = 0; i < layerH.length; i++) {
            double geom = geometricForGeopotential(layerH[i]);
            checkClose(isa.temperature(geom), layerT[i], 1e-6, "ISA layer T H=" + layerH[i]);
            if (Double.isFinite(layerP[i])) {
                checkRel(isa.pressure(geom), layerP[i], 5e-6, "ISA layer p H=" + layerH[i]);
            } else {
                checkTrue(Double.isFinite(isa.pressure(geom)) && isa.pressure(geom) > 0,
                        "ISA top pressure finite H=" + layerH[i]);
                checkRel(isa.density(geom), isa.pressure(geom) / (R_AIR * layerT[i]), 1e-9,
                        "ISA top rho H=" + layerH[i]);
            }
            checkTrue(isa.density(geom) > 0 && isa.soundSpeed(geom) > 0 && isa.viscosity(geom) > 0,
                    "ISA positive fields H=" + layerH[i]);
        }

        double top = 86000.0;
        checkTrue(Double.isFinite(isa.pressure(top)) && isa.pressure(top) > 0, "ISA 86000 pressure");
        checkClose(isa.temperature(top), 186.946, 1e-9, "ISA 86000 temperature");
        checkRel(isa.density(top), isa.pressure(top) / (R_AIR * 186.946), 1e-9, "ISA 86000 density");
        checkRel(isa.soundSpeed(top), Math.sqrt(1.4 * R_AIR * 186.946), 1e-9, "ISA 86000 sound speed");
        checkTrue(Double.isFinite(isa.viscosity(top)) && isa.viscosity(top) > 0, "ISA 86000 viscosity");

        checkTrue(Double.isFinite(isa.temperature(-5000)), "ISA -5000 accepted");
        checkTrue(Double.isFinite(isa.pressure(-5000)), "ISA -5000 pressure accepted");
        expectFail(() -> isa.temperature(-5001));
        expectFail(() -> isa.temperature(86001));
        expectFail(() -> isa.pressure(Double.NaN));
        expectFail(() -> isa.density(Double.POSITIVE_INFINITY));
        expectFail(() -> isa.soundSpeed(Double.NEGATIVE_INFINITY));
        expectFail(() -> isa.viscosity(Double.NaN));

        double[] samples = {-5000, 0, 1000, 5000, 86000};
        ConstantAtmosphere sea = ConstantAtmosphere.SEA_LEVEL;
        for (double h : samples) {
            checkClose(sea.density(h), 1.225, 0, "sea rho h=" + h);
            checkClose(sea.pressure(h), 101325.0, 0, "sea p h=" + h);
            checkClose(sea.temperature(h), 288.15, 0, "sea T h=" + h);
            checkClose(sea.soundSpeed(h), Math.sqrt(1.4 * R_AIR * 288.15), 1e-9, "sea a h=" + h);
            checkRel(sea.viscosity(h), 1.78938e-5, 1e-3, "sea mu h=" + h);
        }

        ConstantAtmosphere custom2 = new ConstantAtmosphere(1.0, 300.0);
        checkClose(custom2.density(1234), 1.0, 0, "custom2 rho");
        checkClose(custom2.temperature(1234), 300.0, 0, "custom2 T");
        checkClose(custom2.pressure(1234), R_AIR * 300.0, 1e-9, "custom2 p ideal gas");
        ConstantAtmosphere custom3 = new ConstantAtmosphere(0.8, 80000.0, 280.0);
        checkClose(custom3.density(0), 0.8, 0, "custom3 rho");
        checkClose(custom3.pressure(0), 80000.0, 0, "custom3 p");
        checkClose(custom3.temperature(0), 280.0, 0, "custom3 T");

        expectFail(() -> new ConstantAtmosphere(0.0, 300.0));
        expectFail(() -> new ConstantAtmosphere(-1.0, 300.0));
        expectFail(() -> new ConstantAtmosphere(Double.NaN, 300.0));
        expectFail(() -> new ConstantAtmosphere(1.0, 300.0, 0.0));
        expectFail(() -> new ConstantAtmosphere(1.0, -1.0, 300.0));
        expectFail(() -> new ConstantAtmosphere(1.0, 300.0, Double.POSITIVE_INFINITY));
        expectFail(() -> custom3.density(Double.NaN));
        expectFail(() -> custom3.pressure(Double.POSITIVE_INFINITY));
        expectFail(() -> custom3.temperature(Double.NEGATIVE_INFINITY));

        System.out.println("AtmosphereTest OK");
    }

    private static double geometricForGeopotential(double geopotentialM) {
        return R_EARTH * geopotentialM / (R_EARTH - geopotentialM);
    }

    private static void checkRel(double actual, double expected, double relTol, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > relTol * Math.abs(expected)) {
            throw new AssertionError(what + ": expected ~" + expected + ", got " + actual);
        }
    }

    private static void checkClose(double actual, double expected, double absTol, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > absTol) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    private static void checkTrue(boolean ok, String what) {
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
