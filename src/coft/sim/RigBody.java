package coft.sim;

/**
 * 纵向 + 偏航的最小刚体：M3 的**起点**，不是终点。
 *
 * 现在只有"油门 → 牵引力 → 速度 → 位移/偏航"这条主干，悬挂/履带接触/重心转移尚未接入，
 * 所以它不叫物理，叫地基：把所有上层都依赖的**时间与状态推进**先钉死成确定性的。
 *
 * 确定性约定（进自检）：只做 float 四则、固定步长、无随机、无时间戳依赖。
 * 同输入必同轨迹——联机要定点化时，只需把这一层的 float 换成定点，不动上层。
 */
public final class RigBody {

    private static final float SLIDE_EPS = 0.05f;  // 判定"已静止"的速度阈值 m/s

    public final RigSpec rig;
    /** 传动与附着：力全部由它算，本类只做积分。 */
    public final TrackDrive tracks;

    /** 外部注入的坡度分量 N（沿行进方向投影，负 = 上坡）。地形层每步写。 */
    public float slopeForceN;

    /**
     * 外部注入的接地法向力 N（= m·g·cosθ，θ 为地面局部倾角）。地形层每步写。
     *
     * 静摩擦上限是 μs·N，而斜坡上的 N 比 m·g 小一个 cosθ —— 拿 m·g 顶替，等于让车
     * 比物理允许的更抓地，坡越陡错得越多。≤ 0 视为未接线，按平地兜底（见 step）。
     */
    public float groundNormalN;

    /** 悬挂层回写的左右车轮法向力总和 N；< 0 = 未接悬挂，差速履带回退静态估算。 */
    public float supportLeftN = -1f;
    public float supportRightN = -1f;

    public float x;
    public float z;
    public float yaw;      // deg
    public float speed;    // m/s，带符号（正=前）
    public float yawRate;  // deg/s

    /** 输入：-1..1。 */
    public float throttle;
    public float brake;
    public float steer;

    public RigBody(RigSpec rig) {
        this.rig = rig;
        this.tracks = new TrackDrive(rig);
    }

    /** 推进一个固定步长。禁止传可变 frameDt——那是 SimClock 的活。 */
    public void step(float dt) {
        boolean diff = rig.differentialSteer;
        float drive;
        float net;
        if (diff) {
            net = tracks.netForceDifferential(speed, throttle, brake, steer, yawRate, supportLeftN, supportRightN, dt);
            drive = Math.abs(tracks.leftDriveN) + Math.abs(tracks.rightDriveN);
            net += slopeForceN;
        } else {
            drive = throttle * rig.trackForce;
            net = tracks.netForce(speed, throttle, brake) + slopeForceN;
        }

        // 静摩擦上限 μs·N：N 走地形层注入的接地法向力；未接线（≤0）时按平地兜底 m·g，
        // 保持"只喂坡度分量、不喂法向力"的老用法行为不变。
        float frictionLimitN = rig.frictionStatic
                * (groundNormalN > 0f ? groundNormalN : rig.mass * 9.81f);

        // 静止判定分两路，都是现实语义：
        //  1) 传动死区——油门没过起步门槛，传动不接合，点一下不该就飘；
        //  2) 静摩擦——坡度分量没超过 μs·N，车被地面摁住不溜（过了就溜，溜的是滚阻）。
        if (Math.abs(speed) < SLIDE_EPS && brake <= 0f
                && Math.abs(drive) < rig.staticBreakawayN()
                && Math.abs(slopeForceN) <= frictionLimitN) {
            net = 0f;
            speed = 0f;
        }

        speed += net / rig.mass * dt;

        // 速度包线是**引擎**的限，不是山的限（T5 接线后才有区别）：坡度正把车往包线外推时
        // 必须放行，否则 56° 陡坡上的溜车会被"倒车上限"钉成常量速度 —— 那是保险丝，不是物理。
        // slopeForceN 为 0（未接地形）时与从前逐位一致：老用法只喂坡度分量、不喂法向力。
        if (speed > rig.maxSpeedFwd && slopeForceN <= 0f) {
            speed = rig.maxSpeedFwd;
        } else if (speed < -rig.maxSpeedRev && slopeForceN >= 0f) {
            speed = -rig.maxSpeedRev;
        }
        if (brake > 0f && Math.abs(speed) < 0.02f && Math.abs(drive) < rig.staticBreakawayN()) {
            speed = 0f;   // 刹停后不许被数值噪声推成倒车
        }

        if (diff) {
            // 左右履带力差 -> 偏航力矩 -> 角加速度；没有转向输入时自然回正/阻尼。
            float moment = (tracks.rightDriveN - tracks.leftDriveN) * rig.trackGauge * 0.5f;
            float inertia = rig.mass * (rig.hullL * rig.hullL + rig.hullW * rig.hullW) / 12f
                    * rig.inertiaScale * rig.yawInertiaScale;
            yawRate += (float) Math.toDegrees(moment / Math.max(inertia, 1f)) * dt;
            yawRate *= Math.max(0f, 1f - 1.5f * dt);
            float cap = rig.turnRate * 2f;
            if (yawRate > cap) yawRate = cap;
            else if (yawRate < -cap) yawRate = -cap;
        } else {
            // 转向能力随速度增长，但履带车靠差速，静止也能原地转（比行进慢一截）
            float grip = Math.min(1f, Math.abs(speed) / rig.turnFullAt);
            float ability = Math.max(grip, rig.neutralSteerFrac);
            yawRate = steer * rig.turnRate * ability;
        }
        yaw += yawRate * dt;
        if (yaw >= 360f) {
            yaw -= 360f;
        } else if (yaw < 0f) {
            yaw += 360f;
        }

        double rad = Math.toRadians(yaw);
        x += (float) (Math.sin(rad) * speed * dt);
        z += (float) (Math.cos(rad) * speed * dt);
    }

    /** 位置/姿态快照，供确定性比对与渲染插值。 */
    public String snapshot() {
        return String.format("t? pos(%.6f,%.6f) yaw %.6f speed %.6f yawRate %.6f",
                x, z, yaw, speed, yawRate);
    }
}
