package coft.sim;

/**
 * 全局地面注入点：正式运行由地图包设置，缺包时才回退测试地形。
 *
 * 物理、人物、导航都只读这里，不再直接抓 {@link TerrainGround#INSTANCE}。
 * 这样地图包才是唯一地形源；测试地图只是没有地图包时的兜底。
 */
public final class Ground {
    private static volatile GroundHeight source = TerrainGround.INSTANCE;

    private Ground() {}

    public static GroundHeight source() {
        return source;
    }

    /** 注入地图包地面；null 重置为默认测试地形。 */
    public static void set(GroundHeight g) {
        source = g == null ? TerrainGround.INSTANCE : g;
    }

    public static float heightAt(float x, float z) {
        return source.heightAt(x, z);
    }
}
