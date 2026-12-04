package coft.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import coft.engine.batch.DrawList;
import coft.engine.scene.Aabb;
import coft.engine.scene.Camera;
import coft.engine.scene.Frustum;
import coft.engine.terrain.TerrainGrid;
import coft.engine.terrain.TerrainTile;
import coft.host.Cfg;

/**
 * M1 自检：地形、视锥剔除、LOD、合批记账。
 *
 * 立场：宁可把好看的结论戳破，也不让它进真机。
 * 每个结论都配一条反向验证——剔除的必须在视锥外、可见的不能被误杀。
 */
public final class M1SelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    public static void main(String[] args) {
        System.out.println("=== COFT M1 自检：地形 / 剔除 / LOD / 合批 ===");
        System.out.println("版本 " + Cfg.VERSION + "  硬预算 submits<=" + Cfg.SUBMIT_BUDGET
                + "  拉伸目标<=" + Cfg.SUBMIT_STRETCH);

        testCameraAndFrustum();
        testTerrainFrame();
        testCullIsConservative();
        testLodDistribution();
        testBatchAccounting();
        testTerrainPlusVehicles();
        testFrameCpuCost();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M1 自检全部通过。");
    }

    // ---- 1. 相机与视锥 ----

    private static void testCameraAndFrustum() {
        System.out.println();
        System.out.println("[1] 相机矩阵与视锥平面");
        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        float[] vp = cam.viewProj();

        float[] ahead = project(vp, 0f, 40f, -60f);
        float[] behind = project(vp, 0f, 40f, 60f);
        check("相机前方的点 w>0", ahead[3] > 0f, "w=" + fmt(ahead[3]));
        check("相机后方的点 w<0", behind[3] < 0f, "w=" + fmt(behind[3]));

        Frustum fr = cam.frustum();
        check("视线正前方 60m 的盒子可见", fr.testAabb(Aabb.of(-1f, 39f, -61f, 1f, 41f, -59f)), "");
        check("相机正后方 60m 的盒子被剔除", !fr.testAabb(Aabb.of(-1f, 39f, 59f, 1f, 41f, 61f)), "");
        check("远平面之外的盒子被剔除", !fr.testAabb(Aabb.of(-1f, 39f, -260f, 1f, 41f, -240f)), "far=200");

        float worst = 0f;
        for (int p = 0; p < 6; p++) {
            int o = p * 4;
            float len = (float) Math.sqrt(fr.planes[o] * fr.planes[o] + fr.planes[o + 1] * fr.planes[o + 1]
                    + fr.planes[o + 2] * fr.planes[o + 2]);
            worst = Math.max(worst, Math.abs(len - 1f));
        }
        check("6 个平面均已归一化", worst < 1e-4f, "最大偏差=" + fmt(worst));
    }

    // ---- 2. 地形一帧 ----

    private static void testTerrainFrame() {
        System.out.println();
        System.out.println("[2] 地形一帧的账");
        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        TerrainGrid grid = new TerrainGrid();
        DrawList dl = new DrawList();
        TerrainGrid.Frame f = grid.buildFrame(cam, dl);

        System.out.println("  " + f);
        System.out.println("  " + f.stats);

        check("瓦片总数 49", f.tilesTotal == 49, "实际 " + f.tilesTotal);
        check("存在被剔除的瓦片", f.tilesCulled > 0, "剔除 " + f.tilesCulled + " 块");
        check("存在可见瓦片", f.tilesVisible > 0, "可见 " + f.tilesVisible + " 块");
        check("可见 + 剔除 = 总数", f.tilesVisible + f.tilesCulled == f.tilesTotal, "");
        check("地形无退化三角形", f.degenerate == 0, "退化 " + f.degenerate);
        check("地形帧在硬预算内", f.stats.withinBudget(), f.stats.submits + "/" + Cfg.SUBMIT_BUDGET);
        check("地形帧在拉伸目标内", f.stats.withinStretch(), f.stats.submits + "/" + Cfg.SUBMIT_STRETCH);
        check("可见清单与计数一致", f.visible.size() == f.tilesVisible && f.culled.size() == f.tilesCulled,
                f.visible.size() + "/" + f.culled.size());
    }

    // ---- 3. 剔除保守性 ----

    private static void testCullIsConservative() {
        System.out.println();
        System.out.println("[3] 剔除保守性：视锥内的东西一个都不许被剔掉");
        Camera cam = new Camera(0f, 40f, 0f, 25f, -12f);
        cam.far = 200f;
        float[] vp = cam.viewProj();
        Frustum fr = cam.frustum();

        long seed = 20260912L;
        int inside = 0;
        int falseNegative = 0;
        int mismatch = 0;
        for (int i = 0; i < 20000; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float x = ((seed >>> 11) % 100000) / 100000f * 400f - 200f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float z = ((seed >>> 11) % 100000) / 100000f * 400f - 200f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float y = ((seed >>> 11) % 100000) / 100000f * 40f - 5f;

            // 内点用平面距离判定，每个平面留 0.5m 余量。
            // 这里不能用 NDC 的 |nz|<0.98 当窗口：近 0.1 / 远 200 时 nz 极度非线性，
            // 深度 10m 开外 nz 就 > 0.98，那样筛出来的是"离相机很近"而不是"在视锥内"（曾只采到 1 个点）。
            boolean insideSolid = true;
            for (int p = 0; p < 6; p++) {
                if (fr.signedDistance(p, x, y, z) < 0.5f) {
                    insideSolid = false;
                    break;
                }
            }
            if (!insideSolid) {
                continue;
            }
            inside++;

            // 交叉核对：同一个点用投影矩阵算 clip，必须确实落在裁剪体内——两套实现不许打架
            float[] c = project(vp, x, y, z);
            if (!(c[3] > 0f && Math.abs(c[0]) < c[3] && Math.abs(c[1]) < c[3] && c[2] < c[3] && c[2] > -c[3])) {
                mismatch++;
            }

            Aabb tiny = Aabb.of(x - 0.05f, y - 0.05f, z - 0.05f, x + 0.05f, y + 0.05f, z + 0.05f);
            if (!fr.testAabb(tiny)) {
                falseNegative++;
            }
        }
        check("采样到足够多的视锥内点", inside > 500, "内点 " + inside);
        check("平面判定与投影判定一致", mismatch == 0, "不一致 " + mismatch);
        check("假阴性为 0，不丢可见物体", falseNegative == 0, "假阴性 " + falseNegative);
    }

    // ---- 4. LOD 分档 ----

    private static void testLodDistribution() {
        System.out.println();
        System.out.println("[4] LOD 分档");
        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        TerrainGrid grid = new TerrainGrid();
        DrawList dl = new DrawList();
        TerrainGrid.Frame f = grid.buildFrame(cam, dl);

        System.out.println("  " + f.perLod());
        System.out.println("  段数 近/中/远 = " + grid.segNear + "/" + grid.segMid + "/" + grid.segFar);

        check("近档有瓦片", f.lodTiles[0] > 0, "" + f.lodTiles[0]);
        check("单块近档顶点数 > 单块远档",
                TerrainTile.vertsFor(grid.segNear) > TerrainTile.vertsFor(grid.segFar),
                TerrainTile.vertsFor(grid.segNear) + " > " + TerrainTile.vertsFor(grid.segFar));

        // 交叉验证：拿可见清单重算一遍档位分布，跟 buildFrame 记的账对
        int[] recomputed = new int[3];
        for (TerrainTile t : f.visible) {
            float d = t.aabb().horizontalDistanceTo(cam.x, cam.z);
            int lod = d < grid.distNear ? 0 : (d < grid.distMid ? 1 : 2);
            recomputed[lod]++;
        }
        check("档位分布与记录一致",
                recomputed[0] == f.lodTiles[0] && recomputed[1] == f.lodTiles[1] && recomputed[2] == f.lodTiles[2],
                recomputed[0] + "/" + recomputed[1] + "/" + recomputed[2]
                        + " vs " + f.lodTiles[0] + "/" + f.lodTiles[1] + "/" + f.lodTiles[2]);

        // 剔除的瓦片必须真的在视锥外（同源复核，防手滑把可见的剔了）
        Frustum fr = cam.frustum();
        int badCull = 0;
        for (TerrainTile t : f.culled) {
            if (fr.testAabb(t.aabb())) {
                badCull++;
            }
        }
        check("被剔除的瓦片确实在视锥外", badCull == 0, "误剔 " + badCull);
    }

    // ---- 5. 合批语义 ----

    private static void testBatchAccounting() {
        System.out.println();
        System.out.println("[5] 合批语义：块维度不许省");

        DrawList a = new DrawList();
        a.add(new DrawList.SortKey(0, 0, 0, 0), 0, 300);
        a.add(new DrawList.SortKey(0, 0, 0, 0), 300, 300);
        check("同块同槽同格式 → 1 次提交", a.build().submits == 1, "submits=" + a.build().submits);

        DrawList b = new DrawList();
        b.add(new DrawList.SortKey(0, 0, 0, 0), 0, 300);
        b.add(new DrawList.SortKey(0, 0, 0, 1), 0, 300);
        check("同槽不同块 → 2 次提交", b.build().submits == 2, "submits=" + b.build().submits);

        DrawList c = new DrawList();
        c.add(new DrawList.SortKey(0, 0, 0, 0), 0, 300);
        c.add(new DrawList.SortKey(0, 0, 1, 0), 0, 300);
        check("同块不同剔除桶 → 2 次提交", c.build().submits == 2, "submits=" + c.build().submits);

        DrawList d = new DrawList();
        d.add(new DrawList.SortKey(0, 0, 0, 0), 0, 300);
        d.add(new DrawList.SortKey(0, 0, 1, 0), 0, 300);
        d.add(new DrawList.SortKey(0, 0, 0, 0), 300, 300);
        d.add(new DrawList.SortKey(0, 0, 1, 0), 0, 300);
        check("乱序加入后仍正确合并", d.build().submits == 2, "submits=" + d.build().submits);

        DrawList e = new DrawList();
        e.add(new DrawList.SortKey(0, 0, 0, 0), 0, 300);
        e.add(new DrawList.SortKey(1, 0, 0, 0), 0, 300);
        check("不同槽 → 2 次提交", e.build().submits == 2, "submits=" + e.build().submits);
    }

    // ---- 6. 地形 + 载具 ----

    private static void testTerrainPlusVehicles() {
        System.out.println();
        System.out.println("[6] 地形 + 20 台载具");
        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        TerrainGrid grid = new TerrainGrid();
        DrawList dl = new DrawList();
        TerrainGrid.Frame f = grid.buildFrame(cam, dl);
        int terrainSubmits = f.stats.submits;

        // 每台车 8 个材质槽，各自独立 VBO（块互不相同）
        int carVerts = 2136;
        int first = 1_000_000;
        for (int car = 0; car < 20; car++) {
            for (int slot = 0; slot < 8; slot++) {
                dl.add(new DrawList.SortKey(1 + slot, 0, 0, 1000 + car), first, carVerts / 8);
                first += carVerts / 8;
            }
        }
        DrawList.Stats mixed = dl.build();
        System.out.println("  独立 VBO/车：" + mixed + "（地形 " + terrainSubmits + " + 载具 160）");
        check("20 台载具按 8 槽计 160 次提交", mixed.submits - terrainSubmits == 160,
                "实际 " + (mixed.submits - terrainSubmits));

        // 对照：全都塞进同一块 VBO，槽数就是提交数
        DrawList merged = new DrawList();
        merged.clear();
        int f2 = 0;
        for (int car = 0; car < 20; car++) {
            for (int slot = 0; slot < 8; slot++) {
                merged.add(new DrawList.SortKey(slot, 0, 0, 0), f2, carVerts / 8);
                f2 += carVerts / 8;
            }
        }
        DrawList.Stats m = merged.build();
        System.out.println("  共用一块 VBO：" + m + "（20 台车压到 8 次提交）");
        check("共用块后提交数 = 槽数 8", m.submits == 8, "submits=" + m.submits);
    }

    // ---- 7. 构帧 CPU 成本 ----

    private static void testFrameCpuCost() {
        System.out.println();
        System.out.println("[7] 构帧 CPU 成本（60 帧，前 10 帧预热）");
        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        TerrainGrid grid = new TerrainGrid();
        DrawList dl = new DrawList();

        for (int i = 0; i < 10; i++) {
            grid.buildFrame(cam, dl);
        }
        long[] ns = new long[60];
        for (int i = 0; i < 60; i++) {
            long t0 = System.nanoTime();
            grid.buildFrame(cam, dl);
            ns[i] = System.nanoTime() - t0;
        }
        long[] sorted = ns.clone();
        Arrays.sort(sorted);
        long p50 = sorted[30];
        long p99 = sorted[59];
        double avg = 0;
        for (long v : ns) {
            avg += v;
        }
        avg /= ns.length;
        System.out.println(String.format(Locale.US,
                "  均值 %.2fms  p50 %.2fms  p99 %.2fms  （60 帧预算 16.67ms/帧）",
                avg / 1e6, p50 / 1e6, p99 / 1e6));
        check("构帧 p50 < 8ms", p50 < 8_000_000L, String.format(Locale.US, "p50=%.2fms", p50 / 1e6));
    }

    // ---- 工具 ----

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [OK] " + name + (detail.isEmpty() ? "" : "  (" + detail + ")"));
        } else {
            fail++;
            failures.add(name + "  " + detail);
            System.out.println("  [FAIL] " + name + "  " + detail);
        }
    }

    private static float[] project(float[] m, float x, float y, float z) {
        float[] o = new float[4];
        for (int r = 0; r < 4; r++) {
            o[r] = m[0 * 4 + r] * x + m[1 * 4 + r] * y + m[2 * 4 + r] * z + m[3 * 4 + r];
        }
        return o;
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.4f", v);
    }
}
