package coft.flight.atmosphere;

/**
 * 常值大气，P0 用于简化自检和均匀场。
 */
public final class ConstantAtmosphere implements Atmosphere {
    public static final ConstantAtmosphere SEA_LEVEL =
        new ConstantAtmosphere(1.225, 101325.0, 288.15);

    private static final double R = 287.05287;
    private static final double GAMMA = 1.4;
    private static final double SUTHERLAND_T0 = 273.15;
    private static final double SUTHERLAND_MU0 = 1.716e-5;
    private static final double SUTHERLAND_S = 110.4;

    private final double density;
    private final double pressure;
    private final double temperature;
    private final double soundSpeed;
    private final double viscosity;

    public ConstantAtmosphere(double density, double pressure, double temperature) {
        if (!Double.isFinite(density) || density <= 0.0) {
            throw new IllegalArgumentException("密度必须为正有限值: " + density);
        }
        if (!Double.isFinite(pressure) || pressure <= 0.0) {
            throw new IllegalArgumentException("压力必须为正有限值: " + pressure);
        }
        if (!Double.isFinite(temperature) || temperature <= 0.0) {
            throw new IllegalArgumentException("温度必须为正有限值: " + temperature);
        }
        this.density = density;
        this.pressure = pressure;
        this.temperature = temperature;
        this.soundSpeed = Math.sqrt(GAMMA * R * temperature);
        this.viscosity = SUTHERLAND_MU0 * Math.pow(temperature / SUTHERLAND_T0, 1.5)
            * (SUTHERLAND_T0 + SUTHERLAND_S) / (temperature + SUTHERLAND_S);
    }

    public ConstantAtmosphere(double density, double temperature) {
        this(density, density * R * temperature, temperature);
    }

    @Override
    public double density(double altitudeM) {
        checkAltitude(altitudeM);
        return density;
    }

    @Override
    public double pressure(double altitudeM) {
        checkAltitude(altitudeM);
        return pressure;
    }

    @Override
    public double temperature(double altitudeM) {
        checkAltitude(altitudeM);
        return temperature;
    }

    @Override
    public double soundSpeed(double altitudeM) {
        checkAltitude(altitudeM);
        return soundSpeed;
    }

    @Override
    public double viscosity(double altitudeM) {
        checkAltitude(altitudeM);
        return viscosity;
    }

    private static void checkAltitude(double altitudeM) {
        if (!Double.isFinite(altitudeM)) {
            throw new IllegalArgumentException("高度必须为有限值: " + altitudeM);
        }
    }
}
