package coft.sim;

/**
 * 履带传动与附着：把"油门 / 刹车"翻译成**受现实约束的力**。
 *
 * 三层上限（任一都可能成为瓶颈，这是履带车"看着很猛、实际被物理摁住"的来源）：
 *   1. 传动上限 rig.trackForce；
 *   2. 功率上限 P/v——功率恒定，速度越低可用牵引越大；
 *   3. 附着上限 μ·N——需求超过它，履带打滑，实际传递跌到滑动摩擦。
 *
 * 阻力两项全按现实参数：滚阻系数 × 法向载荷 + ½ρ·(Cd·A)·v²。
 * 本类**只算力**，不碰状态积分（积分在 RigBody），因此对确定性无影响。
 */
public final class TrackDrive {

    /** 空气密度 kg/m³（20℃ 海平面）。 */
    public static final float AIR_DENSITY = 1.225f;

    public final RigSpec rig;

    /** 上一步是否打滑（履带对地滑移）。 */
    public boolean slipping;
    /** 上一步实际传递的牵引力 N。 */
    public float lastDriveN;
    /** 上一步阻力合计 N（滚阻 + 气阻）。 */
    public float lastResistN;
    /** 上一步可用牵引上限 N（功率与附着取小）。 */
    public float lastCapN;
    /** 差速模式：左右履带各自实际传递的牵引力 N。 */
    public float leftDriveN, rightDriveN;
    /** 差速模式：左右各自可用上限 N。 */
    public float leftCapN, rightCapN;
    /** 差速模式：左右是否打滑。 */
    public boolean leftSlipping, rightSlipping;
    /** 差速模式：转向载荷转移后的左右法向载荷 N。 */
    public float leftLoadN, rightLoadN;
    /** 差速模式：左右滑转率（0 = 不打滑，1 = 需求完全超出附着）。 */
    public float leftSlipRatio, rightSlipRatio;
    /** 差速模式：左右滑移速度 m/s（诊断量，用于后续视觉/悬挂耦合）。 */
    public float leftSlipSpeed, rightSlipSpeed;
    /** opt-in：左右履带表面速度 m/s（相对地面，独立状态）。 */
    public float leftTrackSpeed, rightTrackSpeed;

    public TrackDrive(RigSpec rig) {
        this.rig = rig;
    }

    /** 当前法向载荷 N（未接悬挂实时载荷时按平地重力；上坡由调用方折算）。 */
    public float normalLoadN() {
        return rig.mass * 9.81f;
    }

    /** 本步净力 N，正 = 前进方向。 */
    public float netForce(float speed, float throttle, float brake) {
        float n = normalLoadN();
        float vAbs = Math.abs(speed);

        float powerLimit = rig.power * 1000f / Math.max(vAbs, rig.powerFloorV);
        float adhLimit = rig.frictionStatic * n;
        float slideLimit = rig.frictionSlide * n;

        float need = throttle * rig.trackForce;
        slipping = Math.abs(need) > adhLimit + 1f;
        float cap = Math.min(powerLimit, slipping ? slideLimit : adhLimit);
        float t = Math.max(-cap, Math.min(need, cap));   // 倒车也必须受附着/功率上限约束
        lastDriveN = t;
        lastCapN = cap;

        float rolling = rig.rollingResist * n;
        float drag = 0.5f * AIR_DENSITY * rig.dragAreaCd * speed * speed;
        lastResistN = rolling + drag;
        float sign = speed > 0f ? -1f : (speed < 0f ? 1f : 0f);
        float resist = sign * lastResistN;

        // 制动同样受附着限制：急刹最多用到 μ·N，再多就是抱死拖滑
        float braking = sign * Math.min(brake * rig.brakeForce, adhLimit);

        return t + resist + braking;
    }

    /**
     * 左右履带差速：油门给出总目标，转向给出左右分配；每侧各自吃功率/附着上限。
     * 返回总净力（与旧口径同量纲），左右分力留在 leftDriveN/rightDriveN 供偏航积分。
     * 关闭 differentialSteer 的车不会调用这里，旧路径不受影响。
     */
    public float netForceDifferential(float speed, float throttle, float brake, float steer, float yawRateDeg) {
        return netForceDifferential(speed, throttle, brake, steer, yawRateDeg, -1f, -1f, 1f / 60f);
    }

    /**
     * 带真实悬挂载荷的差速版本：supportLeftN/RightN >= 0 时直接用悬挂法向力，
     * 否则回退到“静态 m·g/2 + 侧向加速度转移”的估算。
     */
    public float netForceDifferential(float speed, float throttle, float brake, float steer,
                                      float yawRateDeg, float supportLeftN, float supportRightN) {
        return netForceDifferential(speed, throttle, brake, steer, yawRateDeg,
                supportLeftN, supportRightN, 1f / 60f);
    }

