package coft.character;

/** 权威层肢体伤情；两个发行版本共用，表现层按 GoreProfile 决定怎么画。 */
public final class WoundState {
    public static final int HEAD = 0;
    public static final int TORSO = 1;
    public static final int ARM_L = 2;
    public static final int ARM_R = 3;
    public static final int LEG_L = 4;
    public static final int LEG_R = 5;
    public static final int LIMBS = 6;

    public static final int INTACT = 0;
    public static final int WOUNDED = 1;
    public static final int DISABLED = 2;
    public static final int SEVERED = 3;

    private static final float WOUNDED_AT = 0.60f;
    private static final float DISABLED_AT = 0.20f;

    private final int capacity;
    private final float[] integrity;
    private final byte[] state;
    /** 每肢体的完整度门槛（来自人物包）；默认构造用旧全局值。 */
    private final float[] woundedAt;
    private final float[] disabledAt;

    public WoundState(int capacity) {
        this(capacity, null, null);
    }

    /**
     * @param woundedAt 每肢体受伤门槛（完整度，1 = 刚受伤）；null 用 0.60
     * @param disabledAt 每肢体失能门槛；null 用 0.20
     */
    public WoundState(int capacity, float[] woundedAt, float[] disabledAt) {
        this.capacity = capacity;
        this.integrity = new float[capacity * LIMBS];
        this.state = new byte[capacity * LIMBS];
        this.woundedAt = new float[LIMBS];
        this.disabledAt = new float[LIMBS];
        for (int i = 0; i < LIMBS; i++) {
            float w = woundedAt == null ? WOUNDED_AT : woundedAt[i];
            float d = disabledAt == null ? DISABLED_AT : disabledAt[i];
            this.woundedAt[i] = clamp01(w);
            this.disabledAt[i] = clamp01(d > this.woundedAt[i] ? this.woundedAt[i] : d);
        }
        resetAll();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    public void resetAll() {
        java.util.Arrays.fill(integrity, 1f);
        java.util.Arrays.fill(state, (byte) INTACT);
    }

    public void reset(int id) {
        int b = id * LIMBS;
        for (int i = 0; i < LIMBS; i++) {
            integrity[b + i] = 1f;
            state[b + i] = (byte) INTACT;
        }
    }

    public float integrity(int id, int limb) { return integrity[id * LIMBS + limb]; }

    public int state(int id, int limb) { return state[id * LIMBS + limb]; }

    public boolean isSevered(int id, int limb) { return state(id, limb) == SEVERED; }

    public boolean isUsable(int id, int limb) {
        int s = state(id, limb);
        return s == INTACT || s == WOUNDED;
    }

    /** 扣完整度并推进状态；归零即 SEVERED（是否画断肢由表现层决定）。 */
    public int damage(int id, int limb, float amount) {
        int i = id * LIMBS + limb;
        integrity[i] = Math.max(0f, integrity[i] - Math.max(0f, amount));
        float v = integrity[i];
        int s = v <= 0f ? SEVERED
                : v <= disabledAt[limb] ? DISABLED
                : v <= woundedAt[limb] ? WOUNDED : INTACT;
        state[i] = (byte) s;
        return s;
    }

    public void sever(int id, int limb) {
        int i = id * LIMBS + limb;
        integrity[i] = 0f;
        state[i] = (byte) SEVERED;
    }

    public static String limbName(int limb) {
        switch (limb) {
            case HEAD: return "head";
            case TORSO: return "torso";
            case ARM_L: return "arm_l";
            case ARM_R: return "arm_r";
            case LEG_L: return "leg_l";
            case LEG_R: return "leg_r";
            default: return "?";
        }
    }

    public int capacity() { return capacity; }

    /** 写全部完整度（checkpoint/存档用）。返回新的写偏移。 */
    public int writeIntegrity(float[] out, int off) {
        System.arraycopy(integrity, 0, out, off, integrity.length);
        return off + integrity.length;
    }

    /** 读回完整度并按当前门槛重算状态；返回新的读偏移。 */
    public int readIntegrityOffset(float[] in, int off) {
        readIntegrity(in, off);
        return off + integrity.length;
    }

    /** 读回完整度并按当前门槛重算状态。 */
    public void readIntegrity(float[] in, int off) {
        System.arraycopy(in, off, integrity, 0, integrity.length);
        for (int id = 0; id < capacity; id++) {
            for (int limb = 0; limb < LIMBS; limb++) {
                int i = id * LIMBS + limb;
                float v = integrity[i];
                state[i] = (byte) (v <= 0f ? SEVERED
                        : v <= disabledAt[limb] ? DISABLED
                        : v <= woundedAt[limb] ? WOUNDED : INTACT);
            }
        }
    }
}
