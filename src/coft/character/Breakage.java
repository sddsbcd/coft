package coft.character;

import coft.config.CombatCfg;
import coft.sim.TerrainGround;

/**
 * 撞击碎裂物理：只处理“被打掉的东西”，不改伤害/生死。
 *
 * <p>命中冲量先换算成峰值撞击力（冲量 / 接触时间），再按人物包阈值决定肢体是否断离、
 * 护甲板是否碎掉。碎块走最简单的抛体 + 地面摩擦，数量有上限，热路径零分配。
 * 碎块是表现层：不进摘要、不进存档、不影响命中判定。
 */
public final class Breakage {

    public static final int FLESH = 0;
    public static final int PLATE = 1;

    private static final float GRAVITY = 9.81f;
    private static final int LIFETIME_TICKS = 1800;

    private final int capacity;
    private final float[] x;
    private final float[] y;
    private final float[] z;
    private final float[] vx;
    private final float[] vy;
    private final float[] vz;
    private final float[] sx;
    private final float[] sy;
    private final float[] sz;
    private final byte[] kind;
    private final int[] ageTicks;
    private final int[] restTicks;
    private final boolean[] active;

    private float lastImpactN;
    private float peakImpactN;
    private int spawned;

    public Breakage(int capacity) {
        this.capacity = Math.max(8, capacity);
        x = new float[this.capacity];
        y = new float[this.capacity];
        z = new float[this.capacity];
        vx = new float[this.capacity];
        vy = new float[this.capacity];
        vz = new float[this.capacity];
        sx = new float[this.capacity];
        sy = new float[this.capacity];
        sz = new float[this.capacity];
        kind = new byte[this.capacity];
        ageTicks = new int[this.capacity];
        restTicks = new int[this.capacity];
        active = new boolean[this.capacity];
    }

    public Breakage() {
        this(CombatCfg.BREAKAGE_MAX);
    }

    /** 撞击力（N）：冲量 N·s / 接触时间。只用于表示“这一下多重”。 */
    public static float impactForceN(float impulseNs) {
        return Math.max(0f, impulseNs) / Math.max(1e-5f, CombatCfg.BREAKAGE_CONTACT_S);
    }

    public void noteImpact(float impulseNs) {
        lastImpactN = impactForceN(impulseNs);
        if (lastImpactN > peakImpactN) {
            peakImpactN = lastImpactN;
        }
    }

    public boolean breaksPlate(float impulseNs, float armorNs) {
        return armorNs > 0f && impulseNs > armorNs * CombatCfg.BREAKAGE_PLATE_FACTOR;
    }

    /** 肢体断离：在肢体根部生成一块肉/骨碎块，速度沿冲击方向。 */
    public void limbOff(int charId, int limb, float impulseNs,
                        float px, float py, float pz,
                        float dx, float dy, float dz) {
        noteImpact(impulseNs);
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (n < 1e-4f) {
            dx = 0f;
            dy = 0.2f;
            dz = 1f;
            n = 1.020f;
        }
        dx /= n;
        dy /= n;
        dz /= n;
        float w;
        float h;
        float d;
        switch (limb) {
            case WoundState.HEAD -> { w = 0.20f; h = 0.24f; d = 0.20f; }
            case WoundState.TORSO -> { w = 0.30f; h = 0.50f; d = 0.22f; }
            case WoundState.ARM_L, WoundState.ARM_R -> { w = 0.09f; h = 0.52f; d = 0.09f; }
            default -> { w = 0.12f; h = 0.75f; d = 0.12f; }
        }
        float mass = w * h * d * CombatCfg.BREAKAGE_FLESH_DENSITY;
        float speed = Math.min(12f, Math.max(0f, impulseNs) / Math.max(1f, mass));
        spawn(FLESH, px, py, pz, w, h, d,
                dx * speed, dy * speed + 1.2f, dz * speed);
    }

    /** 护甲板被击碎：在命中点生成一块薄片，沿弹道方向飞。 */
    public void plateBreak(float impulseNs, float px, float py, float pz,
                           float dx, float dy, float dz) {
        noteImpact(impulseNs);
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (n < 1e-4f) {
            return;
        }
        dx /= n;
        dy /= n;
        dz /= n;
        float mass = 0.18f * 0.22f * 0.02f * CombatCfg.BREAKAGE_PLATE_DENSITY;
        float speed = Math.min(8f, Math.max(0f, impulseNs) / Math.max(0.2f, mass));
        spawn(PLATE, px, py, pz, 0.18f, 0.22f, 0.02f,
                dx * speed, dy * speed + 0.9f, dz * speed);
    }

    private void spawn(int k, float px, float py, float pz,
                       float w, float h, float d,
                       float ux, float uy, float uz) {
        int slot = -1;
        for (int i = 0; i < capacity; i++) {
            if (!active[i]) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            int oldest = 0;
            for (int i = 1; i < capacity; i++) {
                if (ageTicks[i] > ageTicks[oldest]) {
                    oldest = i;
                }
            }
            slot = oldest;
        }
        x[slot] = px;
        y[slot] = py;
        z[slot] = pz;
        vx[slot] = ux;
        vy[slot] = uy;
        vz[slot] = uz;
        sx[slot] = w;
        sy[slot] = h;
        sz[slot] = d;
        kind[slot] = (byte) k;
        ageTicks[slot] = 0;
        restTicks[slot] = 0;
        active[slot] = true;
        spawned++;
    }

    public void step(float dt, long tick) {
        for (int i = 0; i < capacity; i++) {
            if (!active[i]) {
                continue;
            }
            ageTicks[i]++;
            if (ageTicks[i] > LIFETIME_TICKS) {
                active[i] = false;
                continue;
            }
            vy[i] -= GRAVITY * dt;
            x[i] += vx[i] * dt;
            y[i] += vy[i] * dt;
            z[i] += vz[i] * dt;
            float gh = coft.sim.Ground.heightAt(x[i], z[i]);
            float floor = gh + sy[i] * 0.5f;
            if (y[i] <= floor) {
                y[i] = floor;
                if (vy[i] < 0f) {
                    vy[i] = -vy[i] * 0.25f;
                    if (vy[i] < 0.4f) {
                        vy[i] = 0f;
                    }
                }
                vx[i] *= 0.55f;
                vz[i] *= 0.55f;
                if (vx[i] * vx[i] + vy[i] * vy[i] + vz[i] * vz[i] < 0.01f) {
                    vx[i] = 0f;
                    vy[i] = 0f;
                    vz[i] = 0f;
                    restTicks[i]++;
                }
            }
            if (restTicks[i] > 45) {
                active[i] = false;
            }
        }
    }

    public int capacity() {
        return capacity;
    }

    public int activeCount() {
        int n = 0;
        for (int i = 0; i < capacity; i++) {
            if (active[i]) {
                n++;
            }
        }
        return n;
    }

    public boolean active(int i) {
        return i >= 0 && i < capacity && active[i];
    }

    public float x(int i) { return x[i]; }
    public float y(int i) { return y[i]; }
    public float z(int i) { return z[i]; }
    public float vx(int i) { return vx[i]; }
    public float vy(int i) { return vy[i]; }
    public float vz(int i) { return vz[i]; }
    public float sx(int i) { return sx[i]; }
    public float sy(int i) { return sy[i]; }
    public float sz(int i) { return sz[i]; }
    public int kind(int i) { return kind[i]; }
    public float lastImpactN() { return lastImpactN; }
    public float peakImpactN() { return peakImpactN; }
}
