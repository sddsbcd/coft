package coft.content;

import coft.host.Log;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 内容层总入口：丢包即识别。
 *
 * 目录约定：
 *   <MC 根>/coft/vehicles/<包目录>/   载具包（body = 渲染规格，rig = 物理数值）
 *   <MC 根>/coft/maps/<包目录>/       地图包（高度场 / 材质分布 / 布点）
 *
 * 启动三分支（都必须不崩）：
 *   快路径 FAST     —— 包内产物有效，直接载入；
 *   慢路径 SLOW     —— 产物缺失/失效，重编并写回包内；
 *   降级 DEGRADED   —— 包目录只读，产物只在内存里活着，本次有效、不落盘、不崩。
 * 编译失败不拖垮其他包：单包异常隔离成 FAILED，其余继续加载。
 */
public final class ContentStore {

    public enum Phase { FAST, SLOW, DEGRADED, FAILED }

    /** 单个包的加载结果。 */
    public static final class Entry {
        public final Package pkg;
        public final Phase phase;
        public final int bytes;
        public final String note;

        Entry(Package pkg, Phase phase, int bytes, String note) {
            this.pkg = pkg;
            this.phase = phase;
            this.bytes = bytes;
            this.note = note;
        }

        public String shortLine() {
            return String.format(Locale.ROOT, "%-8s %-14s %6d B  %s",
                    phase.name(), pkg.kind.key + "/" + pkg.id, bytes, note);
        }
    }

    public static final class Report {
        public final List<Entry> entries = new ArrayList<Entry>();
        public final List<String> warnings = new ArrayList<String>();
        public int fast;
        public int slow;
        public int degraded;
        public int failed;

        public int total() {
            return entries.size();
        }

        public Entry find(PkgKind kind, String id) {
            for (Entry e : entries) {
                if (e.pkg.kind == kind && e.pkg.id.equals(id)) {
                    return e;
                }
            }
            return null;
        }

        public String summary() {
            return "包 " + total() + "：快路径 " + fast + " / 慢路径 " + slow
                    + " / 降级 " + degraded + " / 失败 " + failed
                    + "，警告 " + warnings.size();
        }

        public void print() {
            Log.line("内容层：" + summary());
            for (Entry e : entries) {
                Log.line("  " + e.shortLine());
            }
            for (String w : warnings) {
                Log.warn("  " + w);
            }
        }
    }

    private ContentStore() { }

    public static Path coftRoot(Path mcRoot) {
        return mcRoot.resolve("coft");
    }

    /** 扫描全部包目录；结果按类型、目录名稳定排序。 */
    public static List<Package> scan(Path coftRoot) {
        return scan(coftRoot, null);
    }

    public static List<Package> scan(Path coftRoot, List<String> warnings) {
        List<Package> out = new ArrayList<Package>();
        Set<String> seen = new HashSet<String>();
        for (PkgKind kind : PkgKind.values()) {
            Path dir = coftRoot.resolve(kind.folder);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            for (Path sub : listDirs(dir)) {
                Package p;
                try {
                    p = build(kind, sub);
                } catch (Throwable t) {
                    warn(warnings, "包 " + sub.getFileName() + " 扫描失败：" + t);
                    continue;
                }
                if (p == null) {
                    continue;
                }
                String key = p.kind.key + "/" + p.id;
                if (!seen.add(key)) {
                    warn(warnings, "包 id 重复，已跳过：" + key + "（目录 " + p.folderName() + "）");
                    continue;
                }
                if (warnings != null) {
                    warnings.addAll(p.warnings);
                }
                out.add(p);
            }
        }
        return out;
    }

    /** 扫描 + 逐个加载，返回报告。任何单包失败都不影响其余包。 */
    public static Report load(Path coftRoot) {
        Report r = new Report();
        List<Package> pkgs = scan(coftRoot, r.warnings);
        for (Package p : pkgs) {
            Entry e = loadOne(p);
            r.entries.add(e);
            switch (e.phase) {
                case FAST: r.fast++; break;
                case SLOW: r.slow++; break;
                case DEGRADED: r.degraded++; break;
                default: r.failed++;
            }
        }
        return r;
    }

    /** 单包加载：先试缓存，失效就重编，写不回盘就降级。 */
    public static Entry loadOne(Package p) {
        // 空包必须显式失败：否则会编译出一份"合法但空"的产物，之后每轮都命中缓存，
        // 表面全绿、实际什么都没加载——这类静默失败比崩溃更难查。
        if (p.sources.isEmpty()) {
            return new Entry(p, Phase.FAILED, 0, "空包：目录内无源文件");
        }
        try {
            long srcHash = Hash64.ofFiles(p.root, p.sources);
            PkgCache.Loaded c = PkgCache.load(p, srcHash);
            if (c.ok()) {
                return new Entry(p, Phase.FAST, c.payload.length, "产物命中");
            }
            byte[] payload = buildPayload(p);
            boolean wrote = PkgCache.store(p, srcHash, payload);
            if (wrote) {
                return new Entry(p, Phase.SLOW, payload.length, "重编写回（原因：" + c.status + "）");
            }
            return new Entry(p, Phase.DEGRADED, payload.length, "只读，内存编译（原因：" + c.status + "）");
        } catch (Throwable t) {
            return new Entry(p, Phase.FAILED, 0, "编译失败：" + t);
        }
    }

