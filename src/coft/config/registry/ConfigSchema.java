package coft.config.registry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 中央 schema：路径 -> 类型；所有模块共用，不另造配置 API。 */
public final class ConfigSchema {
    public static final class Entry {
        public final ConfigValue.Type type;
        public final Set<String> enumValues;

        Entry(ConfigValue.Type type, Set<String> enumValues) {
            this.type = type;
            this.enumValues = enumValues;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public ConfigSchema defineFloat(String path) { entries.put(path, new Entry(ConfigValue.Type.FLOAT, null)); return this; }
    public ConfigSchema defineInt(String path) { entries.put(path, new Entry(ConfigValue.Type.INT, null)); return this; }
    public ConfigSchema defineBool(String path) { entries.put(path, new Entry(ConfigValue.Type.BOOL, null)); return this; }
    public ConfigSchema defineEnum(String path, String... values) {
        entries.put(path, new Entry(ConfigValue.Type.ENUM, Set.of(values)));
        return this;
    }

    public Map<String, Entry> entries() { return Collections.unmodifiableMap(entries); }

    public Entry entry(String path) {
        Entry e = entries.get(path);
        if (e == null) {
            throw new ConfigException("schema 未声明路径: " + path);
        }
        return e;
    }

    /** 把文本按 schema 解释成值；类型不符/枚举非法直接报错。 */
    public ConfigValue parse(String path, String raw, String where) {
        Entry e = entry(path);
        try {
            return switch (e.type) {
                case FLOAT -> {
                    float v = Float.parseFloat(raw.trim());
                    if (!Float.isFinite(v)) throw new NumberFormatException("non-finite");
                    yield ConfigValue.ofFloat(v);
                }
                case INT -> ConfigValue.ofInt(Integer.parseInt(raw.trim()));
                case BOOL -> {
                    String s = raw.trim();
                    if (!"true".equals(s) && !"false".equals(s)) throw new IllegalArgumentException("bool 只能是 true/false");
                    yield ConfigValue.ofBool(Boolean.parseBoolean(s));
                }
                case ENUM -> {
                    String s = raw.trim();
                    if (!e.enumValues.contains(s)) throw new IllegalArgumentException("枚举值非法: " + s + "，允许 " + e.enumValues);
                    yield ConfigValue.ofEnum(s);
                }
            };
        } catch (RuntimeException ex) {
            throw new ConfigException(where + " 路径 " + path + " 类型错误（" + e.type + "）: " + raw, ex);
        }
    }
}
