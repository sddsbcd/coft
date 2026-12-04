package coft.sim;

/**
 * 炮塔伺服：把"炮手瞄哪儿"变成"炮塔实际转到哪儿"。
 *
 * 现实里炮塔不是瞬移的，本类只做三件现实的事，别的都不管：
 *   1. 速率 + 角加速度受限的追踪——起转要时间、刹车要距离（对称梯形/三角速度曲线），不超调；
 *   2. 俯仰夹在 elevMin/elevMax 之间，压到限位就不再动；
 *   3. 稳定器——有稳定器时车体转动由炮塔反向补偿（世界系瞄准线不动），
 *      但补偿同样吃速率上限：急转弯时稳定器照样滞后、瞄准线照样漂，这就是现实。
 *      无稳定器（二战车）：车体一转，炮塔与瞄准线整体跟着漂，carryBodyYaw 不做任何事。
 *
 * 角度约定与 rig 一致：yawDeg 是炮塔相对车体的方位角（-180~180，+ 为向右），
 * elevDeg 是相对水平的俯仰角。世界系炮塔方位 = 车体方位 + yawDeg。
 *
 * 纯逻辑、零渲染依赖（sim 不碰 GL）。无随机、无隐藏状态，两个实例同输入逐位一致。
 */
public final class TurretServo {

    /** 对准容差 deg（0.05° 相当于 1000 m 处 0.9 m，足够细）。 */
    public static final float TOL_DEG = 0.05f;

    public final RigSpec rig;

    /** 当前炮塔方位角 deg（相对车体）。 */
    public float yawDeg;
    /** 当前俯仰角 deg。 */
    public float elevDeg;
    /** 当前方位角速度 deg/s（带符号，刹车要用）。 */
    public float yawRateDeg;
    /** 当前俯仰角速度 deg/s。 */
    public float elevRateDeg;
    /** 瞄准线方位角 deg（相对车体；有稳定器时车体转动会改它）。 */
    public float aimYawDeg;
    /** 瞄准线俯仰角 deg。 */
    public float aimElevDeg;

    public TurretServo(RigSpec rig) {
        this.rig = rig;
        this.yawDeg = 0f;
        this.elevDeg = 0f;
        this.yawRateDeg = 0f;
        this.elevRateDeg = 0f;
        this.aimYawDeg = 0f;
        this.aimElevDeg = 0f;
    }

    // ---- 操作 ----

    /** 把瞄准线指到（方位, 俯仰）。俯仰自动夹进限位；方位归一到 (-180, 180]。 */
    public void aimAt(float yaw, float elev) {
        aimYawDeg = wrap180(yaw);
        aimElevDeg = clamp(elev, rig.elevMin, rig.elevMax);
    }

    /** 只改方位瞄准线（俯仰保持）。 */
    public void aimYaw(float yaw) {
        aimYawDeg = wrap180(yaw);
    }

    /**
     * 通用“相对角速度”瞄准输入：把目标贴在当前实际角前面 dt 秒。
     * 不累积绝对目标，伺服被挡/车体转/帧率波动都不会留下追不完的偏差。
     * rateDegPerSec 正为向右；dt 为该拍时长。任何载具控制器都可复用。
     */
    public void aimYawRate(float rateDegPerSec, float dt) {
        if (dt <= 0f) return;
        // 目标不能只放一拍：伺服看到小误差会主动降速。前瞻 = 一拍位移 + 该速率的刹车距离。
        float a = Math.max(Math.abs(rig.turretAccelDeg), 1e-3f);
        float lead = Math.abs(rateDegPerSec) * dt
                + rateDegPerSec * rateDegPerSec / (2f * a);
        aimYaw(wrap180(yawDeg + Math.copySign(lead, rateDegPerSec)));
    }

    /** 只改俯仰瞄准线（自动夹限位）。 */
    public void aimElev(float elev) {
        aimElevDeg = clamp(elev, rig.elevMin, rig.elevMax);
    }

    /**
     * 推进 dt 秒。返回 true 表示炮塔已对准瞄准线（两轴误差都在容差内）。
     * dt ≤ 0 不推进任何状态，只报当前是否对准。
     */
    public boolean step(float dt) {
        return step(dt, 1f, 1f);
    }

    /**
     * 推进 dt 秒，带损伤倍率（T6 火力链路）。
     *
     * turretRateMul / elevRateMul：炮手阵亡后回转与俯仰变慢（DamageModel 给值）。
     * 倍率只缩**速率上限**，不缩角加速度——电机堵转特性是"慢转"不是"软转"。
     * 两个倍率必须 > 0（≤ 0 的倍率会造出"永远转不动"的死锁，调用方负责夹好）。
     */
    public boolean step(float dt, float turretRateMul, float elevRateMul) {
        if (dt <= 0f) {
            return onTarget();
        }
        float[] y = { yawDeg, yawRateDeg };
        slewAxis(yawDeg, aimYawDeg, rig.turretRate * Math.max(turretRateMul, 1e-3f),
                rig.turretAccelDeg, dt, true, y);
        yawDeg = wrap180(y[0]);
        yawRateDeg = y[1];

        float[] e = { elevDeg, elevRateDeg };
        slewAxis(elevDeg, aimElevDeg, rig.elevRate * Math.max(elevRateMul, 1e-3f),
                rig.elevAccelDeg, dt, false, e);
        elevDeg = e[0];
        elevRateDeg = e[1];

        return onTarget();
    }

