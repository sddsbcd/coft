package coft.sim;

import java.util.List;

/**
 * 履带带体的独立原型：一条底部张力链，不是整车物理。
 *
 * - 每个支撑点之间放若干节点，两端节点钉在支撑点；
 * - 节点受重力、地面碰撞、相邻节点长度约束；
 * - 约束迭代后，节点间伸长量给出张力，端点张力给出支撑反力；
 * - 不写 RigBody/Chassis/TrackDrive，接不接主物理以后再说。
 */
public final class TrackBelt {
    private static final float G = 9.81f;
    private static final float BELT_THICKNESS = 0.08f;
    private static final int ITERATIONS = 8;

    public static final class Side {
        public final boolean left;
        public final float x;
        public final float[] z;
        public final float[] y;
        public final float[] vz;
        public final float[] vy;
        public final boolean[] pinned;
        public final float restLen;
        public float maxTensionN;
        public float supportN;

        Side(boolean left, float x, int n, float restLen) {
            this.left = left;
            this.x = x;
            this.z = new float[n];
            this.y = new float[n];
            this.vz = new float[n];
            this.vy = new float[n];
            this.pinned = new boolean[n];
            this.restLen = restLen;
        }
    }

    public final SuspensionPack pack;
    public final GroundHeight ground;
    public final Side left;
    public final Side right;
    public float lastMaxTensionN;
    public float lastSupportN;

    public TrackBelt(SuspensionPack pack, GroundHeight ground, int subdivisions) {
        this.pack = pack;
        this.ground = ground;
        this.left = build(pack.side(true), true, subdivisions);
        this.right = build(pack.side(false), false, subdivisions);
    }

    private Side build(List<SuspensionPack.Point> pts, boolean left, int subdivisions) {
        if (pts.size() < 2) throw new IllegalArgumentException("每侧至少 2 个支撑点");
        int sub = Math.max(1, subdivisions);
        int spans = pts.size() - 1;
        int n = spans * sub + 1;
        float x = pts.get(0).side;
        float rest = 0f;
        for (int i = 0; i < spans; i++) rest += Math.abs(pts.get(i + 1).fwd - pts.get(i).fwd);
        rest /= spans * sub;
        Side s = new Side(left, x, n, Math.max(rest * 0.995f, 0.01f));
        int k = 0;
        for (int i = 0; i < spans; i++) {
            float z0 = pts.get(i).fwd, z1 = pts.get(i + 1).fwd;
            int steps = sub;
            for (int j = 0; j <= steps; j++) {
                if (i > 0 && j == 0) continue;
                float t = (float) j / steps;
                s.z[k] = z0 + (z1 - z0) * t;
                s.y[k] = ground.heightAt(s.x, s.z[k]) + BELT_THICKNESS;
                s.pinned[k] = (j == 0 || j == steps);
                k++;
            }
        }
        return s;
    }

    public void step(float dt) {
        stepSide(left, dt);
        stepSide(right, dt);
        lastMaxTensionN = Math.max(left.maxTensionN, right.maxTensionN);
        lastSupportN = left.supportN + right.supportN;
    }

    private void stepSide(Side s, float dt) {
        for (int i = 0; i < s.z.length; i++) {
            if (s.pinned[i]) continue;
            s.vy[i] -= G * dt;
            s.y[i] += s.vy[i] * dt;
            s.z[i] += s.vz[i] * dt;
            s.vy[i] *= 0.985f;
            s.vz[i] *= 0.985f;
            float floor = ground.heightAt(s.x, s.z[i]) + BELT_THICKNESS;
            if (s.y[i] < floor) {
                s.y[i] = floor;
                if (s.vy[i] < 0f) s.vy[i] = 0f;
            }
        }
        for (int it = 0; it < ITERATIONS; it++) {
            for (int i = 0; i + 1 < s.z.length; i++) {
                float dz = s.z[i + 1] - s.z[i];
                float dy = s.y[i + 1] - s.y[i];
                float d = (float) Math.sqrt(dz * dz + dy * dy);
                if (d < 1e-6f) continue;
                float err = d - s.restLen;
                float nz = dz / d, ny = dy / d;
                float w0 = s.pinned[i] ? 0f : 1f;
                float w1 = s.pinned[i + 1] ? 0f : 1f;
                float w = w0 + w1;
                if (w <= 0f) continue;
                float corr = err / w;
                s.z[i] += nz * corr * w0;
                s.y[i] += ny * corr * w0;
                s.z[i + 1] -= nz * corr * w1;
                s.y[i + 1] -= ny * corr * w1;
                float floor = ground.heightAt(s.x, s.z[i]) + BELT_THICKNESS;
                if (s.y[i] < floor) s.y[i] = floor;
                floor = ground.heightAt(s.x, s.z[i + 1]) + BELT_THICKNESS;
                if (s.y[i + 1] < floor) s.y[i + 1] = floor;
            }
        }
        float maxStretch = 0f;
        for (int i = 0; i + 1 < s.z.length; i++) {
            float dz = s.z[i + 1] - s.z[i];
            float dy = s.y[i + 1] - s.y[i];
            float d = (float) Math.sqrt(dz * dz + dy * dy);
            maxStretch = Math.max(maxStretch, d - s.restLen);
        }
        s.maxTensionN = pack.points.get(0).springK * maxStretch;
        // 端点支撑反力：相邻段张力的竖直分量
        float load = 0f;
        for (int i = 0; i < s.z.length; i++) {
            if (!s.pinned[i]) continue;
            int j = i + 1 < s.z.length ? i + 1 : i - 1;
            if (j < 0) continue;
            float dz = s.z[j] - s.z[i];
            float dy = s.y[j] - s.y[i];
            float d = (float) Math.sqrt(dz * dz + dy * dy);
            if (d > 1e-6f) load += Math.abs(s.maxTensionN * dy / d);
        }
        s.supportN = load;
    }

    public Side side(boolean leftSide) {
        return leftSide ? left : right;
    }
}
