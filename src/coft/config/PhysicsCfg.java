package coft.config;

/** 全局物理参数；改完重启生效。 */
public final class PhysicsCfg {

    private static final String F = "physics.json";

    public static final float TICK_HZ = Cfg.f(F, "tick_hz", 60f);
    public static final float GRAVITY = Cfg.f(F, "gravity", 9.81f);
    public static final float CHARACTER_ACCEL = Cfg.f(F, "character.accel", 24f);
    public static final float CHARACTER_MAX_SPEED = Cfg.f(F, "character.max_speed", 7f);
    public static final int CHARACTER_SLEEP_TICKS = Cfg.i(F, "character_sleep_ticks", 120);
    public static final float CHARACTER_GROUND_SNAP = Cfg.f(F, "character.ground_snap", 0.25f);
    public static final float CHARACTER_STEP_MAX = Cfg.f(F, "character.step_max", 0.35f);
    public static final float CHARACTER_JUMP_SPEED = Cfg.f(F, "character.jump_speed", 4.6f);

    static {
        // 中枢/Hub 的步长目前写死 1/60；这里改值不会改循环频率，只会让角色积分步长与循环不一致。
        // 与其静默跑错，不如启动时报错。
        if (Math.abs(TICK_HZ - 60f) > 1e-3f) {
            throw new IllegalStateException("tick_hz 必须为 60（Hub 固定 1/60），实际 " + TICK_HZ);
        }
    }

    private PhysicsCfg() {
    }
}
