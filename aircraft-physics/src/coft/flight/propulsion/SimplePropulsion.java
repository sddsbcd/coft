package coft.flight.propulsion;

import coft.flight.aircraft.AircraftState;
import coft.flight.math.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * P0 简单推力：每个推力源按 throttle 线性输出，无转速滞后/燃油/高度衰减。
 *
 * <p>throttle 有限时钳制到 [0,1]；NaN/Inf 抛 IllegalArgumentException。
 * 输出是累加，不清零 force/moment。空推力源列表等价于无动力。</p>
 */
public final class SimplePropulsion implements Propulsion {
    private final ThrustSource[] sources;

    public SimplePropulsion(ThrustSource... sources) {
        if (sources == null) {
            throw new IllegalArgumentException("sources 不能为 null");
        }
        this.sources = new ThrustSource[sources.length];
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] == null) {
                throw new IllegalArgumentException("thrustSource 不能为 null");
            }
            this.sources[i] = sources[i];
        }
    }

    public SimplePropulsion(List<ThrustSource> sources) {
        this(sources == null ? null : sources.toArray(new ThrustSource[0]));
    }

    public int sourceCount() {
        return sources.length;
    }

    public List<ThrustSource> sources() {
        return List.of(sources);
    }

    @Override
    public void addForce(AircraftState state, double throttle,
                         Vec3 forceBodyN, Vec3 momentBodyNm) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(forceBodyN, "forceBodyN");
        Objects.requireNonNull(momentBodyNm, "momentBodyNm");
        if (!Double.isFinite(throttle)) {
            throw new IllegalArgumentException("throttle 必须是有限数: " + throttle);
        }
        double t = Math.max(0.0, Math.min(1.0, throttle));
        for (ThrustSource s : sources) {
            double magnitude = s.maxThrustN() * t;
            double fx = s.dirX() * magnitude;
            double fy = s.dirY() * magnitude;
            double fz = s.dirZ() * magnitude;
            forceBodyN.x += fx;
            forceBodyN.y += fy;
            forceBodyN.z += fz;
            momentBodyNm.x += s.ry() * fz - s.rz() * fy;
            momentBodyNm.y += s.rz() * fx - s.rx() * fz;
            momentBodyNm.z += s.rx() * fy - s.ry() * fx;
        }
    }
}