    /**
     * 编译 payload：把包内参与指纹的源文件按路径序规范化打包。
     *
     * 这一层刻意保持"字节搬运"——真正的几何/数值编译在 M2 后半接上，
     * 但**产物字节必须同输入即同字节**，这条约束从第一天就锁死。
     */
    public static byte[] buildPayload(Package p) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(p.sources.size());
        for (Path f : p.sources) {
            String rel = p.root.relativize(f).toString().replace('\\', '/');
            byte[] pathBytes = rel.getBytes(StandardCharsets.UTF_8);
            byte[] data = Files.readAllBytes(f);
            out.writeInt(pathBytes.length);
            out.write(pathBytes);
            out.writeInt(data.length);
            out.write(data);
        }
        out.flush();
        return bos.toByteArray();
    }

    // ---- 内部 ----

    private static Package build(PkgKind dirKind, Path dir) throws IOException {
        Manifest m = Manifest.find(dir);
        String folder = dir.getFileName().toString();

        String id = m == null ? null : m.get(Manifest.ID);
        if (id == null || id.isEmpty()) {
            id = folder;
        }
        String illegal = checkId(id);
        List<String> warn = new ArrayList<String>();
        if (illegal != null) {
            warn.add("包 id 非法（" + illegal + "），已退回目录名：" + id + " → " + folder);
            id = folder;
        }

        PkgKind kind = dirKind;
        if (m != null) {
            PkgKind declared = PkgKind.byKey(m.get(Manifest.KIND));
            if (declared != null && declared != dirKind) {
                warn.add("包 " + id + " 清单声明 kind=" + declared.key
                        + "，但位于 " + dirKind.folder + "/，以清单为准");
                kind = declared;
            }
        }

        String name = m == null ? null : m.get(Manifest.NAME);
        if (name == null || name.isEmpty()) {
            name = id;
        }
        if (m != null && m.unknownKeys() > 0) {
            warn.add("包 " + id + " 清单含 " + m.unknownKeys() + " 个未知字段，已忽略");
        }

        List<Path> sources = collectSources(dir);
        Path body = resolveSpec(dir, m, Manifest.BODY, "body", sources, warn);
        Path rig = resolveSpec(dir, m, Manifest.RIG, "rig", sources, warn);
        Path heightmap = resolveSpec(dir, m, Manifest.HEIGHTMAP, "heightmap", sources, warn);
        Path mapMeta = resolveSpec(dir, m, Manifest.META, "meta", sources, warn);
        Path visual = resolveSpec(dir, m, Manifest.VISUAL, "visual", sources, warn);

        if (sources.isEmpty()) {
            warn.add("包 " + id + " 目录内无任何源文件");
        }
        if (kind == PkgKind.MAP) {
            if (heightmap == null) {
                warn.add("地图包 " + id + " 缺少高度图");
            }
        } else if (body == null && rig == null) {
            warn.add("包 " + id + " 既无 body 也无 rig，仅登记");
        }

        Package p = new Package(kind, id, name, dir, m == null ? null : m.file(),
                sources, body, rig, heightmap, mapMeta, visual);
        p.warnings.addAll(warn);
        return p;
    }

    /** id 合法性：不许路径分隔、空白、控制字符；点号开头也拒（防与缓存目录混淆）。 */
    private static String checkId(String id) {
        if (id.isEmpty()) {
            return "空";
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c < 0x21 || c > 0x7e || c == '/' || c == '\\' || c == ':') {
                return "含非法字符";
            }
        }
        if (id.startsWith(".")) {
            return "以点号开头";
        }
        return null;
    }

    /** 清单指定优先（相对包根解析，含 .. 一律拒绝）；未指定则按名字自动探测。 */
    private static Path resolveSpec(Path dir, Manifest m, String key, String prefix,
                                    List<Path> sources, List<String> warn) throws IOException {
        String rel = m == null ? null : m.get(key);
        if (rel != null && !rel.isEmpty()) {
            String norm = rel.replace('\\', '/');
            if (norm.contains("..")) {
                warn.add("包 " + dir.getFileName() + " 的 " + key + " 路径含 ..，已拒绝：" + rel);
            } else {
                Path f = dir.resolve(norm).normalize();
                if (Files.isRegularFile(f) && f.startsWith(dir)) {
                    return f;
                }
                warn.add("包 " + dir.getFileName() + " 的 " + key + " 指向的文件不存在：" + rel);
            }
        }
        for (Path f : sources) {
            String fn = f.getFileName().toString().toLowerCase(Locale.ROOT);
            if (fn.startsWith(prefix)) {
                return f;
            }
        }
        return null;
    }

    /** 包内全部常规文件，排除缓存目录与隐藏目录；按相对路径排序，保证指纹稳定。 */
    private static List<Path> collectSources(Path dir) throws IOException {
        final List<Path> out = new ArrayList<Path>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                Path rel = dir.relativize(p);
                for (Path seg : rel) {
                    String s = seg.toString();
                    if (s.equals(PkgCache.CACHE_DIR) || s.startsWith(".")) {
                        return;
                    }
                }
                out.add(p);
            });
        }
        Collections.sort(out, new Comparator<Path>() {
            @Override
            public int compare(Path a, Path b) {
                return a.toString().compareTo(b.toString());
            }
        });
        return out;
    }

    /** 只取一级子目录，跳过隐藏项，按名字排序。 */
    private static List<Path> listDirs(Path dir) {
        final List<Path> out = new ArrayList<Path>();
        try (Stream<Path> list = Files.list(dir)) {
            list.forEach(p -> {
                String n = p.getFileName().toString();
                if (!n.startsWith(".") && Files.isDirectory(p)) {
                    out.add(p);
                }
            });
        } catch (IOException e) {
            return out;
        }
        Collections.sort(out, new Comparator<Path>() {
            @Override
            public int compare(Path a, Path b) {
                return a.getFileName().toString().compareTo(b.getFileName().toString());
            }
        });
        return out;
    }

    private static void warn(List<String> warnings, String msg) {
        Log.warn(msg);
        if (warnings != null) {
            warnings.add(msg);
        }
    }
}
