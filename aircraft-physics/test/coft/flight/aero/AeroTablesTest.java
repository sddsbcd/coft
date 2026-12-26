package coft.flight.aero;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class AeroTablesTest {
    private AeroTablesTest() {
    }

    public static void main(String[] args) {
        AeroTable wing = new AeroTable(new double[] {0, 1}, new double[] {0, 1}, new double[] {0.1, 0.2});
        AeroTable tail = new AeroTable(new double[] {-1, 1}, new double[] {0, 0.5}, new double[] {0.05, 0.1});
        Map<String, AeroTable> source = new LinkedHashMap<>();
        source.put("wing", wing);
        source.put("tail", tail);
        AeroTables tables = new AeroTables(source);

        check(tables.size() == 2, "size");
        check(tables.contains("wing") && tables.contains("tail") && !tables.contains("nope"), "contains");
        check(tables.require("wing") == wing, "require same instance");
        check(tables.ids().size() == 2 && tables.ids().contains("wing") && tables.ids().contains("tail"), "ids");
        check(tables.ids().iterator().next().equals("wing"), "insertion order");
        source.remove("wing");
        source.put("other", wing);
        check(tables.size() == 2 && tables.contains("wing") && !tables.contains("other"), "defensive map copy");
        expectUnsupported(() -> tables.ids().add("x"));
        expectUnsupported(() -> tables.ids().remove("wing"));

        expectFail(() -> new AeroTables(null));
        expectFail(() -> new AeroTables(new HashMap<>()));
        Map<String, AeroTable> nullKey = new HashMap<>();
        nullKey.put(null, wing);
        expectFail(() -> new AeroTables(nullKey));
        Map<String, AeroTable> blankKey = new HashMap<>();
        blankKey.put(" ", wing);
        expectFail(() -> new AeroTables(blankKey));
        Map<String, AeroTable> nullValue = new HashMap<>();
        nullValue.put("wing", null);
        expectFail(() -> new AeroTables(nullValue));
        expectFail(() -> tables.require(null));
        expectFail(() -> tables.require(" "));
        expectFail(() -> tables.require("nope"));

        Map<String, AeroTable> single = new LinkedHashMap<>();
        single.put("one", wing);
        AeroTables one = new AeroTables(single);
        check(one.size() == 1 && one.require("one") == wing, "single table");

        System.out.println("AeroTablesTest OK");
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
