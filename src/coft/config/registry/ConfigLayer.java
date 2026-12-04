package coft.config.registry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 一层配置：只读路径->值；文件格式就是 "path = value"，# 注释。 */
public final class ConfigLayer {
    private final String name;
    private final Map<String, ConfigValue> values;

    private ConfigLayer(String name, Map<String, ConfigValue> values) {
        this.name = name;
        this.values = Map.copyOf(values);
    }

    public static ConfigLayer empty(String name) {
        return new ConfigLayer(name, Map.of());
    }

    public static ConfigLayer load(Path file, ConfigSchema schema) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8), schema, file.toString());
        } catch (IOException e) {
            throw new ConfigException("读配置失败: " + file, e);
        }
    }

    public static ConfigLayer parse(String text, ConfigSchema schema, String where) {
        Map<String, ConfigValue> map = new LinkedHashMap<>();
        String[] lines = text.split("\\R", -1);
        for (int n = 0; n < lines.length; n++) {
            String line = lines[n].trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new ConfigException(where + ":" + (n + 1) + " 缺少 '=': " + line);
            }
            String path = line.substring(0, eq).trim();
            String raw = line.substring(eq + 1).trim();
            if (map.containsKey(path)) {
                throw new ConfigException(where + ":" + (n + 1) + " 重复路径: " + path);
            }
            map.put(path, schema.parse(path, raw, where + ":" + (n + 1)));
        }
        return new ConfigLayer(where, map);
    }

    public String name() { return name; }
    public boolean has(String path) { return values.containsKey(path); }
    public ConfigValue get(String path) { return values.get(path); }
    public Map<String, ConfigValue> values() { return values; }
}
