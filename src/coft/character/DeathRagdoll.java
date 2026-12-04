package coft.character;

import coft.sim.TerrainGround;

/**
 * 死亡布娃娃（玩家与敌人共用；M2 初版）：9 个粒子 + 距离约束 + 地面摩擦。
 *
 * <p>不是通用刚体引擎：没有角动量、没有自碰撞，只保证“躺下去像个人”。
 * 30Hz 推进，渲染用 {@link #fillPose(float[], float)} 在前后两拍之间插值。
 * 手臂仍是运动学 IK，从肩膀垂到地面附近。
 */
final class DeathRagdoll {

    private static final int HEAD = 0;
    private static final int CHEST = 1;
    private static final int PELVIS = 2;
    private static final int HIP_L = 3;
    private static final int HIP_R = 4;
    private static final int KNEE_L = 5;
    private static final int KNEE_R = 6;
    private static final int FOOT_L = 7;
    private static final int FOOT_R = 8;
    private static final int N = 9;

    private static final float H = 1f / (coft.config.PhysicsCfg.TICK_HZ / coft.config.PlayerCfg.SOLVE_EVERY);
    private static final float G = coft.config.PlayerCfg.DEATH_GRAVITY;
    private static final float DAMP = coft.config.PlayerCfg.DEATH_DAMPING;
    private static final float RADIUS = coft.config.PlayerCfg.DEATH_GROUND_RADIUS;
    private static final float HEAD_RADIUS = coft.config.PlayerCfg.DEATH_HEAD_RADIUS;
    private static final int ITER = coft.config.PlayerCfg.DEATH_ITERATIONS;
    private static final int SUBSTEPS = coft.config.PlayerCfg.DEATH_SUBSTEPS;

    private static final int[] CA = {
            PELVIS, CHEST,
            CHEST, HEAD,
            PELVIS, HIP_L,
            PELVIS, HIP_R,
            HIP_L, HIP_R,
            HIP_L, KNEE_L,
            KNEE_L, FOOT_L,
            HIP_R, KNEE_R,
            KNEE_R, FOOT_R,
            CHEST, HIP_L,
            CHEST, HIP_R
    };
    private final float[] rest = new float[CA.length / 2];

    private final float[] x = new float[N];
    private final float[] y = new float[N];
    private final float[] z = new float[N];
    private final float[] ox = new float[N];
    private final float[] oy = new float[N];
    private final float[] oz = new float[N];

    private final float[] cur = new float[PlayerRagdoll.POSE_POINTS * 3];
    private final float[] prev = new float[PlayerRagdoll.POSE_POINTS * 3];

    private long seed = 0x9E3779B97F4A7C15L;
    private boolean settled;
    private int settleTicks;
    private long solvedTick;

    DeathRagdoll() {
    }

    /** checkpoint/存档：粒子位置 + 求解进度 + 随机种子（姿态可重算）。 */
    int writeState(float[] out, int off) {
        for (int i = 0; i < N; i++) {
            out[off++] = x[i];
            out[off++] = y[i];
            out[off++] = z[i];
            out[off++] = ox[i];
            out[off++] = oy[i];
            out[off++] = oz[i];
        }
        out[off++] = settled ? 1f : 0f;
        out[off++] = settleTicks;
        out[off++] = Float.intBitsToFloat((int) (solvedTick >>> 32));
        out[off++] = Float.intBitsToFloat((int) solvedTick);
        out[off++] = Float.intBitsToFloat((int) (seed >>> 32));
        out[off++] = Float.intBitsToFloat((int) seed);
        return off;
    }

    void readState(float[] in, int off) {
        for (int i = 0; i < N; i++) {
            x[i] = in[off++];
            y[i] = in[off++];
            z[i] = in[off++];
            ox[i] = in[off++];
            oy[i] = in[off++];
            oz[i] = in[off++];
        }
        settled = in[off++] != 0f;
        settleTicks = (int) in[off++];
        long hi = Float.floatToRawIntBits(in[off++]);
        long lo = Float.floatToRawIntBits(in[off++]) & 0xFFFFFFFFL;
        solvedTick = (hi << 32) | lo;
        hi = Float.floatToRawIntBits(in[off++]);
        lo = Float.floatToRawIntBits(in[off++]) & 0xFFFFFFFFL;
        seed = (hi << 32) | lo;
        fillRaw(cur);
        System.arraycopy(cur, 0, prev, 0, cur.length);
    }

    static int stateFloats() {
        return N * 6 + 6;
    }

