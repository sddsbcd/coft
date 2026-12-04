package coft.sim;

/**
 * 世界高度场——**单一真源**。
 *
 * 为什么它住在 sim、而不是渲染层：物理踩的山和渲染画的山必须是同一座山。
 * 只要公式在两边各存一份，"看起来都对"的两座山迟早会悄悄漂开，而症状是
 * 玩家先发现的（"车悬在坡上方"）。所以公式归位到 sim，渲染侧
 * {@code TerrainTile.height} 退化成一层薄委托。
 *
 * 纪律：纯函数、无状态、无 GL/时钟/随机/文件——与本层同一套规矩，因此物理线程
 * 与渲染线程各调各的，天然线程安全，不需要投喂、不需要加锁。
 *
 * 注：本类自 {@code coft.engine.terrain.TerrainTile} **逐字搬迁**，数值一字符未改；
 * 验收标准为搬迁前后 512 点采样 raw bits 摘要逐位一致。
 */
public final class HeightField {

    private HeightField() {
    }

    private static float hash2(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >> 13)) * 1274126177;
        h = h ^ (h >> 16);
        return (h & 0x7FFFFFFF) % 100003 / 100003f;
    }

    private static float valueNoise(float x, float z) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        float fx = x - xi;
        float fz = z - zi;
        float u = fx * fx * (3f - 2f * fx);
        float v = fz * fz * (3f - 2f * fz);
        float a = hash2(xi, zi);
        float b = hash2(xi + 1, zi);
        float c = hash2(xi, zi + 1);
        float d = hash2(xi + 1, zi + 1);
        float top = a + (b - a) * u;
        float bot = c + (d - c) * u;
        return top + (bot - top) * v;
    }

    /** 世界坐标 → 高度。纯函数。 */
    public static float height(float wx, float wz) {
        float h = 0f;
        h += 7.0f * (valueNoise(wx * 0.0100f, wz * 0.0100f) - 0.5f);
        h += 2.2f * (valueNoise(wx * 0.0350f, wz * 0.0350f) - 0.5f);
        h += 0.6f * (valueNoise(wx * 0.1400f, wz * 0.1400f) - 0.5f);
        return h;
    }
}
