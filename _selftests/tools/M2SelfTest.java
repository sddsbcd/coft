package coft.tools;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import coft.content.ContentStore;
import coft.content.Hash64;
import coft.content.Package;
import coft.content.PkgCache;
import coft.content.PkgKind;
import coft.host.Cfg;

/**
 * M2 自检：内容包管线（扫描 / 清单 / 三分支 / 缓存失效 / 确定性）。
 *
 * 立场：缓存是最容易"看起来能用、其实每次都在重编"的地方，所以每条快路径都配一条
 * 反向用例——改一个字节必须失效、产物被篡改必须拦下、只读目录必须降级而不是崩。
 *
 * 沙箱默认落在系统临时目录（/tmp 一类），不碰工程目录。
 */
public final class M2SelfTest {

    private static int pass;
    private static int fail;
    private static int skip;
    private static final List<String> failures = new ArrayList<String>();

    private static Path sandbox;

    public static void main(String[] args) throws Exception {
        System.out.println("=== COFT M2 自检：内容包管线 ===");
        System.out.println("版本 " + Cfg.VERSION + "  缓存目录=" + PkgCache.CACHE_DIR
                + "  产物格式 v" + PkgCache.FORMAT_VER + "  编译器 v" + PkgCache.COMPILER_VER);

        String tmp = args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir");
        sandbox = Paths.get(tmp, "coft-m2-sandbox").toAbsolutePath();
        deleteRecursive(sandbox);

        testScanAndManifest();
        testFirstLoadAllSlow();
        testSecondLoadAllFast();
        testPayloadIsDeterministic();
        testCacheDirNotInSourceHash();
        testSourceChangeInvalidates();
        testCorruptPayloadCaught();
        testCompilerAndKindMismatch();
        testReadOnlyDegrades();
        testDuplicateIdSkipped();
        testBadPackageIsolated();
        testMissingRootIsHarmless();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " / 跳过 " + skip + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M2 自检全部通过。");
    }

    // ---- 1. 扫描与清单 ----