    void start(float[] pose15, float vx, float vy, float vz, float yawDeg) {
        seed ^= (long) (vx * 1000f) ^ ((long) (vz * 1000f) << 21) ^ ((long) (yawDeg * 10f) << 42);
        setPoint(HEAD, pose15, PlayerRagdoll.HEAD);
        setPoint(CHEST, pose15, PlayerRagdoll.CHEST);
        setPoint(PELVIS, pose15, PlayerRagdoll.PELVIS);
        setPoint(HIP_L, pose15, PlayerRagdoll.HIP_L);
        setPoint(HIP_R, pose15, PlayerRagdoll.HIP_R);
        setPoint(KNEE_L, pose15, PlayerRagdoll.KNEE_L);
        setPoint(KNEE_R, pose15, PlayerRagdoll.KNEE_R);
        setPoint(FOOT_L, pose15, PlayerRagdoll.FOOT_L);
        setPoint(FOOT_R, pose15, PlayerRagdoll.FOOT_R);

        for (int i = 0; i < N; i++) {
            // 每点给一点速度抖动，避免死成一个完美对称的姿势。
            float jx = (rand() - 0.5f) * 0.5f;
            float jy = rand() * 0.25f;
            float jz = (rand() - 0.5f) * 0.5f;
            ox[i] = x[i] - (vx + jx) * H;
            oy[i] = y[i] - (vy + jy) * H;
            oz[i] = z[i] - (vz + jz) * H;
            ground(i);
        }
        for (int c = 0; c < rest.length; c++) {
            int a = CA[c * 2];
            int b = CA[c * 2 + 1];
            rest[c] = dist(a, b);
        }
        settled = false;
        settleTicks = 0;
        solvedTick = Long.MIN_VALUE;
        fillRaw(cur);
        System.arraycopy(cur, 0, prev, 0, cur.length);
    }

    void step(long tick) {
        if (settled) {
            return;
        }
        solvedTick = tick;
        System.arraycopy(cur, 0, prev, 0, cur.length);
        float dt = H / SUBSTEPS;
        for (int s = 0; s < SUBSTEPS; s++) {
            integrate(dt);
            for (int it = 0; it < ITER; it++) {
                for (int c = 0; c < rest.length; c++) {
                    constrain(CA[c * 2], CA[c * 2 + 1], rest[c]);
                }
                for (int i = 0; i < N; i++) {
                    ground(i);
                }
            }
        }
        fillRaw(cur);

        float maxV = 0f;
        for (int i = 0; i < N; i++) {
            float dvx = (x[i] - ox[i]) / H;
            float dvy = (y[i] - oy[i]) / H;
            float dvz = (z[i] - oz[i]) / H;
            float sp = (float) Math.sqrt(dvx * dvx + dvy * dvy + dvz * dvz);
            if (sp > maxV) {
                maxV = sp;
            }
        }
        float groundY = coft.sim.Ground.heightAt(x[PELVIS], z[PELVIS]);
        if (maxV < coft.config.PlayerCfg.DEATH_SETTLE_SPEED
                && y[PELVIS] < groundY + coft.config.PlayerCfg.DEATH_SETTLE_HEIGHT) {
            settleTicks++;
            if (settleTicks > 30) {
                settled = true;
            }
        } else {
            settleTicks = 0;
        }
    }

    private void integrate(float dt) {
        float a = G * dt * dt;
        for (int i = 0; i < N; i++) {
            float nx = x[i] + (x[i] - ox[i]) * DAMP;
            float ny = y[i] + (y[i] - oy[i]) * DAMP - a;
            float nz = z[i] + (z[i] - oz[i]) * DAMP;
            ox[i] = x[i];
            oy[i] = y[i];
            oz[i] = z[i];
            x[i] = nx;
            y[i] = ny;
            z[i] = nz;
            ground(i);
        }
    }

