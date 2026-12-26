package coft.flight.io;

import coft.flight.aero.AeroBlocker;
import coft.flight.aero.AeroCell;
import coft.flight.aero.AeroSurface;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AeroSurfaceJsonTest {
    private AeroSurfaceJsonTest() {
    }

    private static final String CELL = "{"
            + "\"id\":\"wing\",\"r\":[1,2,3],\"area\":2,\"chord\":1.5,\"span\":3,"
            + "\"forward\":[1,0,0],\"normal\":[0,0,-1],\"spanAxis\":[0,1,0],\"tableId\":\"t\""
            + "}";

    public static void main(String[] args) throws Exception {
        AeroSurface minimal = AeroSurfaceJson.parse("{\"cells\":[" + CELL + "]}", "pack.json");
        check(minimal.cellCount() == 1 && minimal.blockerCount() == 0, "minimal counts");
        AeroCell c = minimal.cells().get(0);
        check("wing".equals(c.id()) && c.rx() == 1 && c.ry() == 2 && c.rz() == 3, "cell id/r");
        check(c.area() == 2 && c.chord() == 1.5 && c.span() == 3, "cell sizes");
        check(c.group().isEmpty() && c.emitterGroup().isEmpty() && c.receiverGroup().isEmpty(), "default groups");
        check(c.thickness() == 0 && c.controlId() == null, "default thickness/control");
        check(c.forceOffsetX() == 0 && c.forceOffsetY() == 0 && c.forceOffsetZ() == 0, "default force offset");

        String groupedCell = "{"
                + "\"id\":\"w\",\"group\":\"wing\",\"r\":[0,0,0],\"area\":1,\"chord\":1,\"span\":1,"
                + "\"forward\":[1,0,0],\"normal\":[0,0,-1],\"spanAxis\":[0,1,0],\"tableId\":\"t\","
                + "\"thickness\":0.2,\"forceOffset\":[0.1,-0.2,0.3],"
                + "\"controlBinding\":{\"id\":\"aileron\",\"sign\":-1,\"gain\":0.25}"
                + "}";
        AeroSurface defined = AeroSurfaceJson.parse("{\"cells\":[" + groupedCell + "],\"blockers\":["
                + "{\"id\":\"b0\",\"center\":[0,0,0],\"halfExtents\":[1,2,3],\"k\":0.5,\"L\":2,\"cd\":0.8},"
                + "{\"id\":\"b1\",\"center\":[1,0,0],\"halfExtents\":[1,1,1],\"orientation\":[0.6,0.8,0,0],"
                + "\"k\":0,\"L\":1,\"cd\":0}"
                + "]}", "pack.json");
        AeroCell w = defined.cells().get(0);
        check("wing".equals(w.group()) && "wing".equals(w.emitterGroup()) && "wing".equals(w.receiverGroup()),
                "group defaults");
        check(w.thickness() == 0.2 && w.forceOffsetX() == 0.1 && w.forceOffsetY() == -0.2 && w.forceOffsetZ() == 0.3,
                "optional cell values");
        check("aileron".equals(w.controlId()) && w.controlSign() == -1 && w.controlGain() == 0.25, "control binding");
        check(defined.blockerCount() == 2, "blocker count");
        AeroBlocker b0 = defined.blockers().get(0);
        AeroBlocker b1 = defined.blockers().get(1);
        check("b0".equals(b0.id()) && b0.hx() == 1 && b0.hy() == 2 && b0.hz() == 3, "blocker b0");
        check(b0.qw() == 1 && b0.qx() == 0 && b0.qy() == 0 && b0.qz() == 0, "default blocker orientation");
        check(b0.k() == 0.5 && b0.attenuationLength() == 2 && b0.cd() == 0.8, "blocker b0 params");
        check(b1.qw() == 0.6 && b1.qx() == 0.8 && b1.k() == 0 && b1.cd() == 0, "blocker b1 values");

        expectFail(() -> AeroSurfaceJson.parse("[]", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":{}}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[1]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[{}]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL.replace("\"tableId\":\"t\"", "\"tableId\":\"\"") + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL.replace("[1,2,3]", "[1,2]") + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL.replace("\"area\":2", "\"area\":\"2\"") + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL.replace("\"normal\":[0,0,-1]", "\"normal\":[0,0,-1.1]") + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL.replace("\"spanAxis\":[0,1,0]", "\"spanAxis\":[0,-1,0]") + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "," + CELL + "]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "],\"blockers\":{}}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "],\"blockers\":[{\"id\":\"b\",\"halfExtents\":[1,1,1],"
                + "\"k\":0,\"L\":1,\"cd\":0}]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "],\"blockers\":[{\"id\":\"b\",\"center\":[0,0,0],"
                + "\"halfExtents\":[1,1,1],\"orientation\":[1,0,0],\"k\":0,\"L\":1,\"cd\":0}]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "],\"blockers\":[{\"id\":\"b\",\"center\":[0,0,0],"
                + "\"halfExtents\":[1,1,1],\"orientation\":[1,1,0,0],\"k\":0,\"L\":1,\"cd\":0}]}", "pack.json"));
        expectFail(() -> AeroSurfaceJson.parse("{\"cells\":[" + CELL + "],\"blockers\":[{\"id\":\"b\",\"center\":[0,0,0],"
                + "\"halfExtents\":[1,1,1],\"k\":0,\"L\":1,\"cd\":0},{\"id\":\"b\",\"center\":[0,0,0],"
                + "\"halfExtents\":[1,1,1],\"k\":0,\"L\":1,\"cd\":0}]}", "pack.json"));
        expectAnyFail(() -> AeroSurfaceJson.parse("{", "pack.json"));
        expectFailContains(() -> AeroSurfaceJson.parse("{}", "pack.json"), "pack.json.cells");
        String missingControlId = "{\"cells\":[{\"id\":\"w\",\"r\":[0,0,0],\"area\":1,\"chord\":1,\"span\":1,"
                + "\"forward\":[1,0,0],\"normal\":[0,0,-1],\"spanAxis\":[0,1,0],\"tableId\":\"t\","
                + "\"controlBinding\":{\"sign\":-1}}]}";
        expectFail(() -> AeroSurfaceJson.parse(missingControlId, "pack.json"));

        Path badSyntax = Files.createTempFile("coft-aero-bad-", ".json");
        Path semanticBad = Files.createTempFile("coft-aero-semantic-", ".json");
        Path valid = Files.createTempFile("coft-aero-valid-", ".json");
        try {
            Files.writeString(badSyntax, "{", StandardCharsets.UTF_8);
            Files.writeString(semanticBad, "{\"cells\":[]}", StandardCharsets.UTF_8);
            Files.writeString(valid, "{\"cells\":[" + CELL + "]}", StandardCharsets.UTF_8);

            IllegalArgumentException syntax = expectIllegal(() -> AeroSurfaceJson.load(badSyntax));
            check(syntax.getMessage().startsWith(badSyntax.toString() + ": "), "load bad JSON has single file prefix");
            check(syntax.getMessage().contains("JSON 应为"), "load bad JSON keeps parser message");
            check(syntax.getCause() instanceof IllegalStateException, "load bad JSON keeps parser cause");

            IllegalArgumentException semantic = expectIllegal(() -> AeroSurfaceJson.load(semanticBad));
            String semanticMsg = semantic.getMessage();
            check(semanticMsg.equals(semanticBad + ".cells 不能为空"), "load semantic error single prefix: " + semanticMsg);
            check(semanticMsg.indexOf(semanticBad.toString(), semanticBad.toString().length()) < 0,
                    "load semantic error no double prefix");

            check(AeroSurfaceJson.load(valid).cellCount() == 1, "load valid file");
        } finally {
            Files.deleteIfExists(badSyntax);
            Files.deleteIfExists(semanticBad);
            Files.deleteIfExists(valid);
        }

        System.out.println("AeroSurfaceJsonTest OK");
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

    private interface ThrowingAction {
        void run() throws Exception;
    }

    private static void expectAnyFail(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("FAIL: expected RuntimeException");
    }

    private static void expectFailContains(Runnable action, String part) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            String msg = String.valueOf(expected.getMessage());
            if (msg.contains(part)) {
                return;
            }
            throw new AssertionError("FAIL: message missing '" + part + "': " + msg);
        }
        throw new AssertionError("FAIL: expected IllegalArgumentException");
    }
}
