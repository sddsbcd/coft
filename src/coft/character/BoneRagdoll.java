package coft.character;

import coft.config.PlayerCfg;
import coft.sim.TerrainGround;

/**
 * 骨骼布娃娃：15 个关节点 + 14 根骨 + 3 根躯干斜撑，Verlet 距离约束。
 *
 * <p>不是特效：受力直接加在命中点附近的关节上，冲量沿骨骼约束传遍全身，
 * 所以同一个冲量既决定飞出去的速度，也决定翻倒/甩肢体的样子。
 * 30Hz 求解，池化、零分配；只做表现，不进摘要/存档。
 */
public final class BoneRagdoll {

    public static final int N = 15; // 与 PlayerRagdoll/CharacterGait 的 15 点姿态一致
    private static final float H = 1f / 30f;
    private static final float G = PlayerCfg.DEATH_GRAVITY;
    private static final float DAMP = 0.995f;
    private static final int ITER = 8;
    private static final int SETTLE_TICKS = 60;

    private static final int[] BA = { 2, 1, 1, 9, 10, 1, 12, 13, 2, 3, 4, 2, 6, 7, 2, 2, 3 };
    private static final int[] BB = { 1, 0, 9, 10, 11, 12, 13, 14, 3, 4, 5, 6, 7, 8, 9, 12, 6 };
    private static final int CONSTRAINTS = BA.length;
    /** 1=骨骼，0.5=躯干斜撑（软一点，避免像木板）。 */
    private static final float[] STIFF = {
            1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0.5f, 0.5f, 0.5f
    };
    /** 逆质量权重：胸腔/骨盆最重，手脚最轻。 */
    private static final float[] INV = {
            1.0f, 0.55f, 0.55f, 1.1f, 1.1f, 1.6f, 1.6f, 1.9f, 1.9f, 1.2f, 1.5f, 1.9f, 1.2f, 1.5f, 1.9f
    };
    /** 关节半径：地面接触用。 */
    private static final float[] RAD = {
            0.11f, 0.16f, 0.15f, 0.08f, 0.08f, 0.06f, 0.06f, 0.06f, 0.06f,
            0.07f, 0.06f, 0.05f, 0.07f, 0.06f, 0.05f
    };

    private final float[] x = new float[N];
    private final float[] y = new float[N];
    private final float[] z = new float[N];
    private final float[] ox = new float[N];
    private final float[] oy = new float[N];
    private final float[] oz = new float[N];
    private final float[] rest = new float[CONSTRAINTS];
    private final float[] poseTmp = new float[45];

    private long solvedTick = Long.MIN_VALUE;
    private boolean settled;
    private int settleTicks;

    public void start(float[] pose15, float vx, float vy, float vz, float yaw) {
        if (pose15 == null || pose15.length < 45) {
            return;
        }
        settled = false;
        settleTicks = 0;
        float cx = 0f;
        float cz = 0f;
        for (int i = 0; i < N; i++) {
            x[i] = pose15[i * 3];
            y[i] = pose15[i * 3 + 1];
            z[i] = pose15[i * 3 + 2];
            cx += x[i];
            cz += z[i];
        }
        cx /= N;
        cz /= N;
        // 命中后的初速 + 一点旋转，避免像根棍子平移。
        float spin = 1.4f;
        for (int i = 0; i < N; i++) {
            float rx = x[i] - cx;
            float rz = z[i] - cz;
            float pvx = vx - spin * rz;
            float pvz = vz + spin * rx;
            ox[i] = x[i] - pvx * H;
            oy[i] = y[i] - vy * H;
            oz[i] = z[i] - pvz * H;
        }
        for (int c = 0; c < CONSTRAINTS; c++) {
            int a = BA[c];
            int b = BB[c];
            float dx = x[b] - x[a];
            float dy = y[b] - y[a];
            float dz = z[b] - z[a];
            rest[c] = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** 把冲量加到命中点附近关节；约束会把力传遍骨架。 */
    public void addImpulse(float px, float py, float pz, float jx, float jy, float jz) {
        float total = 0f;
        for (int i = 0; i < N; i++) {
            float dx = x[i] - px;
            float dy = y[i] - py;
            float dz = z[i] - pz;
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < 0.36f) {
                total += INV[i] * (1f - d2 / 0.36f);
            }
        }
        if (total <= 1e-5f) {
            return;
        }
        for (int i = 0; i < N; i++) {
            float dx = x[i] - px;
            float dy = y[i] - py;
            float dz = z[i] - pz;
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 >= 0.36f) {
                continue;
            }
            float w = INV[i] * (1f - d2 / 0.36f) / total;
            float mass = 1f / INV[i];
            if (jx != 0f) ox[i] -= jx * w / mass * H;
            if (jy != 0f) oy[i] -= jy * w / mass * H;
            if (jz != 0f) oz[i] -= jz * w / mass * H;
        }
        settled = false;
        settleTicks = 0;
    }

