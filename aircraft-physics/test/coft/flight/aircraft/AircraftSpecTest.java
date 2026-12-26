package coft.flight.aircraft;

import coft.flight.controls.ControlAxis;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.FlightControlSystem;
import coft.flight.controls.PilotCommand;
import coft.flight.math.Vec3;
import coft.flight.propulsion.SimplePropulsion;
import coft.flight.propulsion.ThrustSource;

import java.util.ArrayList;
import java.util.List;

public final class AircraftSpecTest {
    private AircraftSpecTest() {
    }

    public static void main(String[] args) {
        MassProperties mass = new MassProperties(1100, 1500, 2000, 3000);
        ThrustSource engine = new ThrustSource("prop", 0, 0, 0, 1, 0, 0, 2400);
        ControlSurfaceSpec elevator = new ControlSurfaceSpec("elevator", ControlAxis.PITCH, -0.4, 0.4, 1.5);
        List<ThrustSource> engineList = new ArrayList<>();
        engineList.add(engine);
        List<ControlSurfaceSpec> controlList = new ArrayList<>();
        controlList.add(elevator);
        AircraftSpec spec = new AircraftSpec(mass, engineList, controlList);
        engineList.clear();
        controlList.clear();

        check(spec.massProperties() == mass, "massProperties identity");
        check(spec.massKg() == 1100, "massKg");
        check(spec.engines().size() == 1 && spec.engines().get(0) == engine, "engine defensive copy");
        check(spec.controls().size() == 1 && spec.controls().get(0) == elevator, "control defensive copy");
        expectUnsupported(() -> spec.engines().add(engine));
        expectUnsupported(() -> spec.controls().add(elevator));

        FlightControlSystem cs1 = spec.newControlSystem();
        FlightControlSystem cs2 = spec.newControlSystem();
        check(cs1 != cs2, "newControlSystem returns fresh instance");
        check(cs1.surfaceCount() == 1 && cs1.deflectionRad("elevator") == 0.0, "new control system initial");
        cs1.update(new PilotCommand(1, 0, 0, 0, 0, 0), 0.1);
        check(Math.abs(cs1.deflectionRad("elevator") - 0.15) < 1e-12, "cs1 updates");
        check(cs2.deflectionRad("elevator") == 0.0, "cs1 update does not affect cs2");

        SimplePropulsion p1 = spec.newPropulsion();
        SimplePropulsion p2 = spec.newPropulsion();
        check(p1 != p2, "newPropulsion returns fresh instance");
        check(p1.sourceCount() == 1 && p2.sourceCount() == 1, "new propulsion count");
        Vec3 force = new Vec3();
        Vec3 moment = new Vec3();
        p1.addForce(new AircraftState(), 0.5, force, moment);
        checkVec(force, 1200, 0, 0, "new propulsion force");
        checkVec(moment, 0, 0, 0, "new propulsion moment");

        AircraftSpec empty = new AircraftSpec(mass, List.of(), List.of());
        check(empty.engines().isEmpty() && empty.controls().isEmpty(), "empty engine/control lists");
        check(empty.newControlSystem().surfaceCount() == 0, "empty control system");
        check(empty.newPropulsion().sourceCount() == 0, "empty propulsion");

        List<ThrustSource> nullEngine = new ArrayList<>();
        nullEngine.add(null);
        List<ControlSurfaceSpec> nullControl = new ArrayList<>();
        nullControl.add(null);
        expectFail(() -> new AircraftSpec(null, List.of(), List.of()));
        expectFail(() -> new AircraftSpec(mass, null, List.of()));
        expectFail(() -> new AircraftSpec(mass, List.of(), null));
        expectFail(() -> new AircraftSpec(mass, nullEngine, List.of()));
        expectFail(() -> new AircraftSpec(mass, List.of(), nullControl));
        expectFail(() -> new AircraftSpec(mass, List.of(engine, engine), List.of()));
        expectFail(() -> new AircraftSpec(mass, List.of(), List.of(elevator, elevator)));

        System.out.println("AircraftSpecTest OK");
    }

    private static void checkVec(Vec3 v, double x, double y, double z, String what) {
        check(Math.abs(v.x - x) < 1e-12, what + ".x");
        check(Math.abs(v.y - y) < 1e-12, what + ".y");
        check(Math.abs(v.z - z) < 1e-12, what + ".z");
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

    private static void expectUnsupported(Runnable action) {
        try {
            action.run();
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected UnsupportedOperationException");
    }
}
