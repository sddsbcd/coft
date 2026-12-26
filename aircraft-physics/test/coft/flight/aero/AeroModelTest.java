package coft.flight.aero;

import java.util.ArrayList;
import java.util.List;

public final class AeroModelTest {
    private AeroModelTest() {
    }

    public static void main(String[] args) {
        AeroCell base = cell("wing", 1.0, 1.0, 1.0, 1, 0, 0, 0, 0, -1, 0, 1, 0);
        check("wing".equals(base.id()), "cell id");
        check(base.controlId() == null && base.controlSign() == 1.0 && base.controlGain() == 1.0, "default control");

        AeroCell blankControl = new AeroCell(
                "c", "", "t", "", "", 0, 0, 0, 1, 1, 1,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0,
                "  ", 9.0, 9.0, 0, 0, 0);
        check(blankControl.controlId() == null && blankControl.controlSign() == 1.0 && blankControl.controlGain() == 1.0,
                "blank control normalized");
        check(blankControl.emitterGroup().isEmpty() && blankControl.receiverGroup().isEmpty(), "blank groups");

        AeroCell controlled = new AeroCell(
                "c", "g", "t", "e", "r", 0, 0, 0, 1, 1, 1,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0,
                "elevator", -1.0, 0.5, 0, 0, 0);
        check("elevator".equals(controlled.controlId())
                && controlled.controlSign() == -1.0
                && controlled.controlGain() == 0.5, "control binding");

        expectFail(() -> cell("", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> new AeroCell(
                "c", "g", " ", "e", "r", 0, 0, 0, 1, 1, 1,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0, null, 1, 1, 0, 0, 0));
        expectFail(() -> cell("c", 0, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", -1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 0, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 1, 0, 1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 1, 1, Double.NaN, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0, -0.01));
        expectFail(() -> cell("c", 1, 1, 1, 1.1, 0, 0, 0, 0, -1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, -1.1, 0, 1, 0));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, 1, 0, 0, 0, 1));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, -1, 0));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0, 0,
                "elevator", Double.NaN, 1.0, 0, 0, 0));
        expectFail(() -> cell("c", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0, 0,
                null, 1.0, 1.0, Double.POSITIVE_INFINITY, 0, 0));

        AeroBlocker b = new AeroBlocker("fuselage", 0, 0, 0, 3, 0.5, 0.6,
                1, 0, 0, 0, 0.7, 2.0, 0.9);
        check("fuselage".equals(b.id()) && b.k() == 0.7 && b.attenuationLength() == 2.0 && b.cd() == 0.9,
                "blocker values");
        AeroBlocker rotated = new AeroBlocker("b", 1, 2, 3, 1, 1, 1,
                0.6, 0.8, 0, 0, 0, 1, 0);
        check(rotated.qw() == 0.6 && rotated.qx() == 0.8, "rotated blocker quaternion");

        expectFail(() -> new AeroBlocker(" ", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 0));
        expectFail(() -> new AeroBlocker("b", Double.NaN, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 0, 1, 1, 1, 0, 0, 0, 0, 1, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 1, -1, 1, 1, 0, 0, 0, 0, 1, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 1, 1, 1, 1, 1, 0, 0, 0, 1, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, -0.1, 1, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0));
        expectFail(() -> new AeroBlocker("b", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, -0.1));

        AeroCell c1 = base;
        AeroCell c2 = cell("tail", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0);
        List<AeroCell> mutable = new ArrayList<>();
        mutable.add(c1);
        AeroSurface surface = new AeroSurface(mutable, null);
        mutable.clear();
        check(surface.cellCount() == 1 && surface.blockerCount() == 0, "surface copies and defaults blockers");
        expectFail(() -> surface.cells().add(c1));
        expectFail(() -> new AeroSurface(List.of(), List.of()));
        expectFail(() -> new AeroSurface(null, List.of()));
        expectFail(() -> new AeroSurface(List.of(c1, cell("wing", 1, 1, 1, 1, 0, 0, 0, 0, -1, 0, 1, 0)), List.of()));
        expectFail(() -> new AeroSurface(List.of(c1), List.of(b,
                new AeroBlocker("fuselage", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 0))));
        check(c2.id().equals("tail"), "tail cell");

        System.out.println("AeroModelTest OK");
    }

    private static AeroCell cell(String id, double area, double chord, double span,
                                 double fx, double fy, double fz,
                                 double nx, double ny, double nz,
                                 double sx, double sy, double sz) {
        return cell(id, area, chord, span, fx, fy, fz, nx, ny, nz, sx, sy, sz, 0.0);
    }

    private static AeroCell cell(String id, double area, double chord, double span,
                                 double fx, double fy, double fz,
                                 double nx, double ny, double nz,
                                 double sx, double sy, double sz, double thickness) {
        return cell(id, area, chord, span, fx, fy, fz, nx, ny, nz, sx, sy, sz, thickness,
                null, 1.0, 1.0, 0, 0, 0);
    }

    private static AeroCell cell(String id, double area, double chord, double span,
                                 double fx, double fy, double fz,
                                 double nx, double ny, double nz,
                                 double sx, double sy, double sz, double thickness,
                                 String controlId, double sign, double gain,
                                 double ox, double oy, double oz) {
        return new AeroCell(id, "g", "t", "e", "r", 0, 0, 0, area, chord, span,
                fx, fy, fz, nx, ny, nz, sx, sy, sz, thickness, controlId, sign, gain, ox, oy, oz);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private static void expectFail(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException | UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected failure");
    }
}
