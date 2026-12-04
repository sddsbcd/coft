package coft.config.registry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 三层拍平后的不可变快照；物理线程只读，没有任何 setter。 */
public final class ConfigSnapshot {
    private final ConfigSchema schema;
    private final Map<String, ConfigValue> values;

    ConfigSnapshot(ConfigSchema schema, Map<String, ConfigValue> values) {
        this.schema = schema;
        this.values = Map.copyOf(values);
    }

    public static ConfigSnapshot of(ConfigSchema schema, Map<String, ConfigValue> values) {
        for (String path : schema.entries().keySet()) {
            ConfigValue v = values.get(path);
            if (v == null) {
                throw new ConfigException("缺少配置路径: " + path);
            }
            ConfigValue.Type want = schema.entry(path).type;
            if (v.type() != want) {
                throw new ConfigException("配置类型不符: " + path + " 需要 " + want + "，实际 " + v.type());
            }
        }
        return new ConfigSnapshot(schema, values);
    }

    public static ConfigSnapshot fromText(String text, ConfigSchema schema) {
        ConfigLayer layer = ConfigLayer.parse(text, schema, "<snapshot>");
        for (String path : schema.entries().keySet()) {
            if (!layer.has(path)) {
                throw new ConfigException("<snapshot> 缺少路径: " + path);
            }
        }
        return new ConfigSnapshot(schema, layer.values());
    }

    public boolean has(String path) {
        return values.containsKey(path);
    }

    public float getFloat(String path) {
        ConfigValue v = require(path, ConfigValue.Type.FLOAT);
        return v.asFloat();
    }

    public int getInt(String path) {
        return require(path, ConfigValue.Type.INT).asInt();
    }

    public boolean getBool(String path) {
        return require(path, ConfigValue.Type.BOOL).asBool();
    }

    public String getEnum(String path) {
        return require(path, ConfigValue.Type.ENUM).asEnum();
    }

    private ConfigValue require(String path, ConfigValue.Type want) {
        ConfigValue v = values.get(path);
        if (v == null) {
            throw new ConfigException("快照缺少路径: " + path);
        }
        if (v.type() != want) {
            throw new ConfigException("路径 " + path + " 类型为 " + v.type() + "，不是 " + want);
        }
        return v;
    }

    public String toText() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ConfigValue> e : new TreeMap<>(values).entrySet()) {
            sb.append(e.getKey()).append(" = ").append(e.getValue().render()).append('\n');
        }
        return sb.toString();
    }

    public void save(Path file) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, toText(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ConfigException("导出配置失败: " + file, e);
        }
    }

    /** 返回从 this 到 newer 发生变化的路径，按字典序。 */
    public List<String> diff(ConfigSnapshot newer) {
        List<String> out = new ArrayList<>();
        for (String path : new TreeMap<>(values).keySet()) {
            ConfigValue a = values.get(path);
            ConfigValue b = newer.values.get(path);
            if (b == null || !a.render().equals(b.render()) || a.type() != b.type()) {
                out.add(path);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public Map<String, ConfigValue> values() { return values; }
}
