package coft.sim;

/**
 * 车体垂直 + 姿态动力学：悬挂接触 → 法向力 → 升沉 / 俯仰 / 侧倾。
 *
 * 模型说明（有意为之的简化，写在明面上）：
 *   - 平面运动（x/z/yaw）走 {@link RigBody}，本类只负责第三条轴与姿态；
 *   - 每轮一个弹簧-阻尼，压缩量按"轮位车体高度 vs 地面 + 轮半径"算，触底走超限刚度；
 *   - 重心高于轮心 comHeight，倾斜后重力产生恢复力矩——没有它，车一旦歪就永远歪着；
 *   - 悬挂只能推不能拉（法向力 ≥ 0），所以腾空后是自由落体。
 *
 * 未接入（M3 主体后续）：履带对地剪切力、地面法向与履带切向的耦合、车辙变形。
 * 因此当前模型**不能用来越野冲刷**，只能保证姿态与接触不出洋相。
 */
public final class Chassis {

    private static final float G = 9.81f;
    /** 角速度阻尼 1/s：履带与地面摩擦的等效耗散，缺了它车身会一直点头。 */
    private static final float ANG_DAMP = 2.6f;
    /** 触底超限刚度倍数。 */
    private static final float LIMIT_K = 6f;
    private static final float MAX_TILT_DEG = 45f;
    /** 轮距按车宽的 92%，轮子在车体轮廓内。 */
    private static final float SIDE_INSET = 0.92f;

    public final RigSpec rig;
    public final GroundHeight ground;
    public final RigBody body;
    public final Suspension[] wheels;

    /** 车体参考面（轮心平面）高度 m。 */
    public float y;
    public float vy;
    /** 俯仰 deg，正 = 抬头。 */
    public float pitch;
    public float pitchRate;
    /** 侧倾 deg，正 = 右侧抬起。 */
    public float roll;
    public float rollRate;

    public final float inertiaPitch;
    public final float inertiaRoll;
    /** 上一步法向力合计 N（调试与自检用）。 */
    public float lastNormalSumN;
    /** 上一步地形局部倾角 deg（恢复力矩的参考姿态）。 */
    public float lastTerrainPitch;
    public float lastTerrainRoll;

    public Chassis(RigSpec rig, GroundHeight ground) {
        this(rig, ground, new RigBody(rig));
    }

    /**
     * 注入式构造：物理线程自己持有 {@link RigBody}（命令写它、快照读它、日志重放它），
     * 车体这边只**借用**同一实例。两个 RigBody 各算一套是这类接线最容易埋的雷 ——
     * 看着都在动，一比对才发现各走各的。
     */
    public Chassis(RigSpec rig, GroundHeight ground, RigBody body) {
        if (body == null) {
            throw new IllegalArgumentException("body 不许为空（车体只借用，不新建）");
        }
        this.rig = rig;
        this.ground = ground;
        this.body = body;
        this.wheels = buildWheels(rig, null);
        this.inertiaPitch = rig.mass * (rig.hullL * rig.hullL + rig.hullH * rig.hullH) / 12f * rig.inertiaScale;
        this.inertiaRoll = rig.mass * (rig.hullW * rig.hullW + rig.hullH * rig.hullH) / 12f * rig.inertiaScale;
        settle();
    }

    /** 可选用载具包的支撑点；没有包时保持原来的均匀轮位。 */
    public Chassis(RigSpec rig, GroundHeight ground, RigBody body, SuspensionPack pack) {
        if (body == null) {
            throw new IllegalArgumentException("body 不许为空（车体只借用，不新建）");
        }
        this.rig = rig;
        this.ground = ground;
        this.body = body;
        this.wheels = buildWheels(rig, pack);
        this.inertiaPitch = rig.mass * (rig.hullL * rig.hullL + rig.hullH * rig.hullH) / 12f * rig.inertiaScale;
        this.inertiaRoll = rig.mass * (rig.hullW * rig.hullW + rig.hullH * rig.hullH) / 12f * rig.inertiaScale;
        settle();
    }

    private static Suspension[] buildWheels(RigSpec rig, SuspensionPack pack) {
        if (pack != null) {
            Suspension[] w = new Suspension[pack.points.size()];
            int k = 0;
            for (SuspensionPack.Point p : pack.points) {
                w[k++] = new Suspension(p.fwd, p.side, p.radius, p.travel, p.springK, p.damperC);
            }
            return w;
        }
        int n = rig.wheelsPerSide >= 2 ? rig.wheelsPerSide : 2;
        Suspension[] w = new Suspension[n * 2];
        float halfFwd = rig.trackLength * 0.5f;
        float halfSide = rig.hullW * 0.5f * SIDE_INSET;
        for (int i = 0; i < n; i++) {
            float fwd = -halfFwd + (2f * halfFwd) * i / (n - 1);
            w[i] = new Suspension(fwd, -halfSide, rig.wheelRadius, rig.travelMax, rig.springK, rig.damperC);
            w[n + i] = new Suspension(fwd, halfSide, rig.wheelRadius, rig.travelMax, rig.springK, rig.damperC);
        }
        return w;
    }

