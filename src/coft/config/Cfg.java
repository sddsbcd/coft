package coft.config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配置读取：每个文件读一次、解析一次，之后模块直接读 {@link Human}/{@link PlayerCfg} 等静态字段。
 *
 * 查找顺序：-Dcoft.config=目录 → 当前目录/config → 上级/config → 上上级/config。
 * 找不到文件时使用代码里的默认值并告警一次（保证审计/测试在没有配置目录时也能跑）。
 */
public final class Cfg {

    private static final Map<String, Map<String, Object>> CACHE = new HashMap<>();
    private static final Set<String> WARNED = new HashSet<>();
    private static final String DIR = resolveDir();

    private Cfg() {
    }

    private static long configHash;
    private static boolean hashDone;

    /**
     * 五个配置文件的原始字节哈希（FNV-1a）。存档/回放用：配置换了但这个值没变，
     * 说明有人改了文件却没重启或换了目录。缺文件也混入一个标记，避免“都缺”撞成同一个值。
     */
    public static long configHash() {
        if (hashDone) {
            return configHash;
        }
        String[] names = {"human.json", "player.json", "enemy.json", "physics.json", "combat.json"};
        long h = 0xCBF29CE484222325L;
        for (String name : names) {
            File f = new File(DIR, name);
            h ^= name.hashCode();
            h *= 0x100000001B3L;
            if (!f.isFile()) {
                h ^= 0x9E3779B97F4A7C15L;
                h *= 0x100000001B3L;
                continue;
            }
            try {
                for (byte b : Files.readAllBytes(f.toPath())) {
                    h ^= b & 0xFF;
                    h *= 0x100000001B3L;
                }
            } catch (IOException e) {
                h ^= 0xDEADBEEFL;
            }
        }
        configHash = h;
        hashDone = true;
        return h;
    }

    private static String resolveDir() {
        String p = System.getProperty("coft.config");
        if (p != null && !p.isEmpty()) {
            return p;
        }
        File d = new File("config").getAbsoluteFile();
        for (int i = 0; i < 3; i++) {
            if (new File(d, "human.json").isFile()) {
                return d.getPath();
            }
            d = d.getParentFile();
            if (d == null) {
                break;
            }
        }
        return new File("config").getAbsolutePath();
    }

    public static String dir() {
        return DIR;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> file(String name) {
        Map<String, Object> m = CACHE.get(name);
        if (m != null) {
            return m;
        }
        File f = new File(DIR, name);
        if (!f.isFile()) {
            if (WARNED.add(name)) {
                System.err.println("[coft] 配置缺失，使用默认值: " + f);
            }
            m = new HashMap<>();
            CACHE.put(name, m);
            return m;
        }
        try {
            String text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            Object root = Json.parse(text);
            if (!(root instanceof Map)) {
                throw new IllegalStateException("根节点必须是对象: " + f);
            }
            m = (Map<String, Object>) root;
            CACHE.put(name, m);
            return m;
        } catch (IOException e) {
            throw new IllegalStateException("读取配置失败: " + f, e);
        } catch (RuntimeException e) {
            throw new IllegalStateException("解析配置失败: " + f, e);
        }
    }

    public static Object get(String fileName, String path) {
        Object cur = file(fileName);
        for (String key : path.split("\\.")) {
            if (!(cur instanceof Map)) {
                return null;
            }
            cur = ((Map<?, ?>) cur).get(key);
            if (cur == null) {
                return null;
            }
        }
        return cur;
    }

    public static float f(String fileName, String path, float def) {
        Object v = get(fileName, path);
        return v instanceof Number ? ((Number) v).floatValue() : def;
    }

    public static int i(String fileName, String path, int def) {
        Object v = get(fileName, path);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    public static boolean b(String fileName, String path, boolean def) {
        Object v = get(fileName, path);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    public static String s(String fileName, String path, String def) {
        Object v = get(fileName, path);
        return v instanceof String ? (String) v : def;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(String fileName, String path) {
        Object v = get(fileName, path);
        return v instanceof Map ? (Map<String, Object>) v : new HashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(String fileName, String path) {
        Object v = get(fileName, path);
        return v instanceof List ? (List<Object>) v : new ArrayList<>();
    }

    public static float[] fa(String fileName, String path, float[] def) {
        List<Object> l = list(fileName, path);
        if (l.isEmpty()) {
            return def;
        }
        float[] a = new float[l.size()];
        for (int k = 0; k < a.length; k++) {
            Object v = l.get(k);
            a[k] = v instanceof Number ? ((Number) v).floatValue() : def[Math.min(k, def.length - 1)];
        }
        return a;
    }
}
