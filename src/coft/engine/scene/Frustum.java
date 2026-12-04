package coft.engine.scene;

/**
 * 视锥体：从 viewProj 矩阵按 Gribb-Hartmann 提 6 个平面，全部归一化。
 * 判定用 p-vertex 法（AABB 完全在外才剔除），比逐顶点便宜且保守正确。
 *
 * 注意：Mali 自己也有硬件剔除，这里做的是"别把它提交上去"，省的是提交税不是 GPU 算力。
 */
public final class Frustum {

    /** 6 个平面，每个 4 分量 (a,b,c,d)，已归一化。顺序：L R B T N F */
    public final float[] planes = new float[24];

    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int BOTTOM = 2;
    public static final int TOP = 3;
    public static final int NEAR = 4;
    public static final int FAR = 5;

    /** 列主序矩阵下标：元素 (row r, col c) 在 m[c*4+r]。 */
    public static Frustum fromViewProj(float[] m) {
        Frustum f = new Frustum();
        float[] r0 = { m[0], m[4], m[8], m[12] };
        float[] r1 = { m[1], m[5], m[9], m[13] };
        float[] r2 = { m[2], m[6], m[10], m[14] };
        float[] r3 = { m[3], m[7], m[11], m[15] };
        set(f, LEFT, add(r3, r0));
        set(f, RIGHT, sub(r3, r0));
        set(f, BOTTOM, add(r3, r1));
        set(f, TOP, sub(r3, r1));
        set(f, NEAR, add(r3, r2));
        set(f, FAR, sub(r3, r2));
        return f;
    }

    private static void set(Frustum f, int idx, float[] p) {
        float len = (float) Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
        if (len < 1e-9f) {
            len = 1e-9f;
        }
        for (int i = 0; i < 4; i++) {
            f.planes[idx * 4 + i] = p[i] / len;
        }
    }

    private static float[] add(float[] a, float[] b) {
        return new float[] { a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3] };
    }

    private static float[] sub(float[] a, float[] b) {
        return new float[] { a[0] - b[0], a[1] - b[1], a[2] - b[2], a[3] - b[3] };
    }

    /** 与某平面有向距离（正 = 在视锥内侧）。 */
    public float signedDistance(int plane, float x, float y, float z) {
        int o = plane * 4;
        return planes[o] * x + planes[o + 1] * y + planes[o + 2] * z + planes[o + 3];
    }

    /** AABB 是否可能可见（保守，允许假阳性）。 */
    public boolean testAabb(Aabb b) {
        for (int p = 0; p < 6; p++) {
            int o = p * 4;
            float a = planes[o];
            float bb = planes[o + 1];
            float c = planes[o + 2];
            float d = planes[o + 3];
            // p-vertex：各轴取"最靠近平面正侧"的角点
            float px = a >= 0 ? b.maxX() : b.minX();
            float py = bb >= 0 ? b.maxY() : b.minY();
            float pz = c >= 0 ? b.maxZ() : b.minZ();
            if (a * px + bb * py + c * pz + d < 0f) {
                return false;
            }
        }
        return true;
    }

    public boolean testSphere(float x, float y, float z, float r) {
        for (int p = 0; p < 6; p++) {
            int o = p * 4;
            if (planes[o] * x + planes[o + 1] * y + planes[o + 2] * z + planes[o + 3] < -r) {
                return false;
            }
        }
        return true;
    }
}
