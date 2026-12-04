package coft.engine.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import coft.engine.batch.DrawList;
import coft.engine.batch.MeshBuilder;
import coft.engine.gl.VertexFormat;
import coft.engine.scene.Aabb;
import coft.engine.scene.Camera;
import coft.engine.scene.Frustum;

/**
 * 地形网格：一块一块地筛、分档、装包、记账。
 *
 * 一帧的账要算清三件事：
 *   1. 剔除 —— 视锥外的瓦片连顶点都不生成；
 *   2. LOD  —— 远处用低密度网格，省的是顶点搬运，不是提交；
 *   3. 装包 —— 同档的瓦片塞进同一块 VBO，一块一次提交。
 *
 * 块大小按 MAX_VERTS_PER_SLOT 硬切：不是 GPU 限制，是我们自己定的 VBO 上限，
 * 切块换来的是"一次 draw 的顶点数有界"，代价只是提交数按块数线性增长。
 */
public final class TerrainGrid {

    /** 视野半径（瓦片数）。R=3 → 7×7=49 块，每块 64m，覆盖 448m。 */
    public static final int RADIUS = 3;
    public static final int SLOT_TERRAIN = 0;

    /** 留点余量，别贴着顶点上限切块。 */
    private static final int BLOCK_HEADROOM = 256;

    public int segNear = 16;
    public int segMid = 8;
    public int segFar = 4;
    public float distNear = 80f;
    public float distMid = 160f;
    public float uvScale = 0.25f;

    private final TerrainTile[][] grid;

    public TerrainGrid() {
        int n = RADIUS * 2 + 1;
        grid = new TerrainTile[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                grid[i][j] = new TerrainTile(i - RADIUS, j - RADIUS);
            }
        }
    }

    public int tileCount() {
        return grid.length * grid.length;
    }

    public int segOf(int lod) {
        switch (lod) {
            case 0: return segNear;
            case 1: return segMid;
            default: return segFar;
        }
    }

    public static final class Frame {

        public int tilesTotal;
        public int tilesVisible;
        public int tilesCulled;
        public final int[] lodTiles = new int[3];
        public int blocks;
        public int verts;
        public int tris;
        public int degenerate;
        public DrawList.Stats stats;
        /** 本帧实际留下的瓦片（自检和对拍用，正式路径不读）。 */
        public final List<TerrainTile> visible = new ArrayList<TerrainTile>();
        public final List<TerrainTile> culled = new ArrayList<TerrainTile>();

        public String perLod() {
            return String.format(Locale.US, "瓦片 LOD0/1/2 = %d/%d/%d", lodTiles[0], lodTiles[1], lodTiles[2]);
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "地形帧 总=%d 可见=%d 剔除=%d (%s) 块=%d verts=%d tris=%d 退化=%d | %s",
                    tilesTotal, tilesVisible, tilesCulled, perLod(), blocks, verts, tris, degenerate, stats);
        }
    }

    /** 构一帧地形，写进 out（会先 clear）。 */
    public Frame buildFrame(Camera cam, DrawList out) {
        out.clear();
        Frustum fr = cam.frustum();
        Frame f = new Frame();

        List<List<TerrainTile>> buckets = new ArrayList<List<TerrainTile>>(3);
        buckets.add(new ArrayList<TerrainTile>());
        buckets.add(new ArrayList<TerrainTile>());
        buckets.add(new ArrayList<TerrainTile>());

        for (TerrainTile[] row : grid) {
            for (TerrainTile t : row) {
                f.tilesTotal++;
                Aabb b = t.aabb();
                float d = b.horizontalDistanceTo(cam.x, cam.z);
                // 不给"水平距离 > far"开早退口子：相机有俯角 θ 时，水平距 200 的点视深度只有
                // 200·cosθ，仍在远平面内——M1 自检抓到过这一刀误杀远处可视块。剔除一律交给视锥平面。
                if (!fr.testAabb(b)) {
                    f.tilesCulled++;
                    f.culled.add(t);
                    continue;
                }
                int lod = d < distNear ? 0 : (d < distMid ? 1 : 2);
                buckets.get(lod).add(t);
                f.tilesVisible++;
                f.lodTiles[lod]++;
                f.visible.add(t);
            }
        }

        int first = 0;
        for (int lod = 0; lod < 3; lod++) {
            int seg = segOf(lod);
            int perTile = TerrainTile.vertsFor(seg);
            int perBlock = Math.max(1, (MeshBuilder.MAX_VERTS_PER_SLOT - BLOCK_HEADROOM) / perTile);
            List<TerrainTile> list = buckets.get(lod);
            for (int i = 0; i < list.size(); i += perBlock) {
                int end = Math.min(list.size(), i + perBlock);
                MeshBuilder mb = new MeshBuilder(VertexFormat.V24);
                mb.slot(SLOT_TERRAIN, "terrain_lod" + lod);
                int verts = 0;
                for (int k = i; k < end; k++) {
                    verts += list.get(k).writeInto(mb, SLOT_TERRAIN, seg, uvScale);
                }
                MeshBuilder.Result r = mb.finish();
                out.add(new DrawList.SortKey(SLOT_TERRAIN, 0, lod, f.blocks), first, verts);
                first += verts;
                f.blocks++;
                f.verts += r.verts;
                f.tris += r.tris;
                f.degenerate += r.degenerate;
            }
        }

        f.stats = out.build();
        return f;
    }
}
