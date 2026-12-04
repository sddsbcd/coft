package coft.engine.terrain;

import coft.engine.batch.MeshBuilder;
import coft.engine.scene.Aabb;
import coft.sim.Ground;

/**
 * 地形瓦片：一块正方形高度场，顶点直接烘到世界坐标。
 *
 * 决定（不回头）：
 * 1. 顶点写世界坐标，不做 per-tile 变换矩阵 —— 提交税比 CPU 顶点变换贵得多，
 *    宁可 CPU 多搬一份顶点，也别让每块地各带一次 uniform 切换。
 * 2. LOD 只改网格密度（段数），不改地形高度函数 —— 同一位置任何 LOD 都算出同一个高度，
 *    这样接缝处至少不会出现"高度跳变"，M2 再补 stitching。
 * 3. 高度场是纯函数 + 确定性 hash，没有随机源，所以任何一次构建都完全可复现。
 */
public final class TerrainTile {

    public static final float SIZE = 64f;

    public final int tx;
    public final int tz;
    public final float originX;
    public final float originZ;
    public final float sampleMinH;
    public final float sampleMaxH;

    public TerrainTile(int tx, int tz) {
        this.tx = tx;
        this.tz = tz;
        this.originX = tx * SIZE;
        this.originZ = tz * SIZE;
        float mn = Float.MAX_VALUE;
        float mx = -Float.MAX_VALUE;
        for (int i = 0; i <= 4; i++) {
            for (int j = 0; j <= 4; j++) {
                float h = height(originX + SIZE * i / 4f, originZ + SIZE * j / 4f);
                if (h < mn) {
                    mn = h;
                }
                if (h > mx) {
                    mx = h;
                }
            }
        }
        this.sampleMinH = mn - 1.5f;
        this.sampleMaxH = mx + 1.5f;
    }

    public Aabb aabb() {
        return Aabb.of(originX, sampleMinH, originZ, originX + SIZE, sampleMaxH, originZ + SIZE);
    }

    public static int vertsFor(int segments) {
        return segments * segments * 6;
    }

    // ---- 高度场 ----
    // 高度公式已归位到 coft.sim.HeightField（单一真源：物理与渲染踩同一座山）。
    // 这里只留签名与委托，数值一字未改，故所有既有调用方（顶点烘焙、AABB 采样）行为不变。

    /** 世界坐标 → 高度。纯函数。 */
    public static float height(float wx, float wz) {
        return Ground.heightAt(wx, wz);
    }

    /** 地形底色：低处偏草、高处偏岩。 */
    private static int groundColor(float h) {
        float t = Math.max(0f, Math.min(1f, (h + 3f) / 6f));
        int r = (int) (108 + 40 * t);
        int g = (int) (126 + 20 * t);
        int b = (int) (86 + 52 * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * 把本瓦片按给定段数写进槽里，返回写入的顶点数。
     * 光照用面法线的 Y 分量，坡度越陡越暗 —— 一个乘法换掉一次光照 pass。
     */
    public int writeInto(MeshBuilder mb, int slot, int segments, float uvScale) {
        if (segments < 1) {
            throw new IllegalArgumentException("segments 至少 1，收到 " + segments);
        }
        float step = SIZE / segments;
        int written = 0;
        for (int ix = 0; ix < segments; ix++) {
            float x0 = originX + ix * step;
            float x1 = x0 + step;
            for (int iz = 0; iz < segments; iz++) {
                float z0 = originZ + iz * step;
                float z1 = z0 + step;
                float h00 = height(x0, z0);
                float h10 = height(x1, z0);
                float h01 = height(x0, z1);
                float h11 = height(x1, z1);

                float e1x = x1 - x0;
                float e1y = h10 - h00;
                float e1z = 0f;
                float e2x = 0f;
                float e2y = h01 - h00;
                float e2z = z1 - z0;
                float nx = e1y * e2z - e1z * e2y;
                float ny = e1z * e2x - e1x * e2z;
                float nz = e1x * e2y - e1y * e2x;
                float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                float lit = len < 1e-6f ? 0.8f : (0.55f + 0.45f * Math.abs(ny / len));

                float hMid = (h00 + h10 + h01 + h11) * 0.25f;
                int argb = groundColor(hMid);

                mb.quadLit(slot,
                        x0, h00, z0,
                        x1, h10, z0,
                        x1, h11, z1,
                        x0, h01, z1, uvScale, argb, lit);
                written += 6;
            }
        }
        return written;
    }

    @Override
    public String toString() {
        return "Tile(" + tx + "," + tz + ") 高[" + String.format(java.util.Locale.US, "%.1f,%.1f", sampleMinH, sampleMaxH) + "]";
    }
}
