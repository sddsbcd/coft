package coft.config;

/** 玩家布娃娃的手感、伤害与步态参数。改完重启生效。 */
public final class PlayerCfg {

    private static final String F = "player.json";

    public static final int SOLVE_EVERY = Cfg.i(F, "solve_every", 2);
    public static final float MAX_SPEED = Cfg.f(F, "max_speed", 7f);
    public static final float HARD_SPEED_CAP = Cfg.f(F, "hard_speed_cap", 8f);
    public static final float JUMP_SPEED = Cfg.f(F, "jump_speed", 4.4f);



    public static final float STEP_BASE = Cfg.f(F, "gait.step_base", 0.35f);
    public static final float STEP_PER_SPEED = Cfg.f(F, "gait.step_per_speed", 0.10f);
    public static final float SWING_AHEAD = Cfg.f(F, "gait.swing_ahead", 1.5f);
    public static final float MIN_GAIT_SPEED = Cfg.f(F, "gait.min_gait_speed", 0.12f);
    public static final float STAND_SPEED = Cfg.f(F, "gait.stand_speed", 0.12f);
    public static final float WALK_THRESHOLD = Cfg.f(F, "gait.walk_threshold", 0.30f);

    public static final float SPRING_XZ = Cfg.f(F, "spring.xz", 90f);
    public static final float SPRING_Y = Cfg.f(F, "spring.y", 150f);
    public static final float DAMP_XZ = Cfg.f(F, "spring.damp_xz", 16f);
    public static final float DAMP_Y = Cfg.f(F, "spring.damp_y", 15f);
    public static final float DRIVE = Cfg.f(F, "spring.drive", 20f);
    public static final float DRIVE_MIN_SPEED = Cfg.f(F, "spring.drive_min_speed", 0.05f);

    public static final float LEAD_BASE = Cfg.f(F, "lead.base", 0.12f);
    public static final float LEAD_PER_SPEED = Cfg.f(F, "lead.per_speed", 0.09f);
    public static final float LEAD_MIN_MOVE = Cfg.f(F, "lead.min_move_speed", 0.15f);
    public static final float LEAN_FACTOR = Cfg.f(F, "lead.lean_factor", 0.035f);
    public static final float LEAN_MAX = Cfg.f(F, "lead.lean_max", 0.12f);

    public static final float WANT_Y_BASE = Cfg.f(F, "want_y.base", 0.72f);
    public static final float WANT_Y_PER_LEG = Cfg.f(F, "want_y.per_leg", 0.28f);

    public static final float BALANCE_TRIP = Cfg.f(F, "balance.trip", 0.22f);
    public static final float BALANCE_MAX = Cfg.f(F, "balance.max", 0.50f);
    public static final float BALANCE_COOLDOWN = Cfg.f(F, "balance.cooldown", 0.45f);
    public static final float BALANCE_SWING_RATE = Cfg.f(F, "balance.swing_rate", 2.9f);
    public static final float BALANCE_MIN_LEG = Cfg.f(F, "balance.min_leg_strength", 0.30f);

    public static final float INJURY_RECOVER = Cfg.f(F, "injury.recover", 0.10f);
    public static final float AIM_RECOVER = Cfg.f(F, "injury.aim_recover", 0.80f);
    public static final float SWAY_RATE = Cfg.f(F, "injury.sway_rate", 7f);
    public static final float STAGGER_SCALE = Cfg.f(F, "injury.stagger_scale", 1.6f);

    public static final float LEG_HIT = Cfg.f(F, "injury.leg_hit", 0.55f);
    public static final float LEG_HIT_MAX = Cfg.f(F, "injury.leg_hit_max", 0.85f);
    public static final float LEG_STAGGER = Cfg.f(F, "injury.leg_stagger", 0.55f);
    public static final float DEFAULT_LEG_HIT = Cfg.f(F, "injury.default_leg_hit", 0.50f);
    public static final float DEFAULT_STAGGER = Cfg.f(F, "injury.default_stagger", 0.40f);

    public static final float ARM_HIT = Cfg.f(F, "injury.arm_hit", 0.70f);
    public static final float ARM_HIT_MAX = Cfg.f(F, "injury.arm_hit_max", 0.90f);
    public static final float ARM_AIM_SWAY_L = Cfg.f(F, "injury.arm_aim_sway_l", 0.45f);
    public static final float ARM_AIM_SWAY_R = Cfg.f(F, "injury.arm_aim_sway_r", 0.55f);

