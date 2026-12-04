package coft.engine.scene;

/**
 * 相机。M1 阶段只有一个透视投影，不做正交、不做立体。
 *
 * 决定（不回头）：右手坐标系，yaw=0 面向 -Z，pitch 正为抬头。
 * 矩阵一律列主序 float[16]，与 OpenGL 传入约定一致，省一次转置。
 */
public final class Camera {

    public float x;
    public float y;
    public float z;
    public float yawDeg;
    public float pitchDeg;
    public float fovDeg = 70f;
    public float near = 0.1f;
    public float far = 200f;
    public float aspect = 16f / 9f;

    private final float[] view = new float[16];
    private final float[] proj = new float[16];
    private final float[] viewProj = new float[16];

    public Camera() { }

    public Camera(float x, float y, float z, float yawDeg, float pitchDeg) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.yawDeg = yawDeg;
        this.pitchDeg = pitchDeg;
    }

    public void forward(float[] out3) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cp = Math.cos(pitch);
        out3[0] = (float) (-Math.sin(yaw) * cp);
        out3[1] = (float) Math.sin(pitch);
        out3[2] = (float) (-Math.cos(yaw) * cp);
    }

    private void buildView() {
        float[] f = new float[3];
        forward(f);
        // 世界 up = +Y；相机几乎垂直时退化，M1 允许，用备用轴
        float[] up = { 0f, 1f, 0f };
        float[] s = normalize(cross(f, up));
        if (s == null) {
            s = normalize(cross(f, new float[] { 0f, 0f, 1f }));
        }
        float[] u = cross(s, f);

        view[0] = s[0];           view[4] = s[1];           view[8] = s[2];            view[12] = -dot(s, x, y, z);
        view[1] = u[0];           view[5] = u[1];           view[9] = u[2];            view[13] = -dot(u, x, y, z);
        view[2] = -f[0];          view[6] = -f[1];          view[10] = -f[2];          view[14] = dot(f, x, y, z);
        view[3] = 0f;             view[7] = 0f;             view[11] = 0f;             view[15] = 1f;
    }

    private void buildProj() {
        float f = (float) (1.0 / Math.tan(Math.toRadians(fovDeg) * 0.5));
        for (int i = 0; i < 16; i++) {
            proj[i] = 0f;
        }
        proj[0] = f / aspect;
        proj[5] = f;
        proj[10] = (far + near) / (near - far);
        proj[11] = -1f;
        proj[14] = 2f * far * near / (near - far);
    }

    /** 返回内部复用数组：列主序 viewProj。用完即取值，别存引用。 */
    public float[] viewProj() {
        buildView();
        buildProj();
        mul(proj, view, viewProj);
        return viewProj;
    }

    public Frustum frustum() {
        return Frustum.fromViewProj(viewProj());
    }

    private static void mul(float[] a, float[] b, float[] out) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                float s = 0f;
                for (int k = 0; k < 4; k++) {
                    s += a[k * 4 + r] * b[c * 4 + k];
                }
                out[c * 4 + r] = s;
            }
        }
    }

    private static float[] normalize(float[] v) {
        if (v == null) {
            return null;
        }
        float len = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (len < 1e-6f) {
            return null;
        }
        return new float[] { v[0] / len, v[1] / len, v[2] / len };
    }

    private static float[] cross(float[] a, float[] b) {
        return new float[] {
                a[1] * b[2] - a[2] * b[1],
                a[2] * b[0] - a[0] * b[2],
                a[0] * b[1] - a[1] * b[0]
        };
    }

    private static float dot(float[] v, float x, float y, float z) {
        return v[0] * x + v[1] * y + v[2] * z;
    }
}
