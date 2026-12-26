package coft.flight.io;

import coft.flight.aircraft.AircraftSpec;
import coft.flight.controls.ControlAxis;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.controls.FlightControlSystem;
import coft.flight.propulsion.SimplePropulsion;
import coft.flight.propulsion.ThrustSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FlightJsonTest {
    private FlightJsonTest() {
    }

    private static final String INERTIA = "{\"ixx\":1500,\"iyy\":2000,\"izz\":3000}";
    private static final String ENGINE =
            "{\"id\":\"prop\",\"r\":[0,0,0],\"direction\":[1,0,0],\"maxThrustN\":2400}";
    private static final String CONTROL =
            "{\"id\":\"elevator\",\"axis\":\"PITCH\",\"minRad\":-0.4,\"maxRad\":0.4,\"rateRadPerSec\":1.5}";

    public static void main(String[] args) throws Exception {
        AircraftSpec fixture = FlightJson.load(Path.of("test", "fixtures", "test_pack", "flight.json"));
        check(fixture.massKg() == 1100.0, "fixture mass");
        check(fixture.massProperties().ixx() == 1500.0
                && fixture.massProperties().iyy() == 2000.0
                && fixture.massProperties().izz() == 3000.0, "fixture inertia");
        check(fixture.massProperties().ixy() == 0 && fixture.massProperties().ixz() == 0
                && fixture.massProperties().iyz() == 0, "fixture default off-diagonal inertia");
        check(fixture.engines().size() == 1, "fixture engine count");
        ThrustSource prop = fixture.engines().get(0);
        check("prop".equals(prop.id()) && prop.maxThrustN() == 2400.0, "fixture engine values");
        check(prop.rx() == 0 && prop.ry() == 0 && prop.rz() == 0, "fixture engine position");
        check(prop.dirX() == 1 && prop.dirY() == 0 && prop.dirZ() == 0, "fixture engine direction");
        check(fixture.controls().size() == 1, "fixture control count");
        ControlSurfaceSpec elevator = fixture.controls().get(0);
        check("elevator".equals(elevator.id()) && elevator.axis() == ControlAxis.PITCH, "fixture control id/axis");
        check(elevator.minRad() == -0.4 && elevator.maxRad() == 0.4, "fixture control range");
        check(elevator.rateRadPerSec() == 1.5, "fixture control rate");

        FlightControlSystem cs = fixture.newControlSystem();
        check(cs.surfaceCount() == 1 && cs.deflectionRad("elevator") == 0.0, "fixture control system");
        SimplePropulsion propulsion = fixture.newPropulsion();
        check(propulsion.sourceCount() == 1 && propulsion.sources().get(0).equals(prop), "fixture propulsion");

        AircraftSpec minimal = FlightJson.parse(
                flight("1100", INERTIA, "[]", "[]"), "min.json");
        check(minimal.engines().isEmpty() && minimal.controls().isEmpty(), "empty engines/controls");
        check(minimal.newControlSystem().surfaceCount() == 0, "empty control system");
        check(minimal.newPropulsion().sourceCount() == 0, "empty propulsion");

        String offDiag = "{\"ixx\":1500,\"iyy\":2000,\"izz\":3000,\"ixy\":10,\"ixz\":-20,\"iyz\":30}";
        AircraftSpec fullInertia = FlightJson.parse(flight("1100", offDiag, "[]", "[]"), "full.json");
        check(fullInertia.massProperties().ixy() == 10
                && fullInertia.massProperties().ixz() == -20
                && fullInertia.massProperties().iyz() == 30, "off-diagonal inertia parse");

        String lowerAxis = CONTROL.replace("\"PITCH\"", "\"pitch\"");
        AircraftSpec lower = FlightJson.parse(flight("1100", INERTIA, "[]", "[" + lowerAxis + "]"), "lower.json");
        check(lower.controls().get(0).axis() == ControlAxis.PITCH, "axis case-insensitive");

        String withUnknown = "{\"massKg\":1100,\"extraRoot\":1,"
                + "\"inertia\":{\"ixx\":1500,\"iyy\":2000,\"izz\":3000,\"extraInertia\":2},"
                + "\"engines\":[{\"id\":\"prop\",\"r\":[0,0,0],\"direction\":[1,0,0],"
                + "\"maxThrustN\":2400,\"extraEngine\":3}],"
                + "\"controls\":[{\"id\":\"elevator\",\"axis\":\"PITCH\",\"minRad\":-0.4,"
                + "\"maxRad\":0.4,\"rateRadPerSec\":1.5,\"extraControl\":4}]}";
        AircraftSpec ignored = FlightJson.parse(withUnknown, "unknown.json");
        check(ignored.engines().size() == 1 && ignored.controls().size() == 1, "unknown fields ignored");

        expectSyntaxError(() -> FlightJson.parse("{", "s"), "s: ");
        expectIllegalContains(() -> FlightJson.parse("[]", "s"), "s 根");
        expectIllegalContains(() -> FlightJson.parse(
                "{\"inertia\":" + INERTIA + ",\"engines\":[],\"controls\":[]}", "s"), "massKg");
        expectIllegalContains(() -> FlightJson.parse(flight("0", INERTIA, "[]", "[]"), "s"),
                "s.massKg 必须大于 0");
        expectIllegalContains(() -> FlightJson.parse(flight("-1", INERTIA, "[]", "[]"), "s"),
                "s.massKg 必须大于 0");
        expectIllegalContains(() -> FlightJson.parse(
                "{\"massKg\":1100,\"engines\":[],\"controls\":[]}", "s"), "s.inertia");
        expectIllegalContains(() -> FlightJson.parse(
                "{\"massKg\":1100,\"inertia\":[],\"engines\":[],\"controls\":[]}", "s"), "s.inertia");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":1500,\"iyy\":2000}", "[]", "[]"), "s"), "s.inertia.izz");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":\"x\",\"iyy\":2000,\"izz\":3000}", "[]", "[]"), "s"), "s.inertia.ixx");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":1500,\"iyy\":2000,\"izz\":3000,\"ixy\":\"x\"}", "[]", "[]"), "s"),
                "s.inertia.ixy");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":0,\"iyy\":2000,\"izz\":3000}", "[]", "[]"), "s"), "s.inertia");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":1,\"iyy\":1,\"izz\":1,\"ixy\":1}", "[]", "[]"), "s"), "s.inertia");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", "{\"ixx\":1,\"iyy\":1,\"izz\":1,\"ixz\":2}", "[]", "[]"), "s"), "s.inertia");
        expectIllegalContains(() -> FlightJson.parse(
                "{\"massKg\":1100,\"inertia\":" + INERTIA + ",\"controls\":[]}", "s"), "s.engines");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "{}", "[]"), "s"), "s.engines");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[null]", "[]"), "s"), "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[{\"id\":\"e\",\"r\":[0,0,0],\"direction\":[1,0,0]}]", "[]"), "s"),
                "maxThrustN");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[{\"id\":\"e\",\"r\":[0,0],\"direction\":[1,0,0],\"maxThrustN\":1}]", "[]"), "s"),
                "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[" + ENGINE.replace("[1,0,0]", "[1,0,0.1]") + "]", "[]"), "s"),
                "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[" + ENGINE.replace("2400", "0") + "]", "[]"), "s"),
                "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[" + ENGINE.replace("2400", "-1") + "]", "[]"), "s"),
                "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[" + ENGINE.replace("\"prop\"", "\" \"") + "]", "[]"), "s"),
                "s.engines[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[" + ENGINE + "," + ENGINE + "]", "[]"), "s"),
                "thrustSource id 重复");
        expectIllegalContains(() -> FlightJson.parse(
                "{\"massKg\":1100,\"inertia\":" + INERTIA + ",\"engines\":[]}", "s"), "s.controls");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "{}"), "s"), "s.controls");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "[null]"), "s"), "s.controls[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "[" + CONTROL.replace("PITCH", "LIFT") + "]"), "s"),
                "axis 非法");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "[" + CONTROL.replace("-0.4", "0.4") + "]"), "s"),
                "s.controls[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "[" + CONTROL.replace("1.5", "0") + "]"), "s"),
                "s.controls[0]");
        expectIllegalContains(() -> FlightJson.parse(
                flight("1100", INERTIA, "[]", "[" + CONTROL + "," + CONTROL + "]"), "s"),
                "controlSurface id 重复");

        Path badSyntax = Files.createTempFile("coft-flight-bad-", ".json");
        Path semanticBad = Files.createTempFile("coft-flight-semantic-", ".json");
        Path valid = Files.createTempFile("coft-flight-valid-", ".json");
        try {
            Files.writeString(badSyntax, "{", StandardCharsets.UTF_8);
            Files.writeString(semanticBad,
                    "{\"massKg\":1100,\"inertia\":" + INERTIA + ",\"engines\":[],\"controls\":{}}",
                    StandardCharsets.UTF_8);
            Files.writeString(valid, flight("1100", INERTIA, "[" + ENGINE + "]", "[" + CONTROL + "]"),
                    StandardCharsets.UTF_8);

            IllegalArgumentException syntax = expectIllegal(() -> FlightJson.load(badSyntax));
            check(syntax.getMessage().startsWith(badSyntax + ": "), "load syntax single prefix");
            check(syntax.getCause() instanceof IllegalStateException, "load syntax cause");

            IllegalArgumentException semantic = expectIllegal(() -> FlightJson.load(semanticBad));
            check(semantic.getMessage().startsWith(semanticBad + ".controls"), "load semantic prefix");
            check(semantic.getMessage().indexOf(semanticBad.toString(), semanticBad.toString().length()) < 0,
                    "load semantic no double prefix");

            check(FlightJson.load(valid).massKg() == 1100.0, "load valid file");
        } finally {
            Files.deleteIfExists(badSyntax);
            Files.deleteIfExists(semanticBad);
            Files.deleteIfExists(valid);
        }

        System.out.println("FlightJsonTest OK");
    }

    private static String flight(String mass, String inertia, String engines, String controls) {
        return "{\"massKg\":" + mass + ",\"inertia\":" + inertia + ",\"engines\":" + engines
                + ",\"controls\":" + controls + "}";
    }

    private static void expectSyntaxError(ThrowingAction action, String prefix) {
        IllegalArgumentException e = expectIllegal(action);
        check(e.getMessage().startsWith(prefix), "syntax message prefix: " + e.getMessage());
        check(e.getCause() instanceof IllegalStateException, "syntax cause");
    }

    private static IllegalArgumentException expectIllegal(ThrowingAction action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return expected;
        } catch (Exception e) {
            throw new AssertionError("FAIL: expected IllegalArgumentException, got " + e, e);
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }

    private static void expectFail(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }

    private static void expectIllegalContains(Runnable action, String part) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            String message = String.valueOf(e.getMessage());
            if (!message.contains(part)) {
                throw new AssertionError("FAIL: message missing '" + part + "': " + message);
            }
            return;
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private interface ThrowingAction {
        void run() throws Exception;
    }
}