    /** 直接放到静态平衡位置：避免开场自由落体那一抖（那是"上线先摔一下"的观感来源）。 */
    public void settle() {
        int n = wheels.length;
        float sumK = 0f;
        float maxR = 0f;
        for (Suspension w : wheels) {
            sumK += w.springK;
            maxR = Math.max(maxR, w.radius);
        }
        float staticComp = rig.mass * G / Math.max(sumK, 1f);
        float gh = ground.heightAt(body.x, body.z);
        y = gh + maxR - staticComp;
        vy = 0f;
        lastTerrainPitch = terrainPitch();
        lastTerrainRoll = terrainRoll();
        // 初始就摆成贴合地形的姿态，避免第一帧"车是平的、地被压穿/悬空"
        pitch = lastTerrainPitch;
        roll = lastTerrainRoll;
        pitchRate = 0f;
        rollRate = 0f;
        for (Suspension w : wheels) {
            w.compression = staticComp;
            w.contact = true;
            w.normalForceN = w.springK * staticComp;
        }
        body.supportLeftN = rig.mass * G * 0.5f;
        body.supportRightN = rig.mass * G * 0.5f;
        lastNormalSumN = rig.mass * G;
    }

    /** 静态压缩量 m（自检基准）。 */
    public float staticCompression() {
        float sumK = 0f;
        for (Suspension w : wheels) sumK += w.springK;
        return rig.mass * G / Math.max(sumK, 1f);
    }

    /** 当前最深的一轮压缩量 m（快照只传这一个数：它够渲染摆轮子，也够 HUD 报触底）。 */
    public float maxCompression() {
        float max = 0f;
        for (Suspension w : wheels) {
            if (w.compression > max) {
                max = w.compression;
            }
        }
        return max;
    }

    /**
     * 地形 → 平面运动的耦合（T5 的那根线）：把重力沿车头方向的分量喂给 {@link RigBody}
     * （上坡为负），连同接地法向力一起写。**必须赶在 body.step 之前写** —— 它读的就是这两个数。
     *
     * 坡度取车头/车尾两点采样（terrainPitch），不是世界水平面：车站在坡上，坡就是它的现实。
     * 法向力 N = m·g·cosθ（θ 为纵横坡合成），静摩擦判据靠它才算得对。
     */
    private void feedTerrain() {
        float tp = terrainPitch();
        float tr = terrainRoll();
        float cosT = (float) (Math.cos(Math.toRadians(tp)) * Math.cos(Math.toRadians(tr)));
        body.groundNormalN = rig.mass * G * cosT;
        body.slopeForceN = -rig.mass * G * (float) Math.sin(Math.toRadians(tp));
    }

