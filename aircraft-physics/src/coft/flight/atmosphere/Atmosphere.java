package coft.flight.atmosphere;

/**
 * 大气模型接口。
 * <p>输入为几何高度（m，向上为正），输出为标准单位：
 * 密度 kg/m&#179;、压力 Pa、温度 K、声速 m/s、动力粘度 Pa&#183;s。</p>
 */
public interface Atmosphere {
    double density(double altitudeM);

    double pressure(double altitudeM);

    double temperature(double altitudeM);

    double soundSpeed(double altitudeM);

    double viscosity(double altitudeM);
}
