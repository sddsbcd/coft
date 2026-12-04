package coft.sim;

/**
 * 物理 LOD 分档。
 *
 * 铁律：**只降时间分辨率，不降物理模型**。
 * 远处车少算几次积分，但用的还是同一套 rig 数值、同一个 RigBody、同一条公式——
 * 不搞"远处的车换个简化模型"，那样视野边缘的车会开着开着变成另一辆车，手感全是假的。
 *
 * 分档依据是"离观察者的水平距离"：玩家真能看清履带怎么压地的范围就那么大，
 * 再远的车每帧重算悬挂是纯浪费。
 *
 * 步长上限的来由：悬挂等效到单轮的 ω ≈ √(k/m) ≈ 7.8 rad/s，
 * 显式积分稳定边界 2/ω ≈ 0.26 s，取 1/8 s 留了 2 倍余量。
 * 再粗就不稳了，所以 FAR 之外不再放档，直接冻结动力学。
 */
public final class PhysicsLod {

    /** 分档。ordinal 越大越省算力。 */
    public enum Tier {
        /** 全解算：悬挂、履带、滑移一分不少，用于玩家眼前的车。 */
        FULL("全解算", 0f, 50f, 1f / 60f, true),
        /** 近距：半步频，肉眼基本看不出差别。 */
        NEAR("近距", 50f, 130f, 1f / 30f, true),
        /** 中距：1/15 s，转弯轨迹开始有一阶偏差，但仍在容忍内。 */
        MID("中距", 130f, 320f, 1f / 15f, true),
        /** 远距：1/8 s，逼近显式积分稳定边界。 */
        FAR("远距", 320f, 800f, 1f / 8f, true),
        /** 冻结：停动力学，只按最后已知速度/转速做运动学外推。 */
        FROZEN("冻结", 800f, Float.MAX_VALUE, 0f, false);

        public final String label;
        public final float minDistanceM;
        public final float maxDistanceM;
        /** 该档固定物理步长 s；0 表示不跑动力学。 */
        public final float stepDt;
        /** 是否跑完整动力学。 */
        public final boolean dynamics;

        Tier(String label, float minDistanceM, float maxDistanceM, float stepDt, boolean dynamics) {
            this.label = label;
            this.minDistanceM = minDistanceM;
            this.maxDistanceM = maxDistanceM;
            this.stepDt = stepDt;
            this.dynamics = dynamics;
        }
    }

    /**
     * 档位滞回系数：升档（往精细方向）按边界 /1.12，降档按边界 ×1.12。
     * 没有它，车停在档边界上会每帧切换档位，位置曲线抖成锯齿。
     */
    public static final float HYSTERESIS = 1.12f;

    /** 纯距离映射，无滞回（用于冷启动与测试）。 */
    public static Tier byDistance(float distanceM) {
        for (Tier t : Tier.values()) {
            if (distanceM < t.maxDistanceM) {
                return t;
            }
        }
        return Tier.FROZEN;
    }

    /** 带滞回的档位推进：给定当前档与新距离，返回应该待着的档。 */
    public static Tier next(Tier current, float distanceM) {
        Tier[] all = Tier.values();
        // 距离近到"比当前档下边界还近一截"就往精细方向升
        while (current.ordinal() > 0 && distanceM < current.minDistanceM / HYSTERESIS) {
            current = all[current.ordinal() - 1];
        }
        // 距离远到"超过当前档上边界一截"就往粗糙方向降
        while (current.ordinal() < all.length - 1 && distanceM > current.maxDistanceM * HYSTERESIS) {
            current = all[current.ordinal() + 1];
        }
        return current;
    }

    private PhysicsLod() { }
}
