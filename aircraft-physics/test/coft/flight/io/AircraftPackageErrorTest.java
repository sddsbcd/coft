package coft.flight.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class AircraftPackageErrorTest {
    private AircraftPackageErrorTest() {
    }

    private static final String AERO = "{\"cells\":[{"
            + "\"id\":\"wing\",\"r\":[0,0,0],\"area\":1,\"chord\":1,\"span\":1,"
            + "\"forward\":[1,0,0],\"normal\":[0,0,-1],\"spanAxis\":[0,1,0],\"tableId\":\"t\""
            + "}]}";

    private static final String TABLES = "{\"tables\":{\"t\":{"
            + "\"alpha\":[-1,1],\"cl\":[-1,1],\"cd\":[0.02,0.02]"
            + "}}}";

    private static final String FLIGHT = "{\"massKg\":1100,"
            + "\"inertia\":{\"ixx\":1500,\"iyy\":2000,\"izz\":3000},"
            + "\"engines\":[{\"id\":\"prop\",\"r\":[0,0,0],\"direction\":[1,0,0],\"maxThrustN\":2400}],"
            + "\"controls\":[{\"id\":\"elevator\",\"axis\":\"PITCH\",\"minRad\":-0.4,"
            + "\"maxRad\":0.4,\"rateRadPerSec\":1.5}]}";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("coft-pkg-test-");
        try {
            expectFail(() -> AircraftPackage.load(root.resolve("missing")), IOException.class);

            Path noManifest = Files.createDirectory(root.resolve("no_manifest"));
            expectFail(() -> AircraftPackage.load(noManifest), IOException.class);

            Path wrongKind = Files.createDirectory(root.resolve("wrong_kind"));
            Files.writeString(wrongKind.resolve("manifest.txt"), "kind = vehicle\nid = v\nname = V\n", StandardCharsets.UTF_8);
            expectFail(() -> AircraftPackage.load(wrongKind), IOException.class);

            Path noFlight = Files.createDirectory(root.resolve("no_flight"));
            Files.writeString(noFlight.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(noFlight.resolve("aero_surface.json"), AERO, StandardCharsets.UTF_8);
            expectFail(() -> AircraftPackage.load(noFlight), IOException.class);

            Path noAero = Files.createDirectory(root.resolve("no_aero"));
            Files.writeString(noAero.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(noAero.resolve("flight.json"), "{}", StandardCharsets.UTF_8);
            expectFail(() -> AircraftPackage.load(noAero), IOException.class);

            Path noTables = Files.createDirectory(root.resolve("no_tables"));
            Files.writeString(noTables.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(noTables.resolve("flight.json"), "{}", StandardCharsets.UTF_8);
            Files.writeString(noTables.resolve("aero_surface.json"), AERO, StandardCharsets.UTF_8);
            expectFailContaining(() -> AircraftPackage.load(noTables), IOException.class,
                    "缺少 aero_tables.json");

            Path badAero = Files.createDirectory(root.resolve("bad_aero"));
            Files.writeString(badAero.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(badAero.resolve("flight.json"), "{}", StandardCharsets.UTF_8);
            Files.writeString(badAero.resolve("aero_surface.json"), "{\"cells\":[]}", StandardCharsets.UTF_8);
            Files.writeString(badAero.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            expectFail(() -> AircraftPackage.load(badAero), IllegalArgumentException.class);

            Path missingTableRef = Files.createDirectory(root.resolve("missing_table_ref"));
            Files.writeString(missingTableRef.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(missingTableRef.resolve("flight.json"), "{}", StandardCharsets.UTF_8);
            Files.writeString(missingTableRef.resolve("aero_surface.json"),
                    AERO.replace("\"tableId\":\"t\"", "\"tableId\":\"missing\""), StandardCharsets.UTF_8);
            Files.writeString(missingTableRef.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            expectFailContaining(() -> AircraftPackage.load(missingTableRef), IllegalArgumentException.class,
                    "飞机包气动表缺少 cell tableId 引用");
            try {
                AircraftPackage.load(missingTableRef);
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("cell=wing") && e.getMessage().contains("tableId=missing"),
                        "missing table ref message ids");
            }

            Path missingFlightFields = Files.createDirectory(root.resolve("missing_flight_fields"));
            Files.writeString(missingFlightFields.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(missingFlightFields.resolve("flight.json"), "{}", StandardCharsets.UTF_8);
            Files.writeString(missingFlightFields.resolve("aero_surface.json"), AERO, StandardCharsets.UTF_8);
            Files.writeString(missingFlightFields.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            expectFailContaining(() -> AircraftPackage.load(missingFlightFields), IllegalArgumentException.class,
                    "massKg");

            Path missingControls = Files.createDirectory(root.resolve("missing_controls"));
            Files.writeString(missingControls.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(missingControls.resolve("flight.json"),
                    "{\"massKg\":1100,\"inertia\":{\"ixx\":1500,\"iyy\":2000,\"izz\":3000},\"engines\":[]}",
                    StandardCharsets.UTF_8);
            Files.writeString(missingControls.resolve("aero_surface.json"), AERO, StandardCharsets.UTF_8);
            Files.writeString(missingControls.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            expectFailContaining(() -> AircraftPackage.load(missingControls), IllegalArgumentException.class,
                    "controls");

            Path unknownControlRef = Files.createDirectory(root.resolve("unknown_control_ref"));
            Files.writeString(unknownControlRef.resolve("manifest.txt"), "kind = aircraft\nid = a\n", StandardCharsets.UTF_8);
            Files.writeString(unknownControlRef.resolve("flight.json"), FLIGHT, StandardCharsets.UTF_8);
            Files.writeString(unknownControlRef.resolve("aero_surface.json"),
                    AERO.replace("\"tableId\":\"t\"",
                            "\"tableId\":\"t\",\"controlBinding\":{\"id\":\"unknown\"}"),
                    StandardCharsets.UTF_8);
            Files.writeString(unknownControlRef.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            expectFailContaining(() -> AircraftPackage.load(unknownControlRef), IllegalArgumentException.class,
                    "飞机包 cell controlId 未在 flight.json controls 中定义");
            try {
                AircraftPackage.load(unknownControlRef);
            } catch (IllegalArgumentException e) {
                check(e.getMessage().contains("cell=wing") && e.getMessage().contains("controlId=unknown"),
                        "unknown control ref message ids");
            }

            Path fallback = Files.createDirectory(root.resolve("fallback_id"));
            Files.writeString(fallback.resolve("manifest.txt"), "kind = aircraft\n", StandardCharsets.UTF_8);
            Files.writeString(fallback.resolve("flight.json"), FLIGHT, StandardCharsets.UTF_8);
            Files.writeString(fallback.resolve("aero_surface.json"), AERO, StandardCharsets.UTF_8);
            Files.writeString(fallback.resolve("aero_tables.json"), TABLES, StandardCharsets.UTF_8);
            AircraftPackage pkg = AircraftPackage.load(fallback);
            check("fallback_id".equals(pkg.id), "fallback id from dir");
            check("fallback_id".equals(pkg.name), "fallback name from id");
            check(pkg.surface.cellCount() == 1, "fallback surface");
            check(pkg.tables.size() == 1 && pkg.tables.require("t") != null, "fallback tables");
            check(pkg.spec.massKg() == 1100, "fallback spec");
        } finally {
            deleteTree(root);
        }
        System.out.println("AircraftPackageErrorTest OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAIL: " + what);
        }
    }

    private static void expectFail(Action action, Class<? extends Throwable> expected) {
        expectFailContaining(action, expected, null);
    }

    private static void expectFailContaining(Action action, Class<? extends Throwable> expected, String part) {
        try {
            action.run();
        } catch (Throwable t) {
            if (expected.isInstance(t)) {
                if (part == null || String.valueOf(t.getMessage()).contains(part)) {
                    return;
                }
                throw new AssertionError("FAIL: message missing '" + part + "': " + t.getMessage(), t);
            }
            throw new AssertionError("FAIL: expected " + expected.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError("FAIL: expected " + expected.getSimpleName());
    }

    private static void deleteTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private interface Action {
        void run() throws Exception;
    }
}
