package coft.flight.aircraft;

import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.FlightControlSystem;
import coft.flight.propulsion.SimplePropulsion;
import coft.flight.propulsion.ThrustSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 飞机包的质量、惯量、推力源与控制面定义；均为装载后不可变的数据。
 *
 * <p>位置/惯量均按体轴 FRD、相对重心 CG；本类不修改内容包坐标。
 * P0 的 cell/blocker 数据已经以 CG 为参考点，datum 到 CG 的换算不在本类中
 * 做额外操作。</p>
 */
public final class AircraftSpec {
    private final MassProperties massProperties;
    private final List<ThrustSource> engines;
    private final List<ControlSurfaceSpec> controls;

    public AircraftSpec(MassProperties massProperties,
                        List<ThrustSource> engines,
                        List<ControlSurfaceSpec> controls) {
        if (massProperties == null) {
            throw new IllegalArgumentException("aircraft.massProperties 不能为 null");
        }
        if (engines == null) {
            throw new IllegalArgumentException("aircraft.engines 不能为 null");
        }
        if (controls == null) {
            throw new IllegalArgumentException("aircraft.controls 不能为 null");
        }

        List<ThrustSource> engineCopy = new ArrayList<>(engines.size());
        Set<String> engineIds = new HashSet<>();
        for (ThrustSource engine : engines) {
            if (engine == null) {
                throw new IllegalArgumentException("aircraft.engines 不能含 null");
            }
            if (!engineIds.add(engine.id())) {
                throw new IllegalArgumentException("thrustSource id 重复: " + engine.id());
            }
            engineCopy.add(engine);
        }

        List<ControlSurfaceSpec> controlCopy = new ArrayList<>(controls.size());
        Set<String> controlIds = new HashSet<>();
        for (ControlSurfaceSpec control : controls) {
            if (control == null) {
                throw new IllegalArgumentException("aircraft.controls 不能含 null");
            }
            if (!controlIds.add(control.id())) {
                throw new IllegalArgumentException("controlSurface id 重复: " + control.id());
            }
            controlCopy.add(control);
        }

        this.massProperties = massProperties;
        this.engines = List.copyOf(engineCopy);
        this.controls = List.copyOf(controlCopy);
    }

    public MassProperties massProperties() {
        return massProperties;
    }

    public double massKg() {
        return massProperties.massKg();
    }

    public List<ThrustSource> engines() {
        return engines;
    }

    public List<ControlSurfaceSpec> controls() {
        return controls;
    }

    /** 每次返回新的作动器状态，位置为各控制面轴命令 0 的偏角。 */
    public FlightControlSystem newControlSystem() {
        return new FlightControlSystem(controls);
    }

    /** 每次返回新的推进实例；推力源配置来自本 spec。 */
    public SimplePropulsion newPropulsion() {
        return new SimplePropulsion(engines);
    }
}
