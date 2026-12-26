package coft.flight.io;

import coft.flight.aero.AeroTable;
import coft.flight.aero.AeroTables;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AeroTablesJsonTest {
    private AeroTablesJsonTest() {
    }

    private static final String TWO_TABLES = """
            {
              "tables": {
                "wing": {
                  "alpha": [0.0, 0.5, 1.0],
                  "cl": [0.0, 1.0, 0.5],
                  "cd": [0.02, 0.1, 0.2],
                  "cm": [0.0, -0.1, 0.0]
                },
                "tail": {
                  "alpha": [-1.0, 1.0],
                  "cl": [-0.2, 0.2],
                  "cd": [0.01, 0.02]
                }
              }
            }
            """;

    public static void main(String[] args) throws Exception {
        AeroTables parsed = AeroTablesJson.parse(TWO_TABLES, "pack.json");
        check(parsed.size() == 2, "parse size");
        check(parsed.contains("wing") && parsed.contains("tail") && !parsed.contains("other"), "parse ids");
        check(parsed.ids().iterator().next().equals("wing"), "parse order");
        AeroTable wing = parsed.require("wing");
        double[] out = new double[3];
        wing.sample(0.25, out);
        checkArray(out, 0.5, 0.06, -0.05, "wing midpoint interpolation");
        AeroTable tail = parsed.require("tail");
        tail.sample(0.0, out);
        checkArray(out, 0.0, 0.015, 0.0, "tail cm default zero");
        check(parsed.require("wing") == wing, "require identity");

        AeroTables fixture = AeroTablesJson.load(Path.of("test", "fixtures", "test_pack", "aero_tables.json"));
        check(fixture.size() == 2, "fixture size");
        check(fixture.contains("wing_linear") && fixture.contains("tail_linear"), "fixture ids");
        double[] f = new double[3];
        fixture.require("wing_linear").sample(-0.125, f);
        checkArray(f, 0.075, 0.025, 0.0, "fixture wing interpolation");
        fixture.require("wing_linear").sample(0.25, f);
        checkArray(f, 0.8, 0.04, -0.02, "fixture wing node");
        fixture.require("tail_linear").sample(0.125, f);
        checkArray(f, 0.075, 0.0225, 0.0, "fixture tail interpolation");
        fixture.require("tail_linear").sample(-0.5, f);
        checkArray(f, -0.3, 0.05, 0.0, "fixture tail clamp/first");

        expectSyntaxError(() -> AeroTablesJson.parse("{", "s"), "s: ");
        expectIllegalContains(() -> AeroTablesJson.parse("[]", "s"), "s 根");
        expectIllegalContains(() -> AeroTablesJson.parse("{}", "s"), "s.tables");
        expectIllegalContains(() -> AeroTablesJson.parse("{\"tables\":[]}", "s"), "s.tables");
        expectIllegalContains(() -> AeroTablesJson.parse("{\"tables\":{}}", "s"), "s.tables 不能为空");
        expectIllegalContains(() -> AeroTablesJson.parse("{\"tables\":{\"a\":null}}", "s"), "s.tables.a");
        expectIllegalContains(() -> AeroTablesJson.parse("{\"tables\":{\"a\":{}}}", "s"), "s.tables.a.alpha");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "[\"x\"]", "[0,1]", "[0,1]", "[0,1]"), "s"),
                "s.tables.a.alpha[0]");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "[1]", "[0,1]", "[0,1]", "[0,1]"), "s"),
                "s.tables.a");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "0", "[0,1]", "[0,1]", "[0,1]"), "s"),
                "s.tables.a.alpha");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "[0,1]", "[0]", "[0,1]", "[0,1]"), "s"),
                "s.tables.a");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "[0,1]", "[0,1]", "[0,1]", "[0]"), "s"),
                "s.tables.a");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("a", "[0,0]", "[0,1]", "[0,1]", "[0,1]"), "s"),
                "s.tables.a");
        expectIllegalContains(() -> AeroTablesJson.parse(minimalTable("", "[0,1]", "[0,1]", "[0,1]", "[0,1]"), "s"),
                "s.tables");
        expectIllegalContains(() -> AeroTablesJson.parse(
                "{\"tables\":{\"a\":{\"alpha\":[0,1],\"cl\":[0,1],\"cd\":[0,1],\"cm\":[]}}}", "s"),
                "s.tables.a.cm");
        expectIllegalContains(() -> AeroTablesJson.parse(
                "{\"tables\":{\"a\":{\"alpha\":[0,1],\"cl\":[0,1],\"cd\":[0,1e999]}}}", "s"),
                "s.tables.a.cd");
        expectIllegalContains(() -> AeroTablesJson.parse(
                "{\"tables\":{\"a\":{\"alpha\":[0,1],\"cl\":[0,1],\"cd\":[0,1],\"cm\":[0,\"x\"]}}}", "s"),
                "s.tables.a.cm[1]");

        Path badSyntax = Files.createTempFile("coft-tables-bad-", ".json");
        Path semanticBad = Files.createTempFile("coft-tables-semantic-", ".json");
        Path valid = Files.createTempFile("coft-tables-valid-", ".json");
        try {
            Files.writeString(badSyntax, "{", StandardCharsets.UTF_8);
            Files.writeString(semanticBad, "{\"tables\":{}}", StandardCharsets.UTF_8);
            Files.writeString(valid, TWO_TABLES, StandardCharsets.UTF_8);

            IllegalArgumentException syntax = expectIllegal(() -> AeroTablesJson.load(badSyntax));
            check(syntax.getMessage().startsWith(badSyntax + ": "), "load syntax single prefix");
            check(syntax.getCause() instanceof IllegalStateException, "load syntax cause");

            IllegalArgumentException semantic = expectIllegal(() -> AeroTablesJson.load(semanticBad));
            check(semantic.getMessage().equals(semanticBad + ".tables 不能为空"),
                    "load semantic single prefix: " + semantic.getMessage());
            check(semantic.getMessage().indexOf(semanticBad.toString(), semanticBad.toString().length()) < 0,
                    "load semantic no double prefix");

            check(AeroTablesJson.load(valid).size() == 2, "load valid file");
        } finally {
            Files.deleteIfExists(badSyntax);
            Files.deleteIfExists(semanticBad);
            Files.deleteIfExists(valid);
        }

        System.out.println("AeroTablesJsonTest OK");
    }

    private static String minimalTable(String id, String alphaJson, String clJson, String cdJson, String cmJson) {
        return "{\"tables\":{\"" + id + "\":{\"alpha\":" + alphaJson + ",\"cl\":" + clJson
                + ",\"cd\":" + cdJson + ",\"cm\":" + cmJson + "}}}";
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

    private static void expectIllegalContains(ThrowingAction action, String part) {
        IllegalArgumentException e = expectIllegal(action);
        String message = String.valueOf(e.getMessage());
        if (!message.contains(part)) {
            throw new AssertionError("FAIL: message missing '" + part + "': " + message);
        }
    }

    private static void checkArray(double[] actual, double a, double b, double c, String what) {
        checkClose(actual[0], a, what + "[0]");
        checkClose(actual[1], b, what + "[1]");
        checkClose(actual[2], c, what + "[2]");
    }

    private static void checkClose(double actual, double expected, String what) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > 1e-12) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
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
