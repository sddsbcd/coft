package coft.flight.io;

import coft.flight.aero.AeroBlocker;
import coft.flight.aero.AeroCell;

import java.nio.file.Path;
import java.util.List;

public final class AircraftPackageTest {
    private AircraftPackageTest() {
    }

    public static void main(String[] args) throws Exception {
        Path dir = args.length > 0 ? Path.of(args[0]) : Path.of("test", "fixtures", "test_pack");
        AircraftPackage pkg = AircraftPackage.load(dir);

        check("test_pack".equals(pkg.id), "package id");
        check("Test Pack".equals(pkg.name), "package name");
        check(pkg.surface.cellCount() == 3, "cell count");
        check(pkg.surface.blockerCount() == 1, "blocker count");

        List<AeroCell> cells = pkg.surface.cells();
        AeroCell wing = cells.get(0);
        check("wing_l".equals(wing.id()), "cell id");
        check(wing.ry() == -5.0 && wing.area() == 16.2, "cell r/area");
        check(wing.forceOffsetX() == 0.1 && wing.forceOffsetY() == 0.0, "forceOffset");
        check("wing_linear".equals(wing.tableId()), "tableId");
        check("wing".equals(wing.emitterGroup()) && "tail".equals(wing.receiverGroup()), "groups");
        check(wing.forwardX() == 1.0 && wing.normalZ() == -1.0 && wing.spanAxisY() == 1.0, "axes");

        AeroCell elevator = cells.get(2);
        check("elevator".equals(elevator.controlId()), "control id");
        check(elevator.controlSign() == 1.0 && elevator.controlGain() == 1.0, "control defaults");

        AeroBlocker blocker = pkg.surface.blockers().get(0);
        check("fuselage".equals(blocker.id()), "blocker id");
        check(blocker.hx() == 3.5 && blocker.hy() == 0.55 && blocker.hz() == 0.65, "half extents");
        check(blocker.k() == 0.7 && blocker.attenuationLength() == 2.0 && blocker.cd() == 0.9, "blocker params");
        check(blocker.qw() == 1.0, "default orientation");
        check(pkg.tables.size() == 2, "package tables count");
        check(pkg.tables.require("wing_linear") != null, "package wing table");
        check(pkg.tables.require("tail_linear") != null, "package tail table");
        check(pkg.spec.massKg() == 1100.0, "package spec mass");
        check(pkg.spec.massProperties().ixx() == 1500.0
                && pkg.spec.massProperties().iyy() == 2000.0
                && pkg.spec.massProperties().izz() == 3000.0, "package spec inertia");
        check(pkg.spec.engines().size() == 1 && "prop".equals(pkg.spec.engines().get(0).id()),
                "package spec engines");
        check(pkg.spec.controls().size() == 1 && "elevator".equals(pkg.spec.controls().get(0).id()),
                "package spec controls");
        check(pkg.spec.newControlSystem().deflectionRad("elevator") == 0.0, "package spec new control system");
        check(pkg.spec.newPropulsion().sourceCount() == 1, "package spec new propulsion");

        expectFail(() -> {
            AeroSurfaceJson.parse("{\"cells\":[{}]}", "bad-json");
        });
        expectFail(() -> {
            AeroSurfaceJson.parse(
                    "{\"cells\":[{\"id\":\"bad\",\"r\":[0,0,0],\"area\":1,\"chord\":1,\"span\":1,"
                            + "\"forward\":[1,0,0],\"normal\":[0,0,1],\"spanAxis\":[0,1,0],"
                            + "\"tableId\":\"t\"}]}",
                    "bad-json");
        });

        System.out.println("AircraftPackageTest OK");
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
        throw new AssertionError("FAIL: 预期格式错误但没有抛出");
    }
}
