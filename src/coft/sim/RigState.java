package coft.sim;

/**
 * RigBody 的**可复原状态**（T3 重放恢复的抓手，PLAN-THREAD §4）。
 *
 * 只装裸值：float / boolean，无引用、无时钟、无随机 —— 与 sim 同一套纪律。
 * 覆盖 RigBody 的全部可变字段，外加 TrackDrive 的三个诊断量（它们不参与积分，
 * 但"复原"要经得起逐字段比对，所以一并装走）。
 *
 * 纪律：本类只搬状态、只比状态，**不算任何东西** —— 一旦这里出现力的计算，
 * 就等于养出第二套物理，那正是分层铁律要禁的东西。
 */
public final class RigState {

    public float slopeForceN;
    public float groundNormalN;
    public float x;
    public float z;
    public float yaw;
    public float speed;
    public float yawRate;
    public float throttle;
    public float brake;
    public float steer;

    // TrackDrive 的诊断量：不进积分，但属于"可观测状态"，复原要连它们一起对得上。
    public boolean slipping;
    public float lastDriveN;
    public float lastResistN;
    public float lastCapN;

    /** 把一辆车的当前状态装进来。 */
    public void capture(RigBody b) {
        TrackDrive t = b.tracks;
        slopeForceN = b.slopeForceN;
        groundNormalN = b.groundNormalN;
        x = b.x;
        z = b.z;
        yaw = b.yaw;
        speed = b.speed;
        yawRate = b.yawRate;
        throttle = b.throttle;
        brake = b.brake;
        steer = b.steer;
        slipping = t.slipping;
        lastDriveN = t.lastDriveN;
        lastResistN = t.lastResistN;
        lastCapN = t.lastCapN;
    }

    /** 把状态还原到一辆车上（重放起点）。 */
    public void applyTo(RigBody b) {
        TrackDrive t = b.tracks;
        b.slopeForceN = slopeForceN;
        b.groundNormalN = groundNormalN;
        b.x = x;
        b.z = z;
        b.yaw = yaw;
        b.speed = speed;
        b.yawRate = yawRate;
        b.throttle = throttle;
        b.brake = brake;
        b.steer = steer;
        t.slipping = slipping;
        t.lastDriveN = lastDriveN;
        t.lastResistN = lastResistN;
        t.lastCapN = lastCapN;
    }

    /** 逐位等价（用 raw bits 比：-0.0f 与 0.0f 不算同一个状态）。 */
    public boolean sameAs(RigState o) {
        return samef(slopeForceN, o.slopeForceN)
                && samef(groundNormalN, o.groundNormalN)
                && samef(x, o.x) && samef(z, o.z) && samef(yaw, o.yaw)
                && samef(speed, o.speed) && samef(yawRate, o.yawRate)
                && samef(throttle, o.throttle) && samef(brake, o.brake) && samef(steer, o.steer)
                && slipping == o.slipping
                && samef(lastDriveN, o.lastDriveN)
                && samef(lastResistN, o.lastResistN)
                && samef(lastCapN, o.lastCapN);
    }

    /** 从另一份裸值快照整体拷贝（P6 持久化装配用）。 */
    public void copyFrom(RigState o) {
        slopeForceN = o.slopeForceN;
        groundNormalN = o.groundNormalN;
        x = o.x;
        z = o.z;
        yaw = o.yaw;
        speed = o.speed;
        yawRate = o.yawRate;
        throttle = o.throttle;
        brake = o.brake;
        steer = o.steer;
        slipping = o.slipping;
        lastDriveN = o.lastDriveN;
        lastResistN = o.lastResistN;
        lastCapN = o.lastCapN;
    }

    /** 这份状态是否就是某辆车当下的状态（自检用：证明"复原"不是"看着差不多"）。 */
    public boolean matches(RigBody b) {
        RigState tmp = new RigState();
        tmp.capture(b);
        return sameAs(tmp);
    }

    private static boolean samef(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }
}