    /**
     * 车体转了 deltaYawDeg（度，+ 为向右）。
     *
     * 有稳定器：瞄准线在世界系里保持不动 → 相对车体的瞄准角反向偏，
     * 炮塔再按速率上限去追（追不上就是漂，现实如此）。
     * 无稳定器：炮塔与瞄准线都固定在车体上，世界系瞄准线随车体一起漂——不做任何事。
     */
    public void carryBodyYaw(float deltaYawDeg) {
        if (rig.stabilizer) {
            aimYawDeg = wrap180(aimYawDeg - deltaYawDeg);
        }
    }

    /** 回到出厂状态（方位/俯仰归零，瞄准线清零，速度清零）。 */
    public void reset() {
        yawDeg = 0f;
        elevDeg = 0f;
        yawRateDeg = 0f;
        elevRateDeg = 0f;
        aimYawDeg = 0f;
        aimElevDeg = 0f;
    }

    // ---- 查询 ----

    /** 方位误差绝对值 deg（走短边）。 */
    public float yawErrorDeg() {
        return Math.abs(wrap180(aimYawDeg - yawDeg));
    }

    /** 俯仰误差绝对值 deg。 */
    public float elevErrorDeg() {
        return Math.abs(aimElevDeg - elevDeg);
    }

    /** 两轴是否都在默认容差内。 */
    public boolean onTarget() {
        return onTarget(TOL_DEG);
    }

    /** 两轴是否都在给定容差内。 */
    public boolean onTarget(float tolDeg) {
        return yawErrorDeg() <= tolDeg && elevErrorDeg() <= tolDeg;
    }

    /** 世界系炮塔方位 = 车体方位 + 相对方位。 */
    public float worldYawDeg(float bodyYawDeg) {
        return wrap180(bodyYawDeg + yawDeg);
    }

    /**
     * 理论最短到位时间 s（先加速到 vmax、匀速、再刹车），取两轴较慢的那个。
     * 火控可用它判断"炮塔来不来得及跟上目标"，自检用它对照真实 step 收敛时间。
     */
    public float slewTimeSec(float yawDeltaDeg, float elevDeltaDeg) {
        float t1 = trapezoidTime(Math.abs(wrap180(yawDeltaDeg)), rig.turretRate, rig.turretAccelDeg);
        float t2 = trapezoidTime(Math.abs(elevDeltaDeg), rig.elevRate, rig.elevAccelDeg);
        return Math.max(t1, t2);
    }

    /** 一行状态，供日志与自检。 */
    public String snapshot() {
        return String.format("炮塔 yaw %.2f°(Δ%.2f) elev %.2f°(Δ%.2f) | 角速度 %.1f/%.1f deg/s%s",
                yawDeg, yawErrorDeg(), elevDeg, elevErrorDeg(), yawRateDeg, elevRateDeg,
                rig.stabilizer ? " [稳定器]" : " [无稳定器]");
    }

    /** 当前是否装了稳定器。 */
    public boolean hasStabilizer() {
        return rig.stabilizer;
    }

    // ---- 内部 ----

    /**
     * 单轴伺服推进：速率上限 vmax、角加速度 accel，wrap=true 时按短边走。
     * out[0] 传当前位置、out[1] 传当前速度（带符号），函数内就地改写为推进后的值。
     */
    private static void slewAxis(float cur, float target, float vmax, float accel, float dt,
                                 boolean wrap, float[] out) {
        float err = wrap ? wrap180(target - cur) : (target - cur);
        if (err == 0f) {
            out[0] = target;
            out[1] = 0f;
            return;
        }
        float dist = Math.abs(err);
        float dir = err > 0f ? 1f : -1f;
        float v = out[1];

        // 刹车距离 v²/(2a)：剩余距离不够就松油门，够就踩着 vmax 走
        float brakeDist = v * v / (2f * accel);
        float vCommand = dist <= brakeDist ? 0f : dir * vmax;

        float dv = vCommand - v;
        float maxDv = accel * dt;
        if (dv > maxDv) {
            dv = maxDv;
        } else if (dv < -maxDv) {
            dv = -maxDv;
        }
        v += dv;

        float next = cur + v * dt;
        // 步长偏大时不越过目标（消掉最后一小步的超调与抖动）
        float errAfter = wrap ? wrap180(target - next) : (target - next);
        if (errAfter == 0f || (errAfter > 0f) != (err > 0f)) {
            next = target;
            v = 0f;
        }
        out[0] = next;
        out[1] = v;
    }

    /** 三角/梯形速度曲线的到位时间：距离不够加速到 vmax 时走三角，否则加匀速段。 */
    private static float trapezoidTime(float dist, float vmax, float accel) {
        if (dist <= 0f) {
            return 0f;
        }
        float accelAndBrakeDist = vmax * vmax / accel;   // 加速段 + 减速段总距离
        if (dist <= accelAndBrakeDist) {
            return 2f * (float) Math.sqrt(dist / accel);
        }
        return dist / vmax + vmax / accel;
    }

    /** 归一到 (-180, 180]。 */
    public static float wrap180(float deg) {
        float d = deg % 360f;
        if (d > 180f) {
            d -= 360f;
        }
        if (d <= -180f) {
            d += 360f;
        }
        return d;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
