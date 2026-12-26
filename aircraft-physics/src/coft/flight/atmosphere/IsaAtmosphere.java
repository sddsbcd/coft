package coft.flight.atmosphere;

/**
 * ISA 1976 标准大气，P0 支持几何高度 -5000 m 到 86000 m。
 * <p>内部先把几何高度换算成位势高度（R=6356766 m），再按标准层计算；
 * 84.852 km 以上按 186.946 K 等温层延伸到 86 km。</p>
 */
public final class IsaAtmosphere implements Atmosphere {
    public static final IsaAtmosphere STANDARD = new IsaAtmosphere();

    private static final double G0 = 9.80665;
    private static final double R = 287.05287;
    private static final double GAMMA = 1.4;
    private static final double EARTH_RADIUS = 6356766.0;
    private static final double SUTHERLAND_T0 = 273.15;
    private static final double SUTHERLAND_MU0 = 1.716e-5;
    private static final double SUTHERLAND_S = 110.4;

    private static final double[] BASE_H = {
        0.0, 11000.0, 20000.0, 32000.0, 47000.0, 51000.0, 71000.0, 84852.0
    };
    private static final double[] LAPSE = {
        -0.0065, 0.0, 0.001, 0.0028, 0.0, -0.0028, -0.002, 0.0
    };
    private static final double[] BASE_T = {
        288.15, 216.65, 216.65, 228.65, 270.65, 270.65, 214.65, 186.946
    };
    private static final double[] BASE_P = new double[8];

    static {
        BASE_P[0] = 101325.0;
        BASE_P[1] = 22632.06;
        BASE_P[2] = 5474.889;
        BASE_P[3] = 868.0187;
        BASE_P[4] = 110.9063;
        BASE_P[5] = 66.93887;
        BASE_P[6] = 3.956420;
        double topT = BASE_T[6] + LAPSE[6] * (BASE_H[7] - BASE_H[6]);
        BASE_P[7] = BASE_P[6] * Math.pow(topT / BASE_T[6], -G0 / (R * LAPSE[6]));
    }

    @Override
    public double density(double altitudeM) {
        double h = geopotentialChecked(altitudeM);
        return pressureAt(h) / (R * temperatureAt(h));
    }

    @Override
    public double pressure(double altitudeM) {
        return pressureAt(geopotentialChecked(altitudeM));
    }

    @Override
    public double temperature(double altitudeM) {
        return temperatureAt(geopotentialChecked(altitudeM));
    }

    @Override
    public double soundSpeed(double altitudeM) {
        double t = temperatureAt(geopotentialChecked(altitudeM));
        return Math.sqrt(GAMMA * R * t);
    }

    @Override
    public double viscosity(double altitudeM) {
        double t = temperatureAt(geopotentialChecked(altitudeM));
        return SUTHERLAND_MU0 * Math.pow(t / SUTHERLAND_T0, 1.5)
            * (SUTHERLAND_T0 + SUTHERLAND_S) / (t + SUTHERLAND_S);
    }

    private static double geopotentialChecked(double geometricAltitudeM) {
        if (!Double.isFinite(geometricAltitudeM)
            || geometricAltitudeM < -5000.0 || geometricAltitudeM > 86000.0) {
            throw new IllegalArgumentException("ISA 大气高度超出范围: " + geometricAltitudeM);
        }
        return EARTH_RADIUS * geometricAltitudeM / (EARTH_RADIUS + geometricAltitudeM);
    }

    private static int layerIndex(double h) {
        for (int i = BASE_H.length - 1; i >= 0; i--) {
            if (h >= BASE_H[i]) {
                return i;
            }
        }
        return 0;
    }

    private static double temperatureAt(double h) {
        int i = layerIndex(h);
        return BASE_T[i] + LAPSE[i] * (h - BASE_H[i]);
    }

    private static double pressureAt(double h) {
        int i = layerIndex(h);
        double dh = h - BASE_H[i];
        if (LAPSE[i] == 0.0) {
            return BASE_P[i] * Math.exp(-G0 * dh / (R * BASE_T[i]));
        }
        double t = BASE_T[i] + LAPSE[i] * dh;
        return BASE_P[i] * Math.pow(t / BASE_T[i], -G0 / (R * LAPSE[i]));
    }
}
