package coft.config;

/** 敌人步态与表现层参数（不做布娃娃）。 */
public final class EnemyCfg {

    private static final String F = "enemy.json";

    public static final int DECIDE_EVERY = Cfg.i(F, "decide_every", 4);
    public static final float HIP_HEIGHT = Cfg.f(F, "hip_height", 0.88f);

    public static final float STEP_BASE = Cfg.f(F, "step_base", 0.45f);
    public static final float STEP_PER_SPEED = Cfg.f(F, "step_per_speed", 0.12f);
    public static final float WALK_MIN_SPEED = Cfg.f(F, "walk_min_speed", 0.25f);
    public static final float TURN_STEP_DEG = Cfg.f(F, "turn_step_deg", 35f);
    public static final float STEP_TARGET_FACTOR = Cfg.f(F, "step_target_factor", 0.9f);
    public static final float STEP_LEN_MIN_SPEED = Cfg.f(F, "step_len_min_speed", 1.2f);
    public static final int SWING_TICKS_MIN = Cfg.i(F, "swing_ticks_min", 12);
    public static final int SWING_TICKS_MAX = Cfg.i(F, "swing_ticks_max", 30);
    public static final float SWING_ARC_BASE = Cfg.f(F, "swing_arc_base", 0.09f);
    public static final float SWING_ARC_PER_SPEED = Cfg.f(F, "swing_arc_per_speed", 0.03f);
    public static final float GROUND_CLEARANCE = Cfg.f(F, "ground_clearance", 0.45f);

    public static final float FOOT_LAG_DOT = Cfg.f(F, "foot_lag_dot", 0.02f);
    public static final float FOOT_CLEAR_CHECK = Cfg.f(F, "foot_clear_check", 0.30f);
    public static final float TELEPORT_MARGIN = Cfg.f(F, "teleport_margin", 2.50f);
    public static final float TELEPORT_MARGIN_Y = Cfg.f(F, "teleport_margin_y", 2.00f);
    public static final float CHEST_OFFSET = Cfg.f(F, "chest_offset", 0.34f);
    public static final float TICKS_PER_SECOND = Cfg.f(F, "ticks_per_second", 60f);

    public static final float CELL_SIZE = Cfg.f(F, "cell_size", 4.0f);
    public static final float BROADPHASE_CENTER = Cfg.f(F, "broadphase_center", 0.95f);
    public static final float BROADPHASE_RADIUS = Cfg.f(F, "broadphase_radius", 1.05f);

    public static final float AIM_PITCH_MIN = Cfg.f(F, "aim.pitch_min", -75f);
    public static final float AIM_PITCH_MAX = Cfg.f(F, "aim.pitch_max", 75f);
    public static final float AIM_PITCH_STEP = Cfg.f(F, "aim.pitch_step", 15f);
    public static final float AIM_PITCH_LIMIT = Cfg.f(F, "aim.pitch_limit", 85f);

    public static final float AI_RANGE_M = Cfg.f(F, "ai.range_m", 70f);
    public static final int AI_FIRE_TICKS = Cfg.i(F, "ai.fire_ticks", 88);
    public static final float AI_IMPULSE_NS = Cfg.f(F, "ai.impulse_ns", 4.5f);
    public static final float AI_SPREAD_DEG = Cfg.f(F, "ai.spread_deg", 0.8f);
    public static final int AI_LOS_SAMPLES = Cfg.i(F, "ai.los_samples", 12);


    /** 交战移动速度 m/s（接近/拉开距离时）。 */
    public static final float AI_MOVE_SPEED = Cfg.f(F, "ai.move_speed", 3.2f);
    /** 希望保持的交战距离（会按 id 加一点错开）。 */
    public static final float AI_STOP_RANGE_M = Cfg.f(F, "ai.stop_range_m", 18f);
    /** 交战距离的确定性错开步长 m。 */
    public static final float AI_STOP_SPREAD_M = Cfg.f(F, "ai.stop_spread_m", 4f);
    /** 追击范围 m：超出这个距离就不再主动接近。 */
    public static final float AI_CHASE_RANGE_M = Cfg.f(F, "ai.chase_range_m", 120f);


    /** 共享寻路场：格子数/格长/可跨越高差/重建间隔。 */
    public static final int NAV_CELLS = Cfg.i(F, "ai.nav_cells", 48);
    public static final float NAV_CELL = Cfg.f(F, "ai.nav_cell", 8.0f);
    public static final float NAV_MAX_STEP = Cfg.f(F, "ai.nav_max_step", 0.75f);
    public static final int NAV_REBUILD_TICKS = Cfg.i(F, "ai.nav_rebuild_ticks", 180);

    private EnemyCfg() {
    }
}