    private static void testScanAndManifest() throws Exception {
        System.out.println();
        System.out.println("[1] 扫描与清单解析");
        Path mc = layout();

        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc));
        check("识别出 4 个包", pkgs.size() == 4, "实际 " + pkgs.size());

        Package alpha = pkg(pkgs, PkgKind.VEHICLE, "m4a3");
        check("目录名 ≠ id：alpha 的 id 取自清单", alpha != null, "未找到 m4a3");
        if (alpha != null) {
            check("alpha 有 body", alpha.body != null && alpha.body.getFileName().toString().equals("body.txt"), "");
            check("alpha 有 rig", alpha.rig != null && alpha.rig.getFileName().toString().equals("rig.txt"), "");
            check("alpha 记录了清单文件", alpha.manifestFile != null, "");
        }

        Package beta = pkg(pkgs, PkgKind.VEHICLE, "beta");
        check("无清单包用目录名兜底作 id", beta != null, "未找到 beta");
        if (beta != null) {
            check("无清单时自动探测到 body", beta.body != null && beta.body.getFileName().toString().equals("body.dat"), "");
            check("无清单时自动探测到 rig", beta.rig != null && beta.rig.getFileName().toString().equals("rig.dat"), "");
        }

        Package delta = pkg(pkgs, PkgKind.MAP, "normandy");
        check("地图包：清单里 kind=map 覆盖目录默认", delta != null, "未找到 normandy");

        Package gamma = pkg(pkgs, PkgKind.VEHICLE, "gamma");
        check("清单里的路径穿越含 .. 被拒绝", gamma != null && gamma.body == null, "gamma.body="
                + (gamma == null ? "包不存在" : String.valueOf(gamma.body)));
        if (gamma != null) {
            check("被拒后仍自动探测到 rig", gamma.rig != null, "");
            boolean warned = false;
            for (String w : gamma.warnings) {
                if (w.contains("..")) {
                    warned = true;
                }
            }
            check("路径穿越有告警留痕", warned, gamma.warnings.toString());
        }

        boolean unknownWarned = false;
        if (alpha != null) {
            for (String w : alpha.warnings) {
                if (w.contains("未知字段")) {
                    unknownWarned = true;
                }
            }
        }
        check("清单未知字段被忽略且计数告警", unknownWarned, alpha == null ? "" : alpha.warnings.toString());
    }

    // ---- 2. 首轮：无产物 → 慢路径 ----

    private static void testFirstLoadAllSlow() {
        System.out.println();
        System.out.println("[2] 首轮加载（无产物 → 慢路径并写回）");
        ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(Paths.get(sandbox.toString(), "mc")));
        check("全部走慢路径", r.slow == 4 && r.fast == 0 && r.failed == 0,
                "fast=" + r.fast + " slow=" + r.slow + " deg=" + r.degraded + " fail=" + r.failed);
        check("每包产物均落盘", cacheFiles(Paths.get(sandbox.toString(), "mc")).size() == 4,
                "产物数=" + cacheFiles(Paths.get(sandbox.toString(), "mc")).size());
        check("产物大小 > 头长度", allCacheBiggerThanHeader(), "");
    }

    // ---- 3. 二轮：产物命中 → 快路径 ----

    private static void testSecondLoadAllFast() {
        System.out.println();
        System.out.println("[3] 二轮加载（产物命中 → 快路径）");
        ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(Paths.get(sandbox.toString(), "mc")));
        check("全部走快路径", r.fast == 4 && r.slow == 0 && r.failed == 0,
                "fast=" + r.fast + " slow=" + r.slow + " deg=" + r.degraded + " fail=" + r.failed);
    }

    // ---- 4. 产物确定性 ----

    private static void testPayloadIsDeterministic() throws Exception {
        System.out.println();
        System.out.println("[4] 产物确定性（同输入 → 同字节）");
        Path mc = Paths.get(sandbox.toString(), "mc");
        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc));
        boolean allSame = true;
        String detail = "";
        for (Package p : pkgs) {
            byte[] a = ContentStore.buildPayload(p);
            byte[] b = ContentStore.buildPayload(p);
            if (!Arrays.equals(a, b)) {
                allSame = false;
                detail = p.id + " 两次编译字节不同";
            }
            PkgCache.Loaded cached = PkgCache.load(p, Hash64.ofFiles(p.root, p.sources));
            if (cached.ok() && !Arrays.equals(a, cached.payload)) {
                allSame = false;
                detail = p.id + " 内存编译与磁盘产物字节不同";
            }
        }
        check("两次编译、内存与磁盘三者逐字节一致", allSame, detail);
    }

    // ---- 5. 缓存目录不参与指纹 ----

    private static void testCacheDirNotInSourceHash() throws Exception {
        System.out.println();
        System.out.println("[5] 产物写盘不污染源指纹（否则每轮都失效）");
        Path mc = Paths.get(sandbox.toString(), "mc");
        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc));
        boolean stable = true;
        String detail = "";
        for (Package p : pkgs) {
            long h1 = Hash64.ofFiles(p.root, p.sources);
            byte[] payload = ContentStore.buildPayload(p);
            PkgCache.store(p, h1, payload);
            long h2 = Hash64.ofFiles(p.root, p.sources);
            if (h1 != h2) {
                stable = false;
                detail = p.id + " 指纹被自身产物改变";
            }
            if (p.sources.size() == 0) {
                stable = false;
                detail = p.id + " 源文件为空";
            }
        }
        check("写产物前后指纹不变", stable, detail);

        ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(mc));
        check("连续加载不产生重编循环", r.fast == 4 && r.slow == 0, "fast=" + r.fast + " slow=" + r.slow);
    }

    // ---- 6. 源变 → 失效 ----

    private static void testSourceChangeInvalidates() throws Exception {
        System.out.println();
        System.out.println("[6] 改源文件 → 仅该包失效");
        Path mc = Paths.get(sandbox.toString(), "mc");
        write(mc.resolve("coft/vehicles/alpha/rig.txt"), "mass=32.5\narmor=51\n# 改过\n");

        ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(mc));
        ContentStore.Entry e = r.find(PkgKind.VEHICLE, "m4a3");
        check("被改的包重新编译", e != null && e.phase == ContentStore.Phase.SLOW, e == null ? "" : e.shortLine());
        check("其余包不受影响", r.fast == 3, "fast=" + r.fast);
        check("重新编译后再次命中", ContentStore.load(ContentStore.coftRoot(mc)).fast == 4, "");
    }

    // ---- 7. 产物被篡改 → CRC 拦下 ----

    private static void testCorruptPayloadCaught() throws Exception {
        System.out.println();
        System.out.println("[7] 产物被篡改 → CRC 拦下并自动修复");
        Path mc = Paths.get(sandbox.toString(), "mc");
        Path alphaCache = mc.resolve("coft/vehicles/alpha").resolve(PkgCache.CACHE_DIR).resolve("m4a3" + PkgCache.EXT);
        byte[] bytes = Files.readAllBytes(alphaCache);
        bytes[bytes.length - 1] ^= 0x5a;
        Files.write(alphaCache, bytes);

        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc));
        Package alpha = pkg(pkgs, PkgKind.VEHICLE, "m4a3");
        PkgCache.Loaded bad = PkgCache.load(alpha, Hash64.ofFiles(alpha.root, alpha.sources));
        check("篡改被判定为 BAD_CRC", bad.status == PkgCache.Status.BAD_CRC, "status=" + bad.status);

        ContentStore.Entry e = ContentStore.loadOne(alpha);
        check("加载器自动重编修复", e.phase == ContentStore.Phase.SLOW, e.shortLine());
        ContentStore.Entry again = ContentStore.loadOne(alpha);
        check("修复后恢复快路径", again.phase == ContentStore.Phase.FAST, again.shortLine());
    }

    // ---- 8. 编译器版本 / 类型不匹配 ----

    private static void testCompilerAndKindMismatch() throws Exception {
        System.out.println();
        System.out.println("[8] 产物头自描述：编译器版本与包类型不匹配都要拦");
        Path mc = Paths.get(sandbox.toString(), "mc");
        Path betaCache = mc.resolve("coft/vehicles/beta").resolve(PkgCache.CACHE_DIR).resolve("beta" + PkgCache.EXT);

        byte[] good = Files.readAllBytes(betaCache);
        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc));
        Package beta = pkg(pkgs, PkgKind.VEHICLE, "beta");
        long srcHash = Hash64.ofFiles(beta.root, beta.sources);

        byte[] stale = good.clone();
        stale[10] = 0;
        stale[11] = 99;
        Files.write(betaCache, stale);
        check("编译器版本不符 → COMPILER_STALE",
                PkgCache.load(beta, srcHash).status == PkgCache.Status.COMPILER_STALE, "");

        byte[] wrongKind = good.clone();
        wrongKind[8] = 0;
        wrongKind[9] = (byte) PkgKind.MAP.code;
        Files.write(betaCache, wrongKind);
        check("地图产物被载具读 → KIND_MISMATCH",
                PkgCache.load(beta, srcHash).status == PkgCache.Status.KIND_MISMATCH, "");

        byte[] wrongMagic = good.clone();
        wrongMagic[1] = 'X';
        Files.write(betaCache, wrongMagic);
        check("magic 不符 → BAD_MAGIC",
                PkgCache.load(beta, srcHash).status == PkgCache.Status.BAD_MAGIC, "");

        byte[] truncated = Arrays.copyOf(good, PkgCache.HEADER_LEN + 3);
        Files.write(betaCache, truncated);
        check("长度被截断 → BAD_LEN",
                PkgCache.load(beta, srcHash).status == PkgCache.Status.BAD_LEN, "");

        ContentStore.Entry e = ContentStore.loadOne(beta);
        check("被破坏的产物能被重编修回", e.phase == ContentStore.Phase.SLOW, e.shortLine());
    }

    // ---- 9. 只读目录 → 降级 ----

    private static void testReadOnlyDegrades() throws Exception {
        System.out.println();
        System.out.println("[9] 只读包目录 → 降级（不落盘、不崩）");
        Path mc2 = Paths.get(sandbox.toString(), "mc-ro");
        Path pkgDir = mc2.resolve("coft/vehicles/ro");
        write(pkgDir.resolve("rig.txt"), "mass=10\n");
        boolean locked = pkgDir.toFile().setWritable(false, false);
        boolean stillWritable = Files.isWritable(pkgDir);

        if (!locked || stillWritable) {
            skip++;
            System.out.println("  [跳过] 当前环境无法制造只读目录（多半是 root）");
        } else {
            ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(mc2));
            check("只读包走降级路径", r.degraded == 1 && r.failed == 0,
                    "deg=" + r.degraded + " fail=" + r.failed);
            check("降级时不写产物",
                    !Files.exists(pkgDir.resolve(PkgCache.CACHE_DIR).resolve("ro" + PkgCache.EXT)), "");
            check("降级包仍产出 payload（内存里可用）", r.entries.get(0).bytes > 0, "");
        }
        pkgDir.toFile().setWritable(true, false);
    }

    // ---- 10. 重复 id ----

    private static void testDuplicateIdSkipped() throws Exception {
        System.out.println();
        System.out.println("[10] 同类型包 id 重复 → 后者跳过并告警");
        Path mc3 = Paths.get(sandbox.toString(), "mc-dup");
        write(mc3.resolve("coft/vehicles/a1/coft.pkg"), "id = same\n");
        write(mc3.resolve("coft/vehicles/a1/rig.txt"), "mass=1\n");
        write(mc3.resolve("coft/vehicles/a2/coft.pkg"), "id = same\n");
        write(mc3.resolve("coft/vehicles/a2/rig.txt"), "mass=2\n");

        List<String> warnings = new ArrayList<String>();
        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc3), warnings);
        check("只登记 1 个包", pkgs.size() == 1, "实际 " + pkgs.size());
        boolean warned = false;
        for (String w : warnings) {
            if (w.contains("重复")) {
                warned = true;
            }
        }
        check("重复 id 有告警", warned, warnings.toString());
    }

    // ---- 11. 坏包隔离 ----

    private static void testBadPackageIsolated() throws Exception {
        System.out.println();
        System.out.println("[11] 单包编译失败不拖垮其他包");
        Path mc4 = Paths.get(sandbox.toString(), "mc-fail");
        Path badDir = mc4.resolve("coft/vehicles/bad");
        write(badDir.resolve("rig.txt"), "mass=1\n");
        write(mc4.resolve("coft/vehicles/ok/rig.txt"), "mass=2\n");

        List<Package> pkgs = ContentStore.scan(ContentStore.coftRoot(mc4));
        Package bad = pkg(pkgs, PkgKind.VEHICLE, "bad");
        Files.delete(bad.sources.get(0));

        ContentStore.Entry e = ContentStore.loadOne(bad);
        check("源文件消失 → 该包 FAILED", e.phase == ContentStore.Phase.FAILED, e.shortLine());

        ContentStore.Report r = ContentStore.load(ContentStore.coftRoot(mc4));
        check("其余包照常加载", r.failed == 1 && r.slow == 1,
                "fail=" + r.failed + " slow=" + r.slow);
    }

    // ---- 12. 空目录 ----

    private static void testMissingRootIsHarmless() {
        System.out.println();
        System.out.println("[12] coft 根目录不存在 → 空清单，不崩");
        ContentStore.Report r = ContentStore.load(Paths.get(sandbox.toString(), "no-such-mc/coft"));
        check("返回 0 包且无失败", r.total() == 0 && r.failed == 0, r.summary());
    }

    // ---- 沙箱布局 ----

    private static Path layout() throws IOException {
        Path mc = Paths.get(sandbox.toString(), "mc");
        Path coft = ContentStore.coftRoot(mc);
        Files.createDirectories(coft);

        write(coft.resolve("vehicles/alpha/coft.pkg"),
                "# M4A3 示例包\nid = m4a3\nname = M4A3 Sherman\nbody = body.txt\nrig = rig.txt\n"
                        + "unknown_field = 忽略我\n");
        write(coft.resolve("vehicles/alpha/body.txt"), "slot=0\nverts=1234\n");
        write(coft.resolve("vehicles/alpha/rig.txt"), "mass=30\narmor=51\n");

        write(coft.resolve("vehicles/beta/body.dat"), "verts=99\n");
        write(coft.resolve("vehicles/beta/rig.dat"), "mass=20\n");

        write(coft.resolve("vehicles/gamma/coft.pkg"), "id = gamma\nbody = ../evil.txt\n");
        write(coft.resolve("vehicles/gamma/rig.txt"), "mass=5\n");

        write(coft.resolve("maps/delta/coft.pkg"), "id = normandy\nkind = map\nname = 诺曼底\nbody = height.txt\n");
        write(coft.resolve("maps/delta/height.txt"), "0 1 2 3\n");
        return mc;
    }

    // ---- 工具 ----

    private static Package pkg(List<Package> pkgs, PkgKind kind, String id) {
        for (Package p : pkgs) {
            if (p.kind == kind && p.id.equals(id)) {
                return p;
            }
        }
        return null;
    }

    private static List<Path> cacheFiles(Path mc) {
        final List<Path> out = new ArrayList<Path>();
        try (Stream<Path> walk = Files.walk(ContentStore.coftRoot(mc))) {
            walk.filter(p -> p.getFileName().toString().endsWith(PkgCache.EXT)).forEach(out::add);
        } catch (IOException e) {
            // 忽略
        }
        out.sort(Comparator.comparing(Path::toString));
        return out;
    }

    private static boolean allCacheBiggerThanHeader() {
        for (Path f : cacheFiles(Paths.get(sandbox.toString(), "mc"))) {
            try {
                if (Files.size(f) <= PkgCache.HEADER_LEN) {
                    return false;
                }
            } catch (IOException e) {
                return false;
            }
        }
        return true;
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteRecursive(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    p.toFile().setWritable(true, false);
                    Files.deleteIfExists(p);
                } catch (IOException ignore) {
                    // 尽力而为
                }
            });
        } catch (IOException ignore) {
            // 尽力而为
        }
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [通过] " + name);
        } else {
            fail++;
            failures.add(name + (detail == null || detail.isEmpty() ? "" : "（" + detail + "）"));
            System.out.println("  [失败] " + name + (detail == null || detail.isEmpty() ? "" : "  " + detail));
        }
    }
}
