package coft.flight.io;

import coft.config.Json;
import coft.flight.aero.AeroBlocker;
import coft.flight.aero.AeroCell;
import coft.flight.aero.AeroSurface;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 读取飞机包里的 aero_surface.json。
 *
 * JSON 根对象：
 *   cells:    必填，非空数组
 *   blockers: 可选，默认空数组
 *
 * cell 字段：id, r, area, chord, span, forward, normal, spanAxis, tableId；
 *   group / emitterGroup / receiverGroup / thickness / forceOffset 可选；
 *   controlBinding 可选（id + sign/gain）。
 * blocker 字段：id, center, halfExtents, k, L, cd；orientation 可选（默认单位四元数）。
 */
public final class AeroSurfaceJson {
    private AeroSurfaceJson() {
    }

    public static AeroSurface load(Path file) throws IOException {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        return parse(json, file.toString());
    }

    public static AeroSurface parse(String json, String sourceName) {
        Object rootObj;
        try {
            rootObj = Json.parse(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(sourceName + ": " + messageOf(e), e);
        }

        try {
            Map<String, Object> root = asMap(rootObj, sourceName + " 根");
            List<Object> cellList = asList(root.get("cells"), sourceName + ".cells");
            if (cellList.isEmpty()) {
                throw new IllegalArgumentException(sourceName + ".cells 不能为空");
            }

            List<AeroCell> cells = new ArrayList<>(cellList.size());
            for (int i = 0; i < cellList.size(); i++) {
                String where = sourceName + ".cells[" + i + "]";
                cells.add(parseCell(asMap(cellList.get(i), where), where));
            }

            List<AeroBlocker> blockers = new ArrayList<>();
            Object blockerObj = root.get("blockers");
            if (blockerObj != null) {
                List<Object> blockerList = asList(blockerObj, sourceName + ".blockers");
                for (int i = 0; i < blockerList.size(); i++) {
                    String where = sourceName + ".blockers[" + i + "]";
                    blockers.add(parseBlocker(asMap(blockerList.get(i), where), where));
                }
            }

            return new AeroSurface(cells, blockers);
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

    private static AeroCell parseCell(Map<String, Object> m, String where) {
        String id = requireString(m, "id", where);
        String w = where + "(id=" + id + ")";

        String group = optString(m, "group", w, "");
        String tableId = requireString(m, "tableId", w);
        String emitterGroup = optString(m, "emitterGroup", w, group);
        String receiverGroup = optString(m, "receiverGroup", w, group);

        double[] r = vec3(m, "r", w);
        double area = requireDouble(m, "area", w);
        double chord = requireDouble(m, "chord", w);
        double span = requireDouble(m, "span", w);
        double[] forward = vec3(m, "forward", w);
        double[] normal = vec3(m, "normal", w);
        double[] spanAxis = vec3(m, "spanAxis", w);
        double thickness = optDouble(m, "thickness", w, 0.0);

        String controlId = null;
        double controlSign = 1.0;
        double controlGain = 1.0;
        Object controlObj = m.get("controlBinding");
        if (controlObj != null) {
            Map<String, Object> control = asMap(controlObj, w + ".controlBinding");
            controlId = requireString(control, "id", w + ".controlBinding");
            controlSign = optDouble(control, "sign", w + ".controlBinding", 1.0);
            controlGain = optDouble(control, "gain", w + ".controlBinding", 1.0);
        }

        double[] forceOffset = m.get("forceOffset") == null
                ? new double[] {0.0, 0.0, 0.0}
                : vec3(m, "forceOffset", w);

        return new AeroCell(
                id, group, tableId, emitterGroup, receiverGroup,
                r[0], r[1], r[2],
                area, chord, span,
                forward[0], forward[1], forward[2],
                normal[0], normal[1], normal[2],
                spanAxis[0], spanAxis[1], spanAxis[2],
                thickness,
                controlId, controlSign, controlGain,
                forceOffset[0], forceOffset[1], forceOffset[2]);
    }

    private static AeroBlocker parseBlocker(Map<String, Object> m, String where) {
        String id = requireString(m, "id", where);
        String w = where + "(id=" + id + ")";
        double[] center = vec3(m, "center", w);
        double[] halfExtents = vec3(m, "halfExtents", w);
        double[] q = m.get("orientation") == null
                ? new double[] {1.0, 0.0, 0.0, 0.0}
                : vec4(m, "orientation", w);
        double k = requireDouble(m, "k", w);
        double attenuationLength = requireDouble(m, "L", w);
        double cd = requireDouble(m, "cd", w);
        return new AeroBlocker(
                id,
                center[0], center[1], center[2],
                halfExtents[0], halfExtents[1], halfExtents[2],
                q[0], q[1], q[2], q[3],
                k, attenuationLength, cd);
    }

    private static Map<String, Object> asMap(Object value, String where) {
        if (!(value instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException(where + " 必须是对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) m;
        return result;
    }

    private static List<Object> asList(Object value, String where) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(where + " 必须是数组");
        }
        List<Object> result = new ArrayList<>(list.size());
        for (Object item : list) {
            result.add(item);
        }
        return result;
    }

    private static String requireString(Map<String, Object> m, String key, String where) {
        Object value = m.get(key);
        if (!(value instanceof String s) || s.isBlank()) {
            throw new IllegalArgumentException(where + "." + key + " 必须是非空字符串");
        }
        return s;
    }

    private static String optString(Map<String, Object> m, String key, String where, String fallback) {
        Object value = m.get(key);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof String s)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是字符串");
        }
        return s;
    }

    private static double requireDouble(Map<String, Object> m, String key, String where) {
        Object value = m.get(key);
        if (!(value instanceof Number n)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是数字");
        }
        double d = n.doubleValue();
        if (!Double.isFinite(d)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是有限数");
        }
        return d;
    }

    private static double optDouble(Map<String, Object> m, String key, String where, double fallback) {
        Object value = m.get(key);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Number n)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是数字");
        }
        double d = n.doubleValue();
        if (!Double.isFinite(d)) {
            throw new IllegalArgumentException(where + "." + key + " 必须是有限数");
        }
        return d;
    }

    private static double[] vec3(Map<String, Object> m, String key, String where) {
        List<Object> list = asList(m.get(key), where + "." + key);
        if (list.size() != 3) {
            throw new IllegalArgumentException(where + "." + key + " 必须是长度 3 的数组");
        }
        double[] result = new double[3];
        for (int i = 0; i < 3; i++) {
            result[i] = number(list.get(i), where + "." + key + "[" + i + "]");
        }
        return result;
    }

    private static double[] vec4(Map<String, Object> m, String key, String where) {
        List<Object> list = asList(m.get(key), where + "." + key);
        if (list.size() != 4) {
            throw new IllegalArgumentException(where + "." + key + " 必须是长度 4 的数组");
        }
        double[] result = new double[4];
        for (int i = 0; i < 4; i++) {
            result[i] = number(list.get(i), where + "." + key + "[" + i + "]");
        }
        return result;
    }

    private static double number(Object value, String where) {
        if (!(value instanceof Number n)) {
            throw new IllegalArgumentException(where + " 必须是数字");
        }
        double d = n.doubleValue();
        if (!Double.isFinite(d)) {
            throw new IllegalArgumentException(where + " 必须是有限数");
        }
        return d;
    }
}
