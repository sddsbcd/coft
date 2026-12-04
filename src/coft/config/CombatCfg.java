package coft.config;

/** 命中与车辆碰撞参数。 */
public final class CombatCfg {

    private static final String F = "combat.json";

    public static final float CAR_RADIUS_PAD = Cfg.f(F, "car_hit.radius_pad", 0.55f);
    public static final float CAR_MIN_SPEED = Cfg.f(F, "car_hit.min_speed", 1.5f);
    public static final float CAR_MAX_HEIGHT_DIFF = Cfg.f(F, "car_hit.max_height_diff", 2.5f);
    public static final int CAR_COOLDOWN_STEPS = Cfg.i(F, "car_hit.cooldown_steps", 12);
    public static final float CAR_SHOVE_FACTOR = Cfg.f(F, "car_hit.shove_factor", 0.55f);
    /** 车撞时实际传给人体冲量的比例（0~1）：不是整车动能全吃。 */
    public static final float CAR_IMPULSE_SCALE = Cfg.f(F, "car_hit.impulse_scale", 0.0008f);

    /** 超过这个冲量的命中直接把敌人打成布娃娃（致死命中不受此限）。 */
    public static final float RAGDOLL_IMPULSE_NS = Cfg.f(F, "ragdoll.impulse_ns", 40.0f);
    /** 车撞触发布娃娃的最低车速。 */
    public static final float CAR_RAGDOLL_MIN_SPEED = Cfg.f(F, "ragdoll.car_min_speed", 2.0f);
    /** 车撞布娃娃的水平初速比例（乘车速）。 */
    public static final float CAR_RAGDOLL_SPEED_FACTOR = Cfg.f(F, "ragdoll.car_speed_factor", 0.7f);
    /** 车撞布娃娃的向上初速 m/s，避免贴着地面滑。 */
    public static final float CAR_RAGDOLL_UP = Cfg.f(F, "ragdoll.car_up_speed", 1.8f);


    /** 碎块池上限。 */
    public static final int BREAKAGE_MAX = Cfg.i(F, "breakage.max", 96);
    /** 接触时间（s）：撞击力 = 冲量(N·s) / 该值，只用于调试读数。 */
    public static final float BREAKAGE_CONTACT_S = Cfg.f(F, "breakage.contact_s", 0.002f);
    /** 碎块密度（kg/m³）：碎块速度 = 有效冲量 / 质量。 */
    public static final float BREAKAGE_FLESH_DENSITY = Cfg.f(F, "breakage.flesh_density", 600f);
    public static final float BREAKAGE_PLATE_DENSITY = Cfg.f(F, "breakage.plate_density", 2000f);
    /** 护甲板被击碎的门槛：着弹冲量 > 板吸收冲量 × 该系数。 */
    public static final float BREAKAGE_PLATE_FACTOR = Cfg.f(F, "breakage.plate_break_factor", 2.5f);


    /** 人体 vs 车体持续接触：位置修正后的弹性与摩擦系数（0~1）。 */
    public static final float CONTACT_RESTITUTION = Cfg.f(F, "contact.restitution", 0.05f);
    public static final float CONTACT_FRICTION = Cfg.f(F, "contact.friction", 0.55f);
    public static final float CONTACT_SKIN = Cfg.f(F, "contact.skin", 0.01f);

    private CombatCfg() {
    }
}
