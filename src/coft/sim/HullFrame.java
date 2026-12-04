package coft.sim;

/**
 * 车体位姿：局部系（装甲板坐标系）↔ 世界系的刚性变换。
 *
 * T6 火力链路需要回答"炮弹下一帧会不会打中某辆车、打在哪儿"——这不能在世界系里拍脑袋：
 * 装甲板是贴着车写的（局部坐标），车会俯仰、会侧倾、会转车头，弹道段是世界系的。
 * 本类把两套坐标系接起来：局部点 → 世界点（toWorld），世界段 → 局部段（dirToLocal），
 * 命中判定统一在**局部系**里做（对车体局部坐标轴对齐的 AABB 细分盒），这是唯一自洽的口径。
 *
 * 原点约定（与模型自身一致，不另造一套）：
 *   - 平面位置 = {@link RigBody#x}/{@link RigBody#z}；
 *   - 高度 = {@link Chassis#y}（轮心平面）+ {@link RigSpec#comHeight}（重心/车体几何中心
 *     高于轮心的高度）。装甲板局部系的原点就是车体几何中心，两者必须对得上，
 *     否则"打首上"会偏到"打炮塔底下"——这层近似在 T6 记账，内容层可校正。
 *   在平坦静止车上可验证：轮心平面 = 地面 + 轮半径 - 静态压缩，
 *   车体中心 = 轮心平面 + comHeight ≈ 地面 + 0.44 + 0.9 - 压缩，落在 M4 系坦克的座圈带附近。
 *
 * 旋转顺序固定为：先俯仰（pitch，绕局部 x 轴，抬头为正）→ 再侧倾（roll，绕局部 z 轴，
 * 右侧抬起为正）→ 最后航向（yaw，绕世界 y 轴）。与 {@link Chassis#step} 里轮位投影
 * 用的同一套顺序与符号：局部 z 轴 = 车头（yaw=0 时指向世界 +z），局部 x 轴 = 车右。
 *
 * 纯逻辑、零渲染依赖；两个实例同输入逐位一致。
 */
public final class HullFrame {

    /** 世界系原点。 */
    public float ox;
    public float oy;
    public float oz;

    // world = M * local。列为主：col0 = 局部 x 轴的世界方向，col1 = 局部 y，col2 = 局部 z。
    public float m00, m01, m02;
    public float m10, m11, m12;
    public float m20, m21, m22;

    public HullFrame(float bodyX, float chassisY, float bodyZ, float rigComHeight,
                     float yawDeg, float pitchDeg, float rollDeg) {
        setWorld(bodyX, chassisY, bodyZ, rigComHeight, yawDeg, pitchDeg, rollDeg);
    }

    /** 直接给原点（上边那个构造是常规入口；本构造留给精确摆位与自检）。 */
    public HullFrame(float ox, float oy, float oz, float yawDeg, float pitchDeg, float rollDeg) {
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        recompute(yawDeg, pitchDeg, rollDeg);
    }

    /** 空构造：给对象池/复用实例（先 setWorld 再用）。 */
    public HullFrame() {
        this(0f, 0f, 0f, 0f, 0f, 0f);
    }

    /** 复用入口：按车体位姿重置整份变换（物理线程每帧用它，避免高频 new）。 */
    public void setWorld(float bodyX, float chassisY, float bodyZ, float rigComHeight,
                         float yawDeg, float pitchDeg, float rollDeg) {
        this.ox = bodyX;
        this.oy = chassisY + rigComHeight;
        this.oz = bodyZ;
        recompute(yawDeg, pitchDeg, rollDeg);
    }

    private void recompute(float yawDeg, float pitchDeg, float rollDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double roll = Math.toRadians(rollDeg);
        double cy = Math.cos(yaw), sy = Math.sin(yaw);
        double cp = Math.cos(pitch), sp = Math.sin(pitch);
        double cr = Math.cos(roll), sr = Math.sin(roll);

        // M = Ry(yaw) * Rr(roll) * Rp(pitch)，见类注释（与 Chassis.step 轮位投影逐项对上）。
        m00 = (float) (cy * cr);
        m01 = (float) (-cy * sr * cp - sy * sp);
        m02 = (float) (-cy * sr * sp + sy * cp);
        m10 = (float) sr;
        m11 = (float) (cr * cp);
        m12 = (float) (cr * sp);
        m20 = (float) (-sy * cr);
        m21 = (float) (sy * sr * cp + cy * sp);
        m22 = (float) (-sy * sr * sp + cy * cp);
    }

