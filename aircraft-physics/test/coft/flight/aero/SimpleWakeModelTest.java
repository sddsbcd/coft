package coft.flight.aero;

import coft.flight.aircraft.AircraftState;
import coft.flight.atmosphere.ConstantAtmosphere;
import coft.flight.io.AeroSurfaceJson;
import coft.flight.math.Vec3;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class SimpleWakeModelTest {
    private SimpleWakeModelTest() {
    }

    public static void main(String[] args) throws IOException {
        testFixtureCounts();
        testPairingRules();
        testWakeFormulaAndLateralFalloff();
        testZeroLiftAndZeroDynamicPressure();
        testShadowGeometryAndRotation();
        testShadowAccumulationAndClamp();
        testSolverIntegration();
        testConstructorValidation();

        System.out.println("SimpleWakeModelTest OK");
    }

    private static void testFixtureCounts() throws IOException {
        AeroSurface surface = AeroSurfaceJson.load(
                Path.of("test", "fixtures", "test_pack", "aero_surface.json"));
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.wakePairCount() == 2, "fixture wake pairs = 2");
        check(wake.shadowPairCount() == 1, "fixture shadow pairs = 1");
    }

    private static void testPairingRules() {
        AeroCell emitter = cell("wing", 0, 0, 0, 2.0, "wing", "tail");
        AeroCell receiver = cell("tail", -5, 0, 0, 2.0, "tail", "none");
        AeroCell wrongGroup = cell("wrong_group", -5, 2, 0, 2.0, "other", "none");
        AeroCell upstream = cell("upstream", 5, 0, 0, 2.0, "tail", "none");
        AeroCell tooLateral = cell("too_lateral", -5, 2000, 0, 2.0, "tail", "none");
        AeroSurface surface = new AeroSurface(
                List.of(emitter, receiver, wrongGroup, upstream, tooLateral), List.of());
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.wakePairCount() == 1, "only matching downstream pair survives");
        check(wake.shadowPairCount() == 0, "no blockers means no shadow pairs");

        SimpleWakeModel single = new SimpleWakeModel(new AeroSurface(List.of(emitter), List.of()));
        check(single.wakePairCount() == 0, "single cell has no self pair");
        double[] delta = new double[3];
        double[] scale = {1};
        boolean modified = single.compute(null, new AeroSurface(List.of(emitter), List.of()),
                new double[] {10, 0, 0}, new double[] {0, 0, -10}, new double[] {10},
                delta, scale);
        check(!modified, "no pairs returns false");
        checkClose(delta[0], 0, 0, "no pairs delta x");
        checkClose(delta[1], 0, 0, "no pairs delta y");
        checkClose(delta[2], 0, 0, "no pairs delta z");
        checkClose(scale[0], 1, 0, "no pairs scale");
    }

    private static void testWakeFormulaAndLateralFalloff() {
        AeroCell emitter = cell("wing", 0, 0, 0, 2.0, "wing", "tail");
        AeroCell receiver = cell("tail", -5, 0, 0, 2.0, "tail", "none");
        AeroSurface surface = new AeroSurface(List.of(emitter, receiver), List.of());
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.wakePairCount() == 1, "formula surface pair count");

        double lift = 61.25;
        double q = 61.25;
        double speed = 10.0;
        double[] baseVelocity = {speed, 0, 0, 7, 0, 0};
        double[] baseLift = {0, 0, -lift, 0, 0, 0};
        double[] baseQ = {q, 3.0};
        double[] delta = new double[6];
        double[] scale = {1, 1};
        boolean modified = wake.compute(null, surface, baseVelocity, baseLift, baseQ, delta, scale);
        check(modified, "wake pair marks modified");
        double geom = Math.exp(-5.0 / (2.0 * 2.0));
        double w = (2.0 * lift * speed / (Math.PI * q)) * geom / (2.0 * 2.0);
        checkClose(delta[0], 0, 1e-12, "emitter delta x untouched");
        checkClose(delta[1], 0, 1e-12, "emitter delta y untouched");
        checkClose(delta[2], 0, 1e-12, "emitter delta z untouched");
        checkClose(delta[3], 0, 1e-12, "receiver delta x");
        checkClose(delta[4], 0, 1e-12, "receiver delta y");
        checkClose(delta[5], -w, 1e-12, "receiver delta z");
        checkClose(scale[0], 1, 0, "wake does not scale emitter q");
        checkClose(scale[1], 1, 0, "wake does not scale receiver q");

        AeroCell lateralReceiver = cell("tail_lat", -5, 2, 0, 2.0, "tail", "none");
        AeroSurface lateralSurface = new AeroSurface(List.of(emitter, lateralReceiver), List.of());
        SimpleWakeModel lateralWake = new SimpleWakeModel(lateralSurface);
        check(lateralWake.wakePairCount() == 1, "lateral pair retained");
        double[] lateralDelta = new double[6];
        double[] lateralScale = {1, 1};
        check(lateralWake.compute(null, lateralSurface, baseVelocity, baseLift, baseQ,
                lateralDelta, lateralScale), "lateral wake modified");
        double lateralGeom = Math.exp(-5.0 / 4.0) / (1.0 + 4.0 / 4.0);
        double lateralW = (2.0 * lift * speed / (Math.PI * q)) * lateralGeom / 4.0;
        checkClose(lateralDelta[5], -lateralW, 1e-12, "lateral falloff delta z");
        checkClose(lateralDelta[5], -w / 2.0, 1e-12, "lateral distance halves geometric factor");
    }

    private static void testZeroLiftAndZeroDynamicPressure() {
        AeroCell emitter = cell("wing", 0, 0, 0, 2.0, "wing", "tail");
        AeroCell receiver = cell("tail", -5, 0, 0, 2.0, "tail", "none");
        AeroSurface surface = new AeroSurface(List.of(emitter, receiver), List.of());
        SimpleWakeModel wake = new SimpleWakeModel(surface);

        double[] delta = new double[6];
        double[] scale = {1, 1};
        boolean modified = wake.compute(null, surface,
                new double[] {10, 0, 0, 10, 0, 0},
                new double[] {0, 0, 0, 0, 0, 0},
                new double[] {61.25, 61.25}, delta, scale);
        check(!modified, "zero lift skips wake");
        for (int i = 0; i < delta.length; i++) {
            checkClose(delta[i], 0, 0, "zero lift delta[" + i + "]");
        }
        checkClose(scale[0], 1, 0, "zero lift scale[0]");
        checkClose(scale[1], 1, 0, "zero lift scale[1]");

        modified = wake.compute(null, surface,
                new double[] {10, 0, 0, 10, 0, 0},
                new double[] {0, 0, -61.25, 0, 0, 0},
                new double[] {0, 61.25}, delta, scale);
        check(!modified, "zero dynamic pressure skips wake");
        for (int i = 0; i < delta.length; i++) {
            checkClose(delta[i], 0, 0, "zero q delta[" + i + "]");
        }

        modified = wake.compute(null, surface,
                new double[] {0, 0, 0, 10, 0, 0},
                new double[] {0, 0, -61.25, 0, 0, 0},
                new double[] {61.25, 61.25}, delta, scale);
        check(!modified, "zero emitter speed skips wake");
    }

    private static void testShadowGeometryAndRotation() {
        AeroCell behind = cell("behind", -3, 0, 0, 1.0, "a", "b");
        AeroCell side = cell("side", -3, 2, 0, 1.0, "a", "b");
        AeroCell upstream = cell("upstream", 3, 0, 0, 1.0, "a", "b");
        AeroCell rearFace = cell("rear_face", -1, 0, 0, 1.0, "a", "b");
        AeroBlocker blocker = blocker("box", 0, 0, 0, 1, 1, 1,
                1, 0, 0, 0, 0.8, 2.0);
        AeroSurface surface = new AeroSurface(List.of(behind, side, upstream, rearFace),
                List.of(blocker));
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.wakePairCount() == 0, "shadow-only surface has no wake pair");
        check(wake.shadowPairCount() == 1, "only downstream cell inside box shadow is paired");

        double[] delta = new double[12];
        double[] scale = {1, 1, 1, 1};
        boolean modified = wake.compute(null, surface,
                new double[12], new double[12], new double[4], delta, scale);
        check(modified, "shadow marks modified");
        double expected = 1.0 - 0.8 * Math.exp(-2.0 / 2.0);
        checkClose(scale[0], expected, 1e-12, "shielded cell factor");
        checkClose(scale[1], 1, 0, "side cell not shadowed");
        checkClose(scale[2], 1, 0, "upstream cell not shadowed");
        checkClose(scale[3], 1, 0, "cell on rear face not shadowed");
        for (int i = 0; i < delta.length; i++) {
            checkClose(delta[i], 0, 0, "shadow delta untouched[" + i + "]");
        }

        double half = Math.sqrt(0.5);
        AeroBlocker rotated = blocker("rotated", 0, 0, 0, 2, 0.5, 0.5,
                half, 0, 0, half, 0.5, 3.0);
        AeroCell rotatedBehind = cell("rotated_behind", 0, -3, 0, 1.0, "a", "b");
        AeroCell rotatedSide = cell("rotated_side", -3, 0, 0, 1.0, "a", "b");
        AeroSurface rotatedSurface = new AeroSurface(
                List.of(rotatedBehind, rotatedSide), List.of(rotated));
        SimpleWakeModel rotatedWake = new SimpleWakeModel(rotatedSurface);
        check(rotatedWake.shadowPairCount() == 1, "rotated blocker shadows local -X side");
        double[] rotatedScale = {1, 1};
        check(rotatedWake.compute(null, rotatedSurface,
                new double[6], new double[6], new double[2],
                new double[6], rotatedScale), "rotated shadow modified");
        double rotatedExpected = 1.0 - 0.5 * Math.exp(-1.0 / 3.0);
        checkClose(rotatedScale[0], rotatedExpected, 1e-12, "rotated shielded factor");
        checkClose(rotatedScale[1], 1, 0, "rotated non-shielded cell");
    }

    private static void testShadowAccumulationAndClamp() {
        AeroCell behind = cell("behind", -3, 0, 0, 1.0, "a", "b");
        AeroBlocker b1 = blocker("b1", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0.5, 2.0);
        AeroBlocker b2 = blocker("b2", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0.5, 2.0);
        AeroSurface surface = new AeroSurface(List.of(behind), List.of(b1, b2));
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        check(wake.shadowPairCount() == 2, "two blockers pair per cell");
        double[] scale = {1};
        check(wake.compute(null, surface, new double[3], new double[3], new double[1],
                new double[3], scale), "two-blocker shadow modified");
        double one = 1.0 - 0.5 * Math.exp(-1.0);
        checkClose(scale[0], one * one, 1e-12, "shadow factors multiply");

        AeroBlocker strong = blocker("strong", 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 5.0, 2.0);
        AeroSurface clampedSurface = new AeroSurface(List.of(behind), List.of(strong));
        SimpleWakeModel clampedWake = new SimpleWakeModel(clampedSurface);
        double[] clamped = {1};
        check(clampedWake.compute(null, clampedSurface, new double[3], new double[3],
                new double[1], new double[3], clamped), "clamped shadow modified");
        checkClose(clamped[0], 0, 0, "negative shadow factor clamps to zero");
    }

    private static void testSolverIntegration() {
        AeroCell wing = cell("wing", 0, 0, 0, 2.0, "wing", "tail");
        AeroCell tail = cell("tail", -5, 0, 0, 2.0, "tail", "none");
        AeroSurface surface = new AeroSurface(List.of(wing, tail), List.of());
        AeroTables tables = new AeroTables(Map.of("t", constTable()));
        SimpleWakeModel wake = new SimpleWakeModel(surface);
        AeroSolver base = new AeroSolver(surface, tables, ConstantAtmosphere.SEA_LEVEL);
        AeroSolver withWake = new AeroSolver(surface, tables, ConstantAtmosphere.SEA_LEVEL, wake);

        AircraftState state = new AircraftState();
        state.velocityNed.set(10, 0, 0);
        Vec3 f0 = new Vec3();
        Vec3 m0 = new Vec3();
        Vec3 f1 = new Vec3();
        Vec3 m1 = new Vec3();
        base.solve(state, ControlDeflections.NONE, f0, m0);
        withWake.solve(state, ControlDeflections.NONE, f1, m1);
        check(finite(f0) && finite(m0) && finite(f1) && finite(m1), "solver outputs finite");
        check(Math.abs(f0.x - f1.x) > 1e-9 || Math.abs(f0.y - f1.y) > 1e-9
                || Math.abs(f0.z - f1.z) > 1e-9, "wake changes total force");
        check(Math.abs(m0.x - m1.x) > 1e-9 || Math.abs(m0.y - m1.y) > 1e-9
                || Math.abs(m0.z - m1.z) > 1e-9, "wake changes total moment");
    }

    private static void testConstructorValidation() {
        expectFail(() -> new SimpleWakeModel(null));
    }

    private static AeroCell cell(String id, double rx, double ry, double rz, double span,
                                 String emitterGroup, String receiverGroup) {
        return new AeroCell(id, "g", "t", emitterGroup, receiverGroup,
                rx, ry, rz, 1.0, 0.5, span,
                1, 0, 0, 0, 0, -1, 0, 1, 0, 0.1,
                null, 1, 1, 0, 0, 0);
    }

    private static AeroBlocker blocker(String id, double cx, double cy, double cz,
                                       double hx, double hy, double hz,
                                       double qw, double qx, double qy, double qz,
                                       double k, double attenuationLength) {
        return new AeroBlocker(id, cx, cy, cz, hx, hy, hz,
                qw, qx, qy, qz, k, attenuationLength, 0.9);
    }

    private static AeroTable constTable() {
        return new AeroTable(new double[] {-0.5, 0.5},
                new double[] {0.5, 0.5}, new double[] {0.1, 0.1}, new double[] {0.0, 0.0});
    }

    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static void checkClose(double actual, double expected, double tol, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > tol) {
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
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
