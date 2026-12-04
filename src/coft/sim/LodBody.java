package coft.sim;

/**
 * 带物理 LOD 的车。包一辆 RigBody，按档位用固定步长批次推进。
 *
 * 三件事必须成立，否则 LOD 就是作弊：
 *   1. 累加器模式——一帧不足一个物理步就攒着，不四舍五入、不丢时间；
 *   2. 渲染插值——帧间位置由 alpha() 插值，远处车不会一格一格跳；
 *   3. 冻结档也是运动学外推，位置速度连续，不会"啪"地瞬移。
 */
public final class LodBody {

    /** 推重比退化时的兜底时间常数 s（正常车走不到这里）。 */
    public static final float KIN_TAU_FALLBACK = 3f;

    /** 单帧最多补几个物理步，防 dt 异常时跑飞。 */
    private static final int MAX_SUBSTEPS = 64;

    public final RigBody body;
    public PhysicsLod.Tier tier;

    /** 累计实际动力学步数（算力账本）。 */
    public long dynamicsSteps;
    /** 累计冻结外推时长 s。 */
    public float frozenSec;

    private float acc;

    public LodBody(RigBody body, PhysicsLod.Tier tier) {
        this.body = body;
        this.tier = tier;
    }

    /** 按距离刷新档位（带滞回）。 */
    public void setDistance(float distanceM) {
        tier = PhysicsLod.next(tier, distanceM);
    }

    /** 供确定性测试与外部强制指定。 */
    public void force(PhysicsLod.Tier t) {
        tier = t;
        acc = 0f;
    }

    public float stepDt() {
        return tier.stepDt;
    }

    /** 渲染插值系数 ∈ [0,1)：上一物理步到下一物理步之间的进度。 */
    public float alpha() {
        float h = tier.stepDt;
        if (h <= 0f) {
            return 0f;
        }
        float a = acc / h;
        return a < 0f ? 0f : (a > 1f ? 1f : a);
    }

    /** 水平距离（用于分档）。 */
    public float distanceTo(float ox, float oz) {
        float dx = body.x - ox;
        float dz = body.z - oz;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    /** 推进一帧。 */
    public void advance(float dt) {
        float h = tier.stepDt;
        if (h <= 0f) {
            kinematic(dt);
            return;
        }
        acc += dt;
        int guard = 0;
        while (acc >= h && guard < MAX_SUBSTEPS) {
            body.step(h);
            acc -= h;
            dynamicsSteps++;
            guard++;
        }
        // guard 触发说明 dt 严重超预算，丢弃残余时间而不是越积越多
        if (guard >= MAX_SUBSTEPS) {
            acc = 0f;
        }
    }

    /**
     * 冻结档：不碰悬挂/传动，按最后已知状态外推。
     * 顺序与 RigBody.step 保持一致——先算速度，再拿速度推位置，
     * 否则切档瞬间会出现一帧的位置错位。
     */
    private void kinematic(float dt) {
        float target = body.speed;
        if (body.throttle > 0f) {
            target = body.rig.maxSpeedFwd * body.throttle;
        } else if (body.brake > 0f) {
            target = 0f;
        }
        if (target != body.speed) {
            float k = Math.min(1f, dt / kinTau());
            body.speed += (target - body.speed) * k;
        }

        double rad = Math.toRadians(body.yaw);
        body.x += (float) (Math.sin(rad) * body.speed * dt);
        body.z += (float) (Math.cos(rad) * body.speed * dt);

        body.yaw += body.yawRate * dt;
        if (body.yaw >= 360f) {
            body.yaw -= 360f;
        } else if (body.yaw < 0f) {
            body.yaw += 360f;
        }
        frozenSec += dt;
    }

    /**
     * 冻结档一阶惯性的时间常数：从 rig 的推重比导出，**不编参数**。
     * τ = v_max / (F_track / m)，正好是"满油从静止加到极速"的时间尺度，
     * 所以远处的车加速曲线不会和近处差出一截。
     */
    private float kinTau() {
        float accel = body.rig.trackForce / body.rig.mass;
        if (accel <= 1e-3f) {
            return KIN_TAU_FALLBACK;
        }
        float tau = body.rig.maxSpeedFwd / accel;
        return tau < 0.5f ? 0.5f : tau;
    }

    public String snapshot() {
        return String.format("%s 步数=%d 冻结=%.1fs %s",
                tier.label, dynamicsSteps, frozenSec, body.snapshot());
    }
}