    /** 局部点 → 世界点。 */
    public float[] toWorld(float lx, float ly, float lz, float[] out) {
        out[0] = ox + m00 * lx + m01 * ly + m02 * lz;
        out[1] = oy + m10 * lx + m11 * ly + m12 * lz;
        out[2] = oz + m20 * lx + m21 * ly + m22 * lz;
        return out;
    }

    /** 世界点 → 局部点。 */
    public float[] toLocal(float wx, float wy, float wz, float[] out) {
        float dx = wx - ox, dy = wy - oy, dz = wz - oz;
        out[0] = m00 * dx + m10 * dy + m20 * dz;
        out[1] = m01 * dx + m11 * dy + m21 * dz;
        out[2] = m02 * dx + m12 * dy + m22 * dz;
        return out;
    }

    /** 局部方向 → 世界方向（无需平移）。 */
    public float[] dirToWorld(float lx, float ly, float lz, float[] out) {
        out[0] = m00 * lx + m01 * ly + m02 * lz;
        out[1] = m10 * lx + m11 * ly + m12 * lz;
        out[2] = m20 * lx + m21 * ly + m22 * lz;
        return out;
    }

    /** 世界方向（无需平移）→ 局部方向。 */
    public float[] dirToLocal(float wx, float wy, float wz, float[] out) {
        out[0] = m00 * wx + m10 * wy + m20 * wz;
        out[1] = m01 * wx + m11 * wy + m21 * wz;
        out[2] = m02 * wx + m12 * wy + m22 * wz;
        return out;
    }

    /**
     * 世界系线段与局部系 AABB 盒求交（slab 法），盒中心 (cx,cy,cz)（局部）、半尺寸 (hw,hh,hd)。
     *
     * @return 命中时返回线段参数 t∈[0,1]，entry 会被写成**局部系**入射点；不中返回 -1。
     *         弹道段短（16.6 ms 一步），本判定足够精确，不需要逐帧细分。
     */
    public float segmentBoxEntry(float wx0, float wy0, float wz0,
                                 float wx1, float wy1, float wz1,
                                 float cx, float cy, float cz,
                                 float hw, float hh, float hd,
                                 float[] entryLocal) {
        float[] a = toLocal(wx0, wy0, wz0, TMP_A);
        float[] b = toLocal(wx1, wy1, wz1, TMP_B);
        float tMin = 0f;
        float tMax = 1f;
        for (int axis = 0; axis < 3; axis++) {
            float lo = (axis == 0 ? cx - hw : (axis == 1 ? cy - hh : cz - hd));
            float hi = (axis == 0 ? cx + hw : (axis == 1 ? cy + hh : cz + hd));
            float p0 = axis == 0 ? a[0] : (axis == 1 ? a[1] : a[2]);
            float p1 = axis == 0 ? b[0] : (axis == 1 ? b[1] : b[2]);
            float d = p1 - p0;
            if (Math.abs(d) < 1e-9f) {
                if (p0 < lo || p0 > hi) {
                    return -1f;
                }
                continue;
            }
            float t0 = (lo - p0) / d;
            float t1 = (hi - p0) / d;
            if (t0 > t1) {
                float tmp = t0;
                t0 = t1;
                t1 = tmp;
            }
            if (t0 > tMin) {
                tMin = t0;
            }
            if (t1 < tMax) {
                tMax = t1;
            }
            if (tMin > tMax) {
                return -1f;
            }
        }
        if (tMin < 0f || tMin > 1f) {
            return -1f;
        }
        entryLocal[0] = a[0] + tMin * (b[0] - a[0]);
        entryLocal[1] = a[1] + tMin * (b[1] - a[1]);
        entryLocal[2] = a[2] + tMin * (b[2] - a[2]);
        return tMin;
    }

    private static final float[] TMP_A = new float[3];
    private static final float[] TMP_B = new float[3];
}
