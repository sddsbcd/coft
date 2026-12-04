package coft.sim;

/**
 * 单轮悬挂状态：**只存数据**，求解全在 {@link Chassis}。
 *
 * 局部坐标以车体为参照：+fwd 朝车头，+side 朝右侧。
 * compression 为当前压缩量（0 = 完全伸展、travelMax = 触底）。
 */
public final class Suspension {

    /** 局部纵向偏移 m（+ 朝车头）。 */
    public final float localFwd;
    /** 局部横向偏移 m（+ 朝右）。 */
    public final float localSide;
    /** 该轮半径/行程/弹簧/阻尼；没有载具包时由 RigSpec 填默认值。 */
    public final float radius;
    public final float travel;
    public final float springK;
    public final float damperC;

    public float compression;
    public float normalForceN;
    public boolean contact;

    public Suspension(float localFwd, float localSide) {
        this(localFwd, localSide, 0.44f, 0.28f, 300000f, 40000f);
    }

    public Suspension(float localFwd, float localSide, float radius, float travel,
                      float springK, float damperC) {
        this.localFwd = localFwd;
        this.localSide = localSide;
        this.radius = radius;
        this.travel = travel;
        this.springK = springK;
        this.damperC = damperC;
    }

    public void reset() {
        compression = 0f;
        normalForceN = 0f;
        contact = false;
    }
}