    public void step(long tick) {
        if (settled || (tick & 1L) != 0L) {
            return;
        }
        for (int i = 0; i < N; i++) {
            float dx = x[i] - ox[i];
            float dy = y[i] - oy[i];
            float dz = z[i] - oz[i];
            ox[i] = x[i];
            oy[i] = y[i];
            oz[i] = z[i];
            x[i] += dx * DAMP;
            y[i] += dy * DAMP - G * H * H;
            z[i] += dz * DAMP;
        }
        for (int it = 0; it < ITER; it++) {
            for (int c = 0; c < CONSTRAINTS; c++) {
                int a = BA[c];
                int b = BB[c];
                float dx = x[b] - x[a];
                float dy = y[b] - y[a];
                float dz = z[b] - z[a];
                float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (len < 1e-5f) {
                    continue;
                }
                float corr = (len - rest[c]) / len * STIFF[c];
                float wa = INV[a];
                float wb = INV[b];
                float inv = 1f / (wa + wb);
                x[a] += dx * corr * wa * inv;
                y[a] += dy * corr * wa * inv;
                z[a] += dz * corr * wa * inv;
                x[b] -= dx * corr * wb * inv;
                y[b] -= dy * corr * wb * inv;
                z[b] -= dz * corr * wb * inv;
            }
        }
        float speed2 = 0f;
        for (int i = 0; i < N; i++) {
            float gh = coft.sim.Ground.heightAt(x[i], z[i]) + RAD[i];
            if (y[i] < gh) {
                y[i] = gh;
                ox[i] = x[i] - (x[i] - ox[i]) * 0.4f;
                oz[i] = z[i] - (z[i] - oz[i]) * 0.4f;
            }
            float vx = (x[i] - ox[i]) / H;
            float vy = (y[i] - oy[i]) / H;
            float vz = (z[i] - oz[i]) / H;
            speed2 += vx * vx + vy * vy + vz * vz;
        }
        if (speed2 / N < 0.02f) {
            settleTicks++;
            if (settleTicks > SETTLE_TICKS) {
                settled = true;
            }
        } else {
            settleTicks = 0;
        }
        solvedTick = tick;
    }

    public boolean settled() {
        return settled;
    }

    public long solvedTick() {
        return solvedTick;
    }

    /** 渲染插值：30Hz 求解到帧率之间的事件用位置外推。 */
    public void fillPose(float[] out, float alpha) {
        if (alpha < 0f) {
            alpha = 0f;
        } else if (alpha > 1f) {
            alpha = 1f;
        }
        for (int i = 0; i < N; i++) {
            poseTmp[i * 3] = x[i] + (x[i] - ox[i]) * alpha;
            poseTmp[i * 3 + 1] = y[i] + (y[i] - oy[i]) * alpha;
            poseTmp[i * 3 + 2] = z[i] + (z[i] - oz[i]) * alpha;
        }
        for (int i = 0; i < 45; i++) {
            out[i] = poseTmp[i];
        }
    }

    public float x(int i) {
        return x[i];
    }

    public float y(int i) {
        return y[i];
    }

    public float z(int i) {
        return z[i];
    }
}
