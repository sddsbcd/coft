package coft.character;

import coft.config.EnemyCfg;
import coft.config.PlayerCfg;
import coft.config.Human;

/**
 * 共享上半身姿势表：按“抬枪角”分桶，预先用两骨 IK 算好肘/手相对胸腔的偏移。
 *
 * <p>敌人不逐人跑 IK（见 ARCHITECTURE.md 第 9 节）：同一抬枪角的所有实体共用一条记录，
 * 渲染时在相邻桶之间插值即可。记录是角色局部空间（x=右、y=上、z=前），单位缩放；
 * 实体自身的 yaw / 站姿缩放 / 身高在采样后一次性套上去。</p>
 *
 * <p>只读、不可变、零分配；构造时建表（默认 11 个桶 × 4 个点）。武器维度预留：
 * 以后按武器加一份表即可，不需要改实体数据布局。</p>
 */
public final class UpperBodyPoseTable {

    public static final float PITCH_MIN = EnemyCfg.AIM_PITCH_MIN;
    public static final float PITCH_MAX = EnemyCfg.AIM_PITCH_MAX;
    public static final float PITCH_STEP = EnemyCfg.AIM_PITCH_STEP;
    public static final int BUCKETS = 11;

    /** 每条记录：左肘、左手、右肘、右手，各 3 个 float（相对胸腔）。 */
    public static final int FLOATS_PER_ENTRY = 12;

    private static final float SHOULDER_HALF = Human.SHOULDER_HALF;
    private static final float SHOULDER_UP = Human.SHOULDER_UP;
    private static final float UPPER_ARM = Human.UPPER_ARM;
    private static final float FOREARM = Human.FOREARM;

    private final float[] data = new float[BUCKETS * FLOATS_PER_ENTRY];
    private final float[] tmp = new float[FLOATS_PER_ENTRY];

    public UpperBodyPoseTable() {
        for (int b = 0; b < BUCKETS; b++) {
            build(b, PITCH_MIN + b * PITCH_STEP);
        }
    }

    /** 采样（桶内线性插值），写 12 个 float：左肘、左手、右肘、右手。 */
    public void sample(float pitchDeg, float[] out) {
        float p = pitchDeg;
        if (p < PITCH_MIN) {
            p = PITCH_MIN;
        } else if (p > PITCH_MAX) {
            p = PITCH_MAX;
        }
        float f = (p - PITCH_MIN) / PITCH_STEP;
        int i = (int) f;
        if (i >= BUCKETS - 1) {
            i = BUCKETS - 2;
            f = 1f;
        } else {
            f -= i;
        }
        int a = i * FLOATS_PER_ENTRY;
        int c = a + FLOATS_PER_ENTRY;
        for (int k = 0; k < FLOATS_PER_ENTRY; k++) {
            float v0 = data[a + k];
            out[k] = v0 + (data[c + k] - v0) * f;
        }
    }

    public int buckets() {
        return BUCKETS;
    }

    public float pitchAt(int bucket) {
        return PITCH_MIN + bucket * PITCH_STEP;
    }

    /** 供审计/调试：读某桶的原始记录（相对胸腔）。 */
    public float entry(int bucket, int k) {
        return data[bucket * FLOATS_PER_ENTRY + k];
    }

    private void build(int bucket, float pitchDeg) {
        double rad = Math.toRadians(pitchDeg);
        float dirY = (float) Math.sin(rad);
        float dirZ = (float) Math.cos(rad);

        float slx = -SHOULDER_HALF;
        float sly = SHOULDER_UP;
        float slz = 0f;
        float srx = SHOULDER_HALF;
        float sry = SHOULDER_UP;
        float srz = 0f;

        float lhx = 0f;
        float lhy = dirY * PlayerCfg.HAND_LEFT_FORWARD - PlayerCfg.HAND_LEFT_DOWN;
        float lhz = dirZ * PlayerCfg.HAND_LEFT_FORWARD;
        float rhx = 0f;
        float rhy = dirY * PlayerCfg.HAND_RIGHT_FORWARD - PlayerCfg.HAND_RIGHT_DOWN;
        float rhz = dirZ * PlayerCfg.HAND_RIGHT_FORWARD;

        twoBone(slx, sly, slz, lhx, lhy, lhz, -0.3f, -1f, 0f, tmp, 0, 3);
        twoBone(srx, sry, srz, rhx, rhy, rhz, 0.3f, -1f, 0f, tmp, 6, 9);

        int o = bucket * FLOATS_PER_ENTRY;
        System.arraycopy(tmp, 0, data, o, FLOATS_PER_ENTRY);
    }

    /**
     * 两骨 IK。就地夹紧手目标并写回 tmp：先写 joint（肘），再写夹紧后的 end（手）。
     * tmp 布局由调用方给出偏移：jointOff、endOff（各 3 个 float）。
     */
    private static void twoBone(float sx, float sy, float sz, float hx, float hy, float hz,
                                float poleX, float poleY, float poleZ,
                                float[] tmp, int jointOff, int endOff) {
        float dx = hx - sx;
        float dy = hy - sy;
        float dz = hz - sz;
        float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float maxD = UPPER_ARM + FOREARM - 0.005f;
        if (d > maxD) {
            float k = maxD / d;
            hx = sx + dx * k;
            hy = sy + dy * k;
            hz = sz + dz * k;
            dx = hx - sx;
            dy = hy - sy;
            dz = hz - sz;
            d = maxD;
        }
        if (d < 0.06f) {
            d = 0.06f;
        }
        float ux = dx / d;
        float uy = dy / d;
        float uz = dz / d;
        float a = (UPPER_ARM * UPPER_ARM - FOREARM * FOREARM + d * d) / (2f * d);
        float h = (float) Math.sqrt(Math.max(0f, UPPER_ARM * UPPER_ARM - a * a));
        float bx = sx + ux * a;
        float by = sy + uy * a;
        float bz = sz + uz * a;
        float px = poleX;
        float py = poleY;
        float pz = poleZ;
        float dot = px * ux + py * uy + pz * uz;
        px -= ux * dot;
        py -= uy * dot;
        pz -= uz * dot;
        float pl = (float) Math.sqrt(px * px + py * py + pz * pz);
        if (pl < 1e-5f) {
            px = 0f;
            py = -1f;
            pz = 0f;
            pl = 1f;
        }
        px /= pl;
        py /= pl;
        pz /= pl;
        tmp[jointOff] = bx + px * h;
        tmp[jointOff + 1] = by + py * h;
        tmp[jointOff + 2] = bz + pz * h;
        tmp[endOff] = hx;
        tmp[endOff + 1] = hy;
        tmp[endOff + 2] = hz;
    }
}
