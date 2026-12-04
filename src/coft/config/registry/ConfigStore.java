package coft.config.registry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 三层配置装载：debug > map > base，命中即停；启动时拍平成不可变快照。
 * 不做运行中写入、不做第四层、不做静默兜底。
 */
public final class ConfigStore {
    public static final String DIR_PROP = "coft.config.registry";
    public static final String MAP_PROP = "coft.config.map";
    public static final String DEBUG_PROP = "coft.config.debug";

    private final ConfigSchema schema;
    private final Path dir;
    private final String mapId;
    private final Path debugFile;
    private volatile ConfigSnapshot snapshot;

    public ConfigStore(ConfigSchema schema, Path dir, String mapId, Path debugFile) {
        this.schema = schema;
        this.dir = dir;
        this.mapId = mapId == null ? "" : mapId.trim();
        this.debugFile = debugFile;
        this.snapshot = build();
    }

    public static ConfigStore standard(ConfigSchema schema) {
        Path dir = Path.of(System.getProperty(DIR_PROP, "config/registry"));
        String map = System.getProperty(MAP_PROP, System.getenv().getOrDefault("COFT_MAP", ""));
        String debug = System.getProperty(DEBUG_PROP, System.getenv().getOrDefault("COFT_DEBUG_CONFIG", ""));
        Path debugFile = debug.isEmpty() ? dir.resolve("debug.conf") : Path.of(debug);
        return new ConfigStore(schema, dir, map, debugFile);
    }

    private ConfigSnapshot build() {
        Path baseFile = dir.resolve("base.conf");
        if (!Files.isRegularFile(baseFile)) {
            throw new ConfigException("缺少基础配置: " + baseFile);
        }
        ConfigLayer base = ConfigLayer.load(baseFile, schema);
        ConfigLayer map = ConfigLayer.empty("map");
        if (!mapId.isEmpty()) {
            Path f = dir.resolve("maps").resolve(mapId + ".conf");
            if (Files.isRegularFile(f)) {
                map = ConfigLayer.load(f, schema);
            }
        }
        ConfigLayer debug = ConfigLayer.empty("debug");
        if (debugFile != null && Files.isRegularFile(debugFile)) {
            debug = ConfigLayer.load(debugFile, schema);
        }

        Map<String, ConfigValue> flat = new LinkedHashMap<>();
        for (String path : schema.entries().keySet()) {
            ConfigValue v = debug.get(path);
            if (v == null) v = map.get(path);
            if (v == null) v = base.get(path);
            if (v == null) {
                throw new ConfigException("三层都没有路径: " + path);
            }
            flat.put(path, v);
        }
        return ConfigSnapshot.of(schema, flat);
    }

    public ConfigSnapshot snapshot() { return snapshot; }

    /** 显式重载（只应在重启/新会话时调用；物理线程持有旧快照不受影响）。 */
    public synchronized ConfigSnapshot reload() {
        snapshot = build();
        return snapshot;
    }
}