    public float netForceDifferential(float speed, float throttle, float brake, float steer,
                                      float yawRateDeg, float supportLeftN, float supportRightN, float dt) {
        float n = normalLoadN();
        float vAbs = Math.abs(speed);

        if (rig.trackSpeedDynamics) {
            float maxA = rig.trackForce / Math.max(rig.trackMass, 1f);
            float targetL = clampRange((throttle - steer) * rig.maxSpeedFwd,
                    -rig.maxSpeedRev, rig.maxSpeedFwd);
            float targetR = clampRange((throttle + steer) * rig.maxSpeedFwd,
                    -rig.maxSpeedRev, rig.maxSpeedFwd);
            leftTrackSpeed += clampRange(targetL - leftTrackSpeed, -maxA * dt, maxA * dt);
            rightTrackSpeed += clampRange(targetR - rightTrackSpeed, -maxA * dt, maxA * dt);
        }

        if (supportLeftN >= 0f && supportRightN >= 0f) {
            leftLoadN = supportLeftN;
            rightLoadN = supportRightN;
        } else {
            // 侧向加速度让载荷向外侧转移；转弯时外侧附着高、内侧先失去附着。
            float latAcc = Math.abs(speed * (float) Math.toRadians(yawRateDeg));
            float transfer = Math.min(n * 0.45f, rig.mass * latAcc * rig.comHeight
                    / Math.max(rig.trackGauge, 0.1f));
            float transferSign = yawRateDeg >= 0f ? 1f : -1f;
            leftLoadN = Math.max(n * 0.05f, n * 0.5f + transferSign * transfer);
            rightLoadN = Math.max(n * 0.05f, n * 0.5f - transferSign * transfer);
        }

        float powerLimit = rig.power * 1000f / Math.max(vAbs, rig.powerFloorV);
        float leftAdh = rig.frictionStatic * leftLoadN;
        float rightAdh = rig.frictionStatic * rightLoadN;

        float leftNeed = (throttle - steer) * rig.trackForce * 0.5f;
        float rightNeed = (throttle + steer) * rig.trackForce * 0.5f;

        if (rig.trackSpeedDynamics) {
            float yawRad = (float) Math.toRadians(yawRateDeg);
            float vGroundL = speed + yawRad * rig.trackGauge * 0.5f;
            float vGroundR = speed - yawRad * rig.trackGauge * 0.5f;
            leftSlipSpeed = clampRange(leftTrackSpeed - vGroundL, -rig.slipMax, rig.slipMax);
            rightSlipSpeed = clampRange(rightTrackSpeed - vGroundR, -rig.slipMax, rig.slipMax);
        } else {
            // 滑移速度按“驱动力 - 静附着”除以履带质量积分；需求回落后按 rig.slipRelax 衰减。
            float trackMass = Math.max(rig.trackMass, 1f);
            float leftAccel = 0f;
            if (leftNeed > leftAdh) {
                leftAccel = (leftNeed - leftAdh) / trackMass;
            } else if (leftNeed < -leftAdh) {
                leftAccel = (leftNeed + leftAdh) / trackMass;
            }
            float rightAccel = 0f;
            if (rightNeed > rightAdh) {
                rightAccel = (rightNeed - rightAdh) / trackMass;
            } else if (rightNeed < -rightAdh) {
                rightAccel = (rightNeed + rightAdh) / trackMass;
            }
            leftSlipSpeed = clampRange(leftSlipSpeed + leftAccel * dt, -rig.slipMax, rig.slipMax);
            rightSlipSpeed = clampRange(rightSlipSpeed + rightAccel * dt, -rig.slipMax, rig.slipMax);
            float relax = Math.min(1f, rig.slipRelax * Math.max(dt, 0f));
            if (leftAccel == 0f) leftSlipSpeed -= leftSlipSpeed * relax;
            if (rightAccel == 0f) rightSlipSpeed -= rightSlipSpeed * relax;
        }

        float leftMu = frictionMu(leftSlipSpeed);
        float rightMu = frictionMu(rightSlipSpeed);
        leftCapN = Math.min(powerLimit * 0.5f, leftMu * leftLoadN);
        rightCapN = Math.min(powerLimit * 0.5f, rightMu * rightLoadN);
        leftDriveN = Math.max(-leftCapN, Math.min(leftNeed, leftCapN));
        rightDriveN = Math.max(-rightCapN, Math.min(rightNeed, rightCapN));
        leftSlipping = Math.abs(leftNeed) > leftCapN + 1f;
        rightSlipping = Math.abs(rightNeed) > rightCapN + 1f;
        leftSlipRatio = clamp01(Math.abs(leftSlipSpeed) / rig.slipMax);
        rightSlipRatio = clamp01(Math.abs(rightSlipSpeed) / rig.slipMax);

        lastDriveN = leftDriveN + rightDriveN;
        lastCapN = leftCapN + rightCapN;

        float rolling = rig.rollingResist * n;
        float drag = 0.5f * AIR_DENSITY * rig.dragAreaCd * speed * speed;
        lastResistN = rolling + drag;
        float sign = speed > 0f ? -1f : (speed < 0f ? 1f : 0f);
        float resist = sign * lastResistN;

        float braking = sign * Math.min(brake * rig.brakeForce, rig.frictionStatic * n);
        return lastDriveN + resist + braking;
    }

    private float frictionMu(float slipSpeed) {
        return rig.frictionSlide + (rig.frictionStatic - rig.frictionSlide)
                / (1f + Math.abs(slipSpeed) / rig.slipRef);
    }

    private static float clampRange(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