    /** 推进一个固定步长。 */
    public void step(float dt) {
        feedTerrain();
        body.step(dt);

        float yawRad = (float) Math.toRadians(body.yaw);
        float sinP = (float) Math.sin(Math.toRadians(pitch));
        float sinR = (float) Math.sin(Math.toRadians(roll));
        float cosP = (float) Math.cos(Math.toRadians(pitch));
        float cosR = (float) Math.cos(Math.toRadians(roll));
        float sinY = (float) Math.sin(yawRad);
        float cosY = (float) Math.cos(yawRad);

        float sumF = 0f;
        float sumMp = 0f;
        float sumMr = 0f;
        float leftSupportN = 0f;
        float rightSupportN = 0f;
        for (Suspension w : wheels) {
            // 倾斜后轮位的水平投影会内缩：竖直位移走 sin、水平坐标走 cos，
            // 少了这个 cos，平衡条件会从 tan(坡度)=grade 变成 sin(...)=grade，
            // 姿态角会稳定偏大 0.03°（10% 坡）——数值小，但性质是错的。
            float wx = body.x + sinY * (w.localFwd * cosP) + cosY * (w.localSide * cosR);
            float wz = body.z + cosY * (w.localFwd * cosP) - sinY * (w.localSide * cosR);
            float gh = ground.heightAt(wx, wz);

            float anchorY = y + w.localFwd * sinP + w.localSide * sinR;
            float gap = (gh + w.radius) - anchorY;   // > 0 表示压入地面
            float comp = gap < 0f ? 0f : (gap > w.travel ? w.travel : gap);
            w.compression = comp;
            w.contact = gap > 0f;

            // 锚点竖直速度（小角近似）：vy + fwd·ωpitch + side·ωroll
            float vAnchor = vy + w.localFwd * (float) Math.toRadians(pitchRate)
                    + w.localSide * (float) Math.toRadians(rollRate);

            float spring = 0f;
            float damper = 0f;
            float limit = 0f;
            if (gap > 0f) {
                spring = w.springK * comp;
                // 阻尼只在**接触中**吃。轮子悬空时车体是自由落体，还让阻尼去顶它，
                // 车就会以"m·g / ΣC"的终端速度匀速下坠 —— 在平坦/缓坡上看不出来，
                // 一接上真实起伏就是"飘着飞"：地形掉下去了，车还慢慢跟在后面。
                damper = -w.damperC * vAnchor;
                limit = gap > w.travel ? (gap - w.travel) * w.springK * LIMIT_K : 0f;
            }
            float f = spring + damper + limit;
            if (f < 0f) {
                f = 0f;   // 悬挂不拉人
            }
            w.normalForceN = f;
            sumF += f;
            sumMp += f * w.localFwd;
            sumMr += f * w.localSide;
            if (w.localSide < 0f) {
                leftSupportN += f;
            } else {
                rightSupportN += f;
            }
        }
        lastNormalSumN = sumF;
        // 给下一步履带附着用；本步 body.step 已结束，存在一拍延迟（与悬挂姿态同拍更新）。
        body.supportLeftN = leftSupportN;
        body.supportRightN = rightSupportN;

        float weight = rig.mass * G;
        vy += (sumF - weight) / rig.mass * dt;
        y += vy * dt;

        // 重力恢复力矩：参考姿态取**地形局部倾角**，而不是世界水平面。
        // 用世界水平当参考是错的——车停在斜坡上本来就该是斜的，
        // 拿水平面当"正"会持续把它往回掰，姿态角会稳定偏离坡度角。
        lastTerrainPitch = terrainPitch();
        lastTerrainRoll = terrainRoll();
        float dP = (float) Math.sin(Math.toRadians(pitch - lastTerrainPitch));
        float dR = (float) Math.sin(Math.toRadians(roll - lastTerrainRoll));
        float mp = sumMp - weight * rig.comHeight * dP;
        float mr = sumMr - weight * rig.comHeight * dR;

        pitchRate += (float) Math.toDegrees(mp / inertiaPitch) * dt;
        rollRate += (float) Math.toDegrees(mr / inertiaRoll) * dt;
        pitchRate -= pitchRate * ANG_DAMP * dt;
        rollRate -= rollRate * ANG_DAMP * dt;
        pitch += pitchRate * dt;
        roll += rollRate * dt;

        if (pitch > MAX_TILT_DEG) {
            pitch = MAX_TILT_DEG;
        } else if (pitch < -MAX_TILT_DEG) {
            pitch = -MAX_TILT_DEG;
        }
        if (roll > MAX_TILT_DEG) {
            roll = MAX_TILT_DEG;
        } else if (roll < -MAX_TILT_DEG) {
            roll = -MAX_TILT_DEG;
        }
    }

    /** 离地间隙：车体参考面到最低轮触地面的距离（穿透检测用，负值即穿地）。 */
    public float groundClearance() {
        float min = Float.MAX_VALUE;
        float yawRad = (float) Math.toRadians(body.yaw);
        float sinP = (float) Math.sin(Math.toRadians(pitch));
        float sinR = (float) Math.sin(Math.toRadians(roll));
        float cosP = (float) Math.cos(Math.toRadians(pitch));
        float cosR = (float) Math.cos(Math.toRadians(roll));
        float sinY = (float) Math.sin(yawRad);
        float cosY = (float) Math.cos(yawRad);
        for (Suspension w : wheels) {
            float wx = body.x + sinY * (w.localFwd * cosP) + cosY * (w.localSide * cosR);
            float wz = body.z + cosY * (w.localFwd * cosP) - sinY * (w.localSide * cosR);
            float anchorY = y + w.localFwd * sinP + w.localSide * sinR;
            float clr = anchorY - (ground.heightAt(wx, wz) + w.radius);
            if (clr < min) {
                min = clr;
            }
        }
        return min;
    }

    /** 车下地形的局部纵坡 deg（沿车头方向采样车头/车尾两点）。 */
    public float terrainPitch() {
        float yawRad = (float) Math.toRadians(body.yaw);
        float sx = (float) Math.sin(yawRad);
        float cz = (float) Math.cos(yawRad);
        float half = rig.trackLength * 0.5f;
        float dh = ground.heightAt(body.x + sx * half, body.z + cz * half)
                - ground.heightAt(body.x - sx * half, body.z - cz * half);
        return (float) Math.toDegrees(Math.atan2(dh, 2f * half));
    }

    /** 车下地形的局部横坡 deg（沿车体右向采样左右两点）。 */
    public float terrainRoll() {
        float yawRad = (float) Math.toRadians(body.yaw);
        float sx = (float) Math.sin(yawRad);
        float cz = (float) Math.cos(yawRad);
        float half = rig.hullW * 0.5f * SIDE_INSET;
        float rxh = body.x + cz * half;
        float rzh = body.z - sx * half;
        float lxh = body.x - cz * half;
        float lzh = body.z + sx * half;
        float dh = ground.heightAt(rxh, rzh) - ground.heightAt(lxh, lzh);
        return (float) Math.toDegrees(Math.atan2(dh, 2f * half));
    }

    public String snapshot() {
        return String.format("pos(%.4f,%.4f) y=%.4f pitch=%.3f roll=%.3f vy=%.4f",
                body.x, body.z, y, pitch, roll, vy);
    }
}
