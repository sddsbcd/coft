package coft.content;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 包清单：行式 key = value（也接受 key : value），'#' 或 ';' 起注释。
 *
 * 三条约定：
 *   1. 未知字段一律忽略——老加载器碰到新包不许报错，但要计数，自检看得见；
 *   2. 键名大小写不敏感，值原样保留（只 trim 首尾空白）；
 *   3. 没有清单也是合法的包：走目录名兜底 + 自动探测 body/rig。
 */
public final class Manifest {

    /** 清单文件候选名，按顺序取第一个存在的。 */
    public static final String[] NAMES = { "coft.pkg", "manifest.txt", "package.txt" };

    public static final String ID = "id";
    public static final String NAME = "name";
    public static final String KIND = "kind";
    public static final String BODY = "body";
    public static final String RIG = "rig";
    /** 地图包文件（相对包根）。 */
    public static final String HEIGHTMAP = "heightmap";
    public static final String META = "meta";
    public static final String VISUAL = "visual";
    /** 人物包：骨架/护甲模型与武器。 */
    public static final String MODEL = "model";
    public static final String WEAPON = "weapon";

    private static final List<String> KNOWN = Arrays.asList(
            ID, NAME, KIND, BODY, RIG, HEIGHTMAP, META, VISUAL, MODEL, WEAPON);

    private final Path file;
    private final Map<String, String> kv = new LinkedHashMap<String, String>();
    private int unknownKeys;

    private Manifest(Path file) {
        this.file = file;
    }

    /** 在包目录里找清单；找不到返回 null（合法情况）。 */
    public static Manifest find(Path dir) throws IOException {
        for (String n : NAMES) {
            Path f = dir.resolve(n);
            if (Files.isRegularFile(f)) {
                return parse(f);
            }
        }
        return null;
    }

    public static Manifest parse(Path file) throws IOException {
        Manifest m = new Manifest(file);
        for (String rawLine : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            int eq = line.indexOf('=');
            int colon = line.indexOf(':');
            int cut;
            if (eq < 0) {
                cut = colon;
            } else if (colon < 0) {
                cut = eq;
            } else {
                cut = Math.min(eq, colon);
            }
            if (cut <= 0) {
                m.unknownKeys++;
                continue;
            }
            String k = line.substring(0, cut).trim().toLowerCase();
            String v = line.substring(cut + 1).trim();
            if (KNOWN.contains(k)) {
                m.kv.put(k, v);
            } else {
                m.unknownKeys++;
            }
        }
        return m;
    }

    public Path file() {
        return file;
    }

    public String get(String key) {
        return kv.get(key);
    }

    public int unknownKeys() {
        return unknownKeys;
    }

    public boolean isEmpty() {
        return kv.isEmpty();
    }

    @Override
    public String toString() {
        return "Manifest(" + file.getFileName() + ", 字段 " + kv.size() + ", 忽略 " + unknownKeys + ")";
    }
}