    private void constrain(int a, int b, float len) {
        float dx = x[b] - x[a];
        float dy = y[b] - y[a];
        float dz = z[b] - z[a];
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d < 1e-5f) {
            return;
        }
        float diff = (d - len) / d * 0.5f;
        dx *= diff;
        dy *= diff;
        dz *= diff;
        x[a] += dx;
        y[a] += dy;
        z[a] += dz;
        x[b] -= dx;
        y[b] -= dy;
        z[b] -= dz;
    }

    private void ground(int i) {
        float gh = coft.sim.Ground.heightAt(x[i], z[i]);
        float r = i == HEAD ? HEAD_RADIUS : RADIUS;
        if (y[i] < gh + r) {
            y[i] = gh + r;
            // 接触点吃掉大部分水平速度（摩擦），但要保留一点“滑一下”的手感。
            ox[i] = x[i] - (x[i] - ox[i]) * coft.config.PlayerCfg.DEATH_FRICTION;
            oz[i] = z[i] - (z[i] - oz[i]) * coft.config.PlayerCfg.DEATH_FRICTION;
            if (oy[i] < y[i]) {
                oy[i] = y[i];
            }
        }
    }

    void fillPose(float[] out, float alpha) {
        float a = alpha < 0f ? 0f : (alpha > 1f ? 1f : alpha);
        for (int i = 0; i < cur.length; i++) {
            out[i] = prev[i] + (cur[i] - prev[i]) * a;
        }
        fillArms(out);
    }

    private void fillRaw(float[] out) {
        PlayerRagdoll.putIn(out, PlayerRagdoll.HEAD, x[HEAD], y[HEAD], z[HEAD]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.CHEST, x[CHEST], y[CHEST], z[CHEST]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.PELVIS, x[PELVIS], y[PELVIS], z[PELVIS]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.HIP_L, x[HIP_L], y[HIP_L], z[HIP_L]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.HIP_R, x[HIP_R], y[HIP_R], z[HIP_R]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.KNEE_L, x[KNEE_L], y[KNEE_L], z[KNEE_L]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.KNEE_R, x[KNEE_R], y[KNEE_R], z[KNEE_R]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.FOOT_L, x[FOOT_L], y[FOOT_L], z[FOOT_L]);
        PlayerRagdoll.putIn(out, PlayerRagdoll.FOOT_R, x[FOOT_R], y[FOOT_R], z[FOOT_R]);
        fillArms(out);
    }

    private void fillArms(float[] out) {
        float rx = x[HIP_R] - x[HIP_L];
        float ry = y[HIP_R] - y[HIP_L];
        float rz = z[HIP_R] - z[HIP_L];
        float rl = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rl < 1e-4f) {
            rx = 1f;
            ry = 0f;
            rz = 0f;
            rl = 1f;
        }
        rx /= rl;
        ry /= rl;
        rz /= rl;

        float ux = x[CHEST] - x[PELVIS];
        float uy = y[CHEST] - y[PELVIS];
        float uz = z[CHEST] - z[PELVIS];
        float ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (ul < 1e-4f) {
            ux = 0f;
            uy = 1f;
            uz = 0f;
            ul = 1f;
        }
        ux /= ul;
        uy /= ul;
        uz /= ul;

        // forward = right × up
        float fx = ry * uz - rz * uy;
        float fy = rz * ux - rx * uz;
        float fz = rx * uy - ry * ux;

        float sy = y[CHEST] + 0.02f;
        float sxL = x[CHEST] - rx * 0.18f;
        float syL = sy;
        float szL = z[CHEST] - rz * 0.18f;
        float sxR = x[CHEST] + rx * 0.18f;
        float syR = sy;
        float szR = z[CHEST] + rz * 0.18f;
        PlayerRagdoll.putIn(out, PlayerRagdoll.SHOULDER_L, sxL, syL, szL);
        PlayerRagdoll.putIn(out, PlayerRagdoll.SHOULDER_R, sxR, syR, szR);

        float hxL = sxL + fx * 0.12f - rx * 0.20f;
        float hzL = szL + fz * 0.12f - rz * 0.20f;
        float hxR = sxR + fx * 0.12f + rx * 0.20f;
        float hzR = szR + fz * 0.12f + rz * 0.20f;
        float hyL = Math.max(coft.sim.Ground.heightAt(hxL, hzL) + 0.06f, syL - 0.52f);
        float hyR = Math.max(coft.sim.Ground.heightAt(hxR, hzR) + 0.06f, syR - 0.52f);

        PlayerRagdoll.twoBone(sxL, syL, szL, hxL, hyL, hzL,
                coft.config.Human.UPPER_ARM, coft.config.Human.FOREARM,
                -rx + fx * 0.2f, -1f, -rz + fz * 0.2f,
                PlayerRagdoll.ELBOW_L, PlayerRagdoll.HAND_L, out);
        PlayerRagdoll.twoBone(sxR, syR, szR, hxR, hyR, hzR,
                coft.config.Human.UPPER_ARM, coft.config.Human.FOREARM,
                rx + fx * 0.2f, -1f, rz + fz * 0.2f,
                PlayerRagdoll.ELBOW_R, PlayerRagdoll.HAND_R, out);
    }

    boolean settled() {
        return settled;
    }

    long solvedTick() {
        return solvedTick;
    }

    private void setPoint(int p, float[] pose15, int point) {
        int o = point * 3;
        x[p] = pose15[o];
        y[p] = pose15[o + 1];
        z[p] = pose15[o + 2];
    }

    private float dist(int a, int b) {
        float dx = x[b] - x[a];
        float dy = y[b] - y[a];
        float dz = z[b] - z[a];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private float rand() {
        seed = seed * 6364136223846793005L + 1442695040888963407L;
        return ((seed >>> 40) & 0xFFFFFF) / (float) 0xFFFFFF;
    }
}
