package coft.sim;

/**
 * Chassis 的**可复原状态**（T5 起，T3 的重放恢复要连第三条轴与姿态一起复原）。
 *
 * 与 {@link RigState} 同一套纪律：只搬裸值、只比裸值，不算任何东西 —— 这里一旦出现
 * 力的计算，就等于养出第二套物理。
 *
 * 悬挂逐轮状态也装进来：压缩量不是"调试量"，它是姿态积分的真实状态（直接决定下一步
 * 法向力）。漏掉一个轮子，重放会从第一帧起悄悄分叉，而摘要要跑很久才看得出来。
 */
public final class ChassisState {

    public float y;
    public float vy;
    public float pitch;
    public float pitchRate;
    public float roll;
    public float rollRate;
    public float lastNormalSumN;
    public float lastTerrainPitch;
    public float lastTerrainRoll;

    private float[] compression = new float[0];
    private boolean[] contact = new boolean[0];
    private float[] normalForceN = new float[0];

    /** 悬挂轮数（数组长度；未 capture 过为 0）。 */
    public int wheelCount() {
        return compression.length;
    }

    /** 第 i 轮压缩量（m）。 */
    public float compressionAt(int i) {
        return compression[i];
    }

    /** 第 i 轮触地标志。 */
    public boolean contactAt(int i) {
        return contact[i];
    }

    /** 第 i 轮法向力（N）。 */
    public float normalForceNAt(int i) {
        return normalForceN[i];
    }

    /** 从另一份快照整体拷贝（P6 持久化装配用；只搬裸值）。 */
    public void copyFrom(ChassisState o) {
        y = o.y;
        vy = o.vy;
        pitch = o.pitch;
        pitchRate = o.pitchRate;
        roll = o.roll;
        rollRate = o.rollRate;
        lastNormalSumN = o.lastNormalSumN;
        lastTerrainPitch = o.lastTerrainPitch;
        lastTerrainRoll = o.lastTerrainRoll;
        int n = o.compression.length;
        compression = new float[n];
        contact = new boolean[n];
        normalForceN = new float[n];
        System.arraycopy(o.compression, 0, compression, 0, n);
        System.arraycopy(o.contact, 0, contact, 0, n);
        System.arraycopy(o.normalForceN, 0, normalForceN, 0, n);
    }

    /** 只装悬挂数组（P6 SaveBlob 解码用；数组由调用方新建，本对象不再拷贝）。 */
    void loadWheels(float[] comp, boolean[] contact, float[] normal) {
        this.compression = comp;
        this.contact = contact;
        this.normalForceN = normal;
    }

    /** 把一辆车的姿态与悬挂状态装进来。 */
    public void capture(Chassis c) {
        y = c.y;
        vy = c.vy;
        pitch = c.pitch;
        pitchRate = c.pitchRate;
        roll = c.roll;
        rollRate = c.rollRate;
        lastNormalSumN = c.lastNormalSumN;
        lastTerrainPitch = c.lastTerrainPitch;
        lastTerrainRoll = c.lastTerrainRoll;
        int n = c.wheels.length;
        ensure(n);
        for (int i = 0; i < n; i++) {
            Suspension w = c.wheels[i];
            compression[i] = w.compression;
            contact[i] = w.contact;
            normalForceN[i] = w.normalForceN;
        }
    }

    /** 把状态还原到一辆车上（重放起点）。 */
    public void applyTo(Chassis c) {
        c.y = y;
        c.vy = vy;
        c.pitch = pitch;
        c.pitchRate = pitchRate;
        c.roll = roll;
        c.rollRate = rollRate;
        c.lastNormalSumN = lastNormalSumN;
        c.lastTerrainPitch = lastTerrainPitch;
        c.lastTerrainRoll = lastTerrainRoll;
        int n = Math.min(c.wheels.length, compression.length);
        for (int i = 0; i < n; i++) {
            Suspension w = c.wheels[i];
            w.compression = compression[i];
            w.contact = contact[i];
            w.normalForceN = normalForceN[i];
        }
    }

    /** 逐位等价（raw bits 比：-0.0f 与 0.0f 不算同一个状态）。 */
    public boolean sameAs(ChassisState o) {
        boolean head = samef(y, o.y) && samef(vy, o.vy)
                && samef(pitch, o.pitch) && samef(pitchRate, o.pitchRate)
                && samef(roll, o.roll) && samef(rollRate, o.rollRate)
                && samef(lastNormalSumN, o.lastNormalSumN)
                && samef(lastTerrainPitch, o.lastTerrainPitch)
                && samef(lastTerrainRoll, o.lastTerrainRoll);
        if (!head || compression.length != o.compression.length) {
            return false;
        }
        for (int i = 0; i < compression.length; i++) {
            if (!samef(compression[i], o.compression[i])
                    || contact[i] != o.contact[i]
                    || !samef(normalForceN[i], o.normalForceN[i])) {
                return false;
            }
        }
        return true;
    }

    /** 这份状态是否就是某辆车当下的状态（自检用：证明"复原"不是"看着差不多"）。 */
    public boolean matches(Chassis c) {
        ChassisState tmp = new ChassisState();
        tmp.capture(c);
        return sameAs(tmp);
    }

    /** 轮数按车体配置（轮数不会中途变，变了就是配置被换过，这里也照实重建）。 */
    private void ensure(int n) {
        if (compression.length != n) {
            compression = new float[n];
            contact = new boolean[n];
            normalForceN = new float[n];
        }
    }

    private static boolean samef(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }
}
