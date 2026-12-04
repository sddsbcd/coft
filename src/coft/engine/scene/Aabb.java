package coft.engine.scene;

/**
 * 轴对齐包围盒（中心 + 半长）。全程 float，不做 double。
 * 视锥剔除和 LOD 选档都靠它，所以它是热路径上的第一个性能点。
 */
public final class Aabb {

    public final float cx;
    public final float cy;
    public final float cz;
    public final float hx;
    public final float hy;
    public final float hz;

    public Aabb(float cx, float cy, float cz, float hx, float hy, float hz) {
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.hx = hx;
        this.hy = hy;
        this.hz = hz;
    }

    public static Aabb of(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return new Aabb((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f,
                (maxX - minX) * 0.5f, (maxY - minY) * 0.5f, (maxZ - minZ) * 0.5f);
    }

    public float minX() { return cx - hx; }
    public float minY() { return cy - hy; }
    public float minZ() { return cz - hz; }
    public float maxX() { return cx + hx; }
    public float maxY() { return cy + hy; }
    public float maxZ() { return cz + hz; }

    /** 水平距离（地形 LOD 只关心水平距离，高度差不参与选档）。 */
    public float horizontalDistanceTo(float px, float pz) {
        float dx = Math.max(Math.abs(px - cx) - hx, 0f);
        float dz = Math.max(Math.abs(pz - cz) - hz, 0f);
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    public float maxRadius() {
        return (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "AABB[c=(%.1f,%.1f,%.1f) h=(%.1f,%.1f,%.1f)]",
                cx, cy, cz, hx, hy, hz);
    }
}
