package coft.flight.io;

import coft.config.Json;
import coft.flight.aero.AeroTable;
import coft.flight.aero.AeroTables;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读取飞机包里的 aero_tables.json。
 *
 * JSON 根对象：
 *   tables: 必填，非空对象，id -> 表
 *
 * 每个表：
 *   alpha: 必填，弧度、严格递增、至少 2 项
 *   cl/cd: 必填，与 alpha 等长
 *   cm:    可选，与 alpha 等长；缺省全 0
 */
public final class AeroTablesJson {
    private AeroTablesJson() {
    }

    public static AeroTables load(Path file) throws IOException {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        return parse(json, file.toString());
    }

    public static AeroTables parse(String json, String sourceName) {
        Object rootObj;
        try {
            rootObj = Json.parse(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(sourceName + ": " + messageOf(e), e);
        }

        try {
            Map<String, Object> root = asMap(rootObj, sourceName + " 根");
            Map<String, Object> tableMap = asMap(root.get("tables"), sourceName + ".tables");
            if (tableMap.isEmpty()) {
                throw new IllegalArgumentException(sourceName + ".tables 不能为空");
            }

            Map<String, AeroTable> tables = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : tableMap.entrySet()) {
                String id = e.getKey();
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException(sourceName + ".tables 的 id 不能为空");
                }
                String where = sourceName + ".tables." + id;
                Map<String, Object> tableObj = asMap(e.getValue(), where);
                double[] alpha = doubleArray(tableObj, "alpha", where);
                double[] cl = doubleArray(tableObj, "cl", where);
                double[] cd = doubleArray(tableObj, "cd", where);
                double[] cm = tableObj.get("cm") == null
                        ? null
                        : doubleArray(tableObj, "cm", where);
                try {
                    AeroTable table = new AeroTable(alpha, cl, cd, cm);
                    tables.put(id, table);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException(where + ": " + messageOf(ex), ex);
                }
            }
            return new AeroTables(tables);
        } catch (IllegalArgumentException e) {
            String message = e.getMessage();
            if (message != null && message.startsWith(sourceName)) {
                throw e;
            }
            throw new IllegalArgumentException(sourceName + ": " + messageOf(e), e);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(sourceName + ": " + messageOf(e), e);
        }
    }

    private static String messageOf(Throwable e) {
        String message = e.getMessage();
        return message == null ? e.toString() : message;
    }

    private static Map<String, Object> asMap(Object value, String where) {
        if (!(value instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException(where + " 必须是对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) m;
        return result;
    }

    private static double[] doubleArray(Map<String, Object> m, String key, String where) {
        Object value = m.get(key);
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是数组");
        }
        if (list.isEmpty()) {
            throw new IllegalArgumentException(where + "." + key + " 不能为空");
        }
        List<Object> items = new ArrayList<>(list.size());
        items.addAll(list);
        double[] result = new double[items.size()];
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            if (!(item instanceof Number n)) {
                throw new IllegalArgumentException(where + "." + key + "[" + i + "] 必须是数字");
            }
            double d = n.doubleValue();
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException(where + "." + key + "[" + i + "] 必须是有限数");
            }
            result[i] = d;
        }
        return result;
    }
}
