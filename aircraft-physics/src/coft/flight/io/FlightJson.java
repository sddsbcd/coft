package coft.flight.io;

import coft.config.Json;
import coft.flight.aircraft.AircraftSpec;
import coft.flight.aircraft.MassProperties;
import coft.flight.controls.ControlAxis;
import coft.flight.controls.ControlSurfaceSpec;
import coft.flight.propulsion.ThrustSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 读取飞机包里的 flight.json。
 *
 * JSON 根对象：
 *   massKg: 必填正数
 *   inertia: 必填对象，ixx/iyy/izz 必填，ixy/ixz/iyz 可选（默认 0）；
 *            矩阵元素按 MassProperties 约定解释
 *   engines: 必填数组，可为空；每项 { id, r:[x,y,z], direction:[x,y,z], maxThrustN }
 *   controls: 必填数组，可为空；每项 { id, axis, minRad, maxRad, rateRadPerSec }
 *
 * 未知字段忽略；所有错误带 sourceName 前缀。
 */
public final class FlightJson {
    private FlightJson() {
    }

    public static AircraftSpec load(Path file) throws IOException {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        return parse(json, file.toString());
    }

    public static AircraftSpec parse(String json, String sourceName) {
        Object rootObj;
        try {
            rootObj = Json.parse(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(sourceName + ": " + messageOf(e), e);
        }

        try {
            Map<String, Object> root = asMap(rootObj, sourceName + " 根");
            double massKg = requireDouble(root, "massKg", sourceName);
            if (!(massKg > 0.0)) {
                throw new IllegalArgumentException(sourceName + ".massKg 必须大于 0");
            }

            Map<String, Object> inertia = asMap(root.get("inertia"), sourceName + ".inertia");
            double ixx = requireDouble(inertia, "ixx", sourceName + ".inertia");
            double iyy = requireDouble(inertia, "iyy", sourceName + ".inertia");
            double izz = requireDouble(inertia, "izz", sourceName + ".inertia");
            double ixy = optDouble(inertia, "ixy", sourceName + ".inertia", 0.0);
            double ixz = optDouble(inertia, "ixz", sourceName + ".inertia", 0.0);
            double iyz = optDouble(inertia, "iyz", sourceName + ".inertia", 0.0);

            MassProperties mass;
            try {
                mass = new MassProperties(massKg, ixx, iyy, izz, ixy, ixz, iyz);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(sourceName + ".inertia: " + messageOf(e), e);
            }

            List<Object> engineList = asList(root.get("engines"), sourceName + ".engines");
            List<ThrustSource> engines = new ArrayList<>(engineList.size());
            for (int i = 0; i < engineList.size(); i++) {
                String where = sourceName + ".engines[" + i + "]";
                engines.add(parseEngine(asMap(engineList.get(i), where), where));
            }

            List<Object> controlList = asList(root.get("controls"), sourceName + ".controls");
            List<ControlSurfaceSpec> controls = new ArrayList<>(controlList.size());
            for (int i = 0; i < controlList.size(); i++) {
                String where = sourceName + ".controls[" + i + "]";
                controls.add(parseControl(asMap(controlList.get(i), where), where));
            }

            return new AircraftSpec(mass, engines, controls);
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

    private static ThrustSource parseEngine(Map<String, Object> m, String where) {
        String id = requireString(m, "id", where);
        String w = where + "(id=" + id + ")";
        double[] r = vec3(m, "r", w);
        double[] dir = vec3(m, "direction", w);
        double maxThrustN = requireDouble(m, "maxThrustN", w);
        try {
            return new ThrustSource(id, r[0], r[1], r[2],
                    dir[0], dir[1], dir[2], maxThrustN);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(w + ": " + messageOf(e), e);
        }
    }

    private static ControlSurfaceSpec parseControl(Map<String, Object> m, String where) {
        String id = requireString(m, "id", where);
        String w = where + "(id=" + id + ")";
        String axisText = requireString(m, "axis", w);
        ControlAxis axis;
        try {
            axis = ControlAxis.valueOf(axisText.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(w + ".axis 非法: " + axisText, e);
        }
        double minRad = requireDouble(m, "minRad", w);
        double maxRad = requireDouble(m, "maxRad", w);
        double rateRadPerSec = requireDouble(m, "rateRadPerSec", w);
        try {
            return new ControlSurfaceSpec(id, axis, minRad, maxRad, rateRadPerSec);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(w + ": " + messageOf(e), e);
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
