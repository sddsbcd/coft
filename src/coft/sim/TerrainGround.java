package coft.sim;

/**
 * 地形 → 物理的接地高度源：把 {@link HeightField} 接到 {@link GroundHeight} 上。
 *
 * 刻意薄到没有内容：不加缓存、不平滑、不采样、不插值——物理与渲染调用的是同一个
 * 函数，所以"车悬在坡上方"这类不一致从根上不存在，而不是靠调参掩盖。
 * 将来若要做物理侧降采样，也必须从这里开一个显式的近似层，而不是偷偷改公式。
 */
public final class TerrainGround implements GroundHeight {

    public static final TerrainGround INSTANCE = new TerrainGround();

    private TerrainGround() {
    }

    @Override
    public float heightAt(float x, float z) {
        return HeightField.height(x, z);
    }
}