    public static final float HEAD_AIM_SWAY = Cfg.f(F, "injury.head_aim_sway", 0.90f);
    public static final float HEAD_STAGGER = Cfg.f(F, "injury.head_stagger", 0.70f);
    public static final float TORSO_AIM_SWAY = Cfg.f(F, "injury.torso_aim_sway", 0.55f);
    public static final float TORSO_STAGGER = Cfg.f(F, "injury.torso_stagger", 1.10f);

    public static final float AIM_SWAY_FACTOR = Cfg.f(F, "aim.sway_factor", 0.75f);
    public static final float AIM_ARM_FACTOR = Cfg.f(F, "aim.arm_factor", 0.15f);
    public static final float WOUND_FLOOR_SEVERED = Cfg.f(F, "wound_floor.severed", 0.95f);
    public static final float WOUND_FLOOR_DISABLED = Cfg.f(F, "wound_floor.disabled", 0.65f);
    public static final float WOUND_FLOOR_WOUNDED = Cfg.f(F, "wound_floor.wounded", 0.30f);
    public static final float BALANCE_STEP_BASE = Cfg.f(F, "balance.step_base", 0.26f);
    public static final float BALANCE_STEP_PER_OFF = Cfg.f(F, "balance.step_per_off", 0.12f);
    public static final float CHEST_LERP = Cfg.f(F, "chest_lerp", 0.56f);
    public static final float HAND_RIGHT_FORWARD = Cfg.f(F, "hands.right_forward", 0.30f);
    public static final float HAND_LEFT_FORWARD = Cfg.f(F, "hands.left_forward", 0.58f);
    public static final float HAND_RIGHT_DOWN = Cfg.f(F, "hands.right_down", 0.16f);
    public static final float HAND_LEFT_DOWN = Cfg.f(F, "hands.left_down", 0.14f);
    public static final float HAND_RIGHT_SIDE = Cfg.f(F, "hands.right_side", 0.02f);
    public static final float HAND_LEFT_SIDE = Cfg.f(F, "hands.left_side", 0.05f);
    public static final float HAND_INJURY_DROP = Cfg.f(F, "hands.injury_drop", 0.16f);
    public static final float SHAKE_RATE_X = Cfg.f(F, "sway.shake_rate_x", 2.3f);
    public static final float SHAKE_RATE_Y = Cfg.f(F, "sway.shake_rate_y", 1.9f);
    public static final float SHAKE_AMP_X = Cfg.f(F, "sway.shake_amp_x", 0.012f);
    public static final float SHAKE_AMP_Y = Cfg.f(F, "sway.shake_amp_y", 0.010f);
    public static final float SWAY_YAW_AMP = Cfg.f(F, "sway.yaw_amp", 1.6f);
    public static final float SWAY_PITCH_AMP = Cfg.f(F, "sway.pitch_amp", 2.2f);
    public static final float SWAY_PITCH_RATE = Cfg.f(F, "sway.pitch_rate", 1.37f);
    public static final float DEATH_DAMPING = Cfg.f(F, "death.damping", 0.975f);
    public static final int DEATH_ITERATIONS = Cfg.i(F, "death.iterations", 8);
    public static final int DEATH_SUBSTEPS = Cfg.i(F, "death.substeps", 2);
    public static final float DEATH_GRAVITY = Cfg.f(F, "death.gravity", 9.81f);
    public static final float DEATH_GROUND_RADIUS = Cfg.f(F, "death.ground_radius", 0.08f);
    public static final float DEATH_HEAD_RADIUS = Cfg.f(F, "death.head_radius", 0.11f);
    public static final float DEATH_FRICTION = Cfg.f(F, "death.friction", 0.82f);
    public static final float DEATH_SETTLE_SPEED = Cfg.f(F, "death.settle_speed", 0.06f);
    public static final float DEATH_SETTLE_HEIGHT = Cfg.f(F, "death.settle_height", 0.75f);

    public static final float SWING_LIFT = Cfg.f(F, "foot.swing_lift", 0.06f);
    public static final float SWING_LIFT_PER_SPEED = Cfg.f(F, "foot.swing_lift_per_speed", 0.02f);
    public static final float STAND_TRACK = Cfg.f(F, "foot.stand_track", 0.25f);
    public static final float SWING_TRACK = Cfg.f(F, "foot.swing_track", 0.50f);

    private PlayerCfg() {
    }
}
